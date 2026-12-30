package zeus.core

import org.junit.After
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Pausar, retomar e continuar depois de reiniciar (simula atualizar o app no meio). */
class ResumeTest {
    private lateinit var root: Path
    private lateinit var inbox: Path
    private val nodes = ArrayList<ZeusNode>()

    private val settings = object : NodeSettings {
        override val streams: Int = 2
        override fun isTrusted(deviceId: String) = true
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("zeus-resume")
        inbox = root.resolve("inbox")
        Files.createDirectories(inbox)
    }

    @After
    fun tearDown() {
        nodes.forEach { runCatching { it.stop() } }
        root.toFile().deleteRecursively()
    }

    private fun receiverNode(port: Int = 0) = ZeusNode(
        DeviceIdentity("rx", "Recebedor", "test"), LocalDirSinkProvider { inbox }, settings,
        tcpPort = port, enableDiscovery = false, stateDir = root.resolve("state-rx"),
    ).also { it.start(); nodes += it }

    private fun senderNode() = ZeusNode(
        DeviceIdentity("tx", "Remetente", "test"), LocalDirSinkProvider { root.resolve("unused") }, settings,
        tcpPort = 0, enableDiscovery = false, stateDir = root.resolve("state-tx"),
    ).also {
        // Em loopback rápido (CI no Linux) os 320 MB terminariam antes de o teste conseguir pausar.
        it.chunkDelayMs = 250
        it.start(); nodes += it
    }

    private fun writeRandom(p: Path, size: Long, seed: Int) {
        Files.createDirectories(p.parent)
        FileChannel.open(p, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { ch ->
            val rnd = Random(seed)
            val block = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                rnd.nextBytes(block)
                val n = minOf(left, block.size.toLong()).toInt()
                ch.write(ByteBuffer.wrap(block, 0, n))
                left -= n
            }
        }
    }

    private fun sha(p: Path): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileChannel.open(p).use { ch ->
            val buf = ByteBuffer.allocate(1 shl 20)
            while (ch.read(buf) > 0) { buf.flip(); md.update(buf); buf.clear() }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun waitFor(what: String, timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(5)
        }
        val state = nodes.joinToString(" | ") { n ->
            "  porta ${n.boundPort}: " + n.transfers.value.joinToString { "${it.direction} ${it.status} ${it.bytesDone}/${it.totalBytes} note=${it.note} erro=${it.error}" }
        }
        fail("Tempo esgotado esperando: $what | $state")
    }

    private fun ZeusNode.only(): TransferSnapshot = transfers.value.single()

    private fun partials() = Files.walk(inbox).use { s -> s.filter { it.toString().endsWith(".zeuspart") }.count() }

    /** Pasta com um arquivo grande (vários pedaços), um médio, um vazio. */
    private fun makeSource(): Path {
        val src = root.resolve("src/Pasta")
        writeRandom(src.resolve("grande.bin"), (300L shl 20) + 4321, 11)
        writeRandom(src.resolve("sub/medio.bin"), 20L shl 20, 12)
        Files.createFile(src.resolve("vazio.txt"))
        return src
    }

    private fun assertSameTree(src: Path) {
        for (rel in listOf("grande.bin", "sub/medio.bin", "vazio.txt")) {
            assertEquals(sha(src.resolve(rel)), sha(inbox.resolve("Pasta").resolve(rel)), rel)
        }
        assertEquals(0, partials(), "sobrou .zeuspart")
    }

    /** Com o Zeus fechado e só a tela de login no ar, o envio espera o app abrir em vez de falhar. */
    @Test
    fun envioParaATelaDeLoginEsperaOAppAbrir() {
        val login = ZeusNode(
            DeviceIdentity("rx", "Recebedor", "test"), LocalDirSinkProvider { root.resolve("unused") }, settings,
            tcpPort = 0, enableDiscovery = false, remoteOnly = true,
        ).also { it.start(); nodes += it }
        val port = login.boundPort
        val tx = senderNode()
        val file = root.resolve("src/arquivo.bin")
        writeRandom(file, 3L shl 20, 7)
        tx.send(Peer("rx", "Recebedor", "test", "127.0.0.1", port), collectLocalSources(listOf(file.toFile())))
        waitFor("envio pausado") { tx.only().status == TransferStatus.PAUSED }

        login.stop()
        login.dropConnections()
        receiverNode(port)
        waitFor("chegar depois de o app abrir") { tx.only().status == TransferStatus.DONE }
        assertEquals(sha(file), sha(inbox.resolve("arquivo.bin")))
    }

    @Test
    fun pausaNoRemetenteERetomaDeOndeParou() {
        val rx = receiverNode()
        val tx = senderNode()
        val src = makeSource()
        val done = CompletableFuture<TransferSnapshot>()
        val id = tx.send(Peer("rx", "Recebedor", "test", "127.0.0.1", rx.boundPort), collectLocalSources(listOf(src.toFile()))) { done.complete(it) }

        waitFor("começar") { tx.only().bytesDone > (40L shl 20) }
        tx.pause(id)
        waitFor("remetente pausado") { tx.only().status == TransferStatus.PAUSED }
        waitFor("destinatário pausado") { rx.only().status == TransferStatus.PAUSED }
        Thread.sleep(500)
        val kept = rx.only().bytesDone
        assertTrue(kept > 0, "o destinatário deveria ter guardado o que chegou")
        assertTrue(partials() > 0, "parcial deveria continuar no disco")
        // Pausa pelo usuário não retoma sozinha.
        Thread.sleep(Protocol.RETRY_INTERVAL_MS + 1_500)
        assertEquals(TransferStatus.PAUSED, tx.only().status)

        tx.resume(id)
        waitFor("voltar a transferir") { tx.only().status == TransferStatus.RUNNING }
        val resumedFrom = tx.only().bytesDone
        assertTrue(resumedFrom >= (16L shl 20), "deveria continuar de onde parou, começou em $resumedFrom")

        val r = done.get(2, TimeUnit.MINUTES)
        assertEquals(TransferStatus.DONE, r.status, r.error)
        waitFor("destinatário concluir") { rx.only().status == TransferStatus.DONE }
        assertSameTree(src)
    }

    @Test
    fun pausaNoDestinatarioERetomaPeloDestinatario() {
        val rx = receiverNode()
        val tx = senderNode()
        val src = makeSource()
        val done = CompletableFuture<TransferSnapshot>()
        tx.send(Peer("rx", "Recebedor", "test", "127.0.0.1", rx.boundPort), collectLocalSources(listOf(src.toFile()))) { done.complete(it) }

        waitFor("começar") { rx.transfers.value.firstOrNull()?.let { it.bytesDone > (40L shl 20) } == true }
        rx.pause(rx.only().id)
        waitFor("destinatário pausado") { rx.only().status == TransferStatus.PAUSED }
        waitFor("remetente pausado") { tx.only().status == TransferStatus.PAUSED }
        Thread.sleep(Protocol.RETRY_INTERVAL_MS + 1_500)
        assertEquals(TransferStatus.PAUSED, tx.only().status, "pausa do destinatário não deveria ser desfeita pelo remetente")

        rx.resume(rx.only().id)
        val r = done.get(2, TimeUnit.MINUTES)
        assertEquals(TransferStatus.DONE, r.status, r.error)
        waitFor("destinatário concluir") { rx.only().status == TransferStatus.DONE }
        assertSameTree(src)
    }

    @Test
    fun destinatarioReiniciadoNoMeioContinuaSozinho() {
        // Simula o celular sendo atualizado enquanto recebe: o app fecha e abre de novo.
        val rx1 = receiverNode()
        val port = rx1.boundPort
        val tx = senderNode()
        val src = makeSource()
        val done = CompletableFuture<TransferSnapshot>()
        tx.send(Peer("rx", "Recebedor", "test", "127.0.0.1", port), collectLocalSources(listOf(src.toFile()))) { done.complete(it) }

        waitFor("começar") { rx1.transfers.value.firstOrNull()?.let { it.bytesDone > (60L shl 20) } == true }
        rx1.pauseAll()
        rx1.stop()
        waitFor("remetente perceber") { tx.only().status == TransferStatus.PAUSED }

        val rx2 = receiverNode(port)
        val restored = rx2.only()
        assertEquals(TransferStatus.PAUSED, restored.status)
        assertTrue(restored.bytesDone > 0, "estado salvo deveria trazer o que já tinha chegado")

        val r = done.get(2, TimeUnit.MINUTES)
        assertEquals(TransferStatus.DONE, r.status, r.error)
        waitFor("destinatário novo concluir") { rx2.only().status == TransferStatus.DONE }
        assertSameTree(src)
    }

    @Test
    fun remetenteReiniciadoNoMeioContinuaSozinho() {
        val rx = receiverNode()
        val tx1 = senderNode()
        val src = makeSource()
        tx1.send(Peer("rx", "Recebedor", "test", "127.0.0.1", rx.boundPort), collectLocalSources(listOf(src.toFile())))

        waitFor("começar") { tx1.only().bytesDone > (60L shl 20) }
        tx1.pauseAll()
        tx1.stop()
        waitFor("destinatário pausado") { rx.only().status == TransferStatus.PAUSED }

        val tx2 = senderNode()
        assertEquals(1, tx2.transfers.value.size, "envio salvo deveria voltar")
        waitFor("destinatário concluir", 120_000) { rx.only().status == TransferStatus.DONE }
        waitFor("remetente novo concluir") { tx2.only().status == TransferStatus.DONE }
        assertSameTree(src)
    }

    @Test
    fun cancelarPausadaApagaParciaisDosDoisLados() {
        val rx = receiverNode()
        val tx = senderNode()
        val src = makeSource()
        val id = tx.send(Peer("rx", "Recebedor", "test", "127.0.0.1", rx.boundPort), collectLocalSources(listOf(src.toFile())))
        waitFor("começar") { tx.only().bytesDone > (40L shl 20) }
        tx.pause(id)
        waitFor("destinatário pausado") { rx.only().status == TransferStatus.PAUSED }
        tx.cancel(id)
        waitFor("remetente cancelado") { tx.only().status == TransferStatus.CANCELLED }
        waitFor("destinatário cancelado") { rx.only().status == TransferStatus.CANCELLED }
        assertEquals(0, partials())
        assertEquals(0L, Files.list(root.resolve("state-rx")).use { it.count() }, "estado de retomada deveria ser apagado")
    }
}
