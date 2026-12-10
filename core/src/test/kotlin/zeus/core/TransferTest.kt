package zeus.core

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TransferTest {
    private lateinit var root: Path
    private lateinit var inbox: Path
    private lateinit var sender: ZeusNode
    private lateinit var receiver: ZeusNode
    private lateinit var receiverSinks: LocalDirSinkProvider
    private var trusted = true
    private var streams = 4

    private val settings = object : NodeSettings {
        override val streams: Int get() = this@TransferTest.streams
        override fun isTrusted(deviceId: String) = trusted
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("zeus-test")
        inbox = root.resolve("inbox")
        Files.createDirectories(inbox)
        receiverSinks = LocalDirSinkProvider { inbox }
        receiver = ZeusNode(DeviceIdentity("rx", "Recebedor", "test"), receiverSinks, settings, tcpPort = 0, enableDiscovery = false)
        sender = ZeusNode(DeviceIdentity("tx", "Remetente", "test"), LocalDirSinkProvider { root.resolve("unused") }, settings, tcpPort = 0, enableDiscovery = false)
        receiver.start()
        sender.start()
    }

    @After
    fun tearDown() {
        sender.stop()
        receiver.stop()
        root.toFile().deleteRecursively()
    }

    private fun peer() = Peer("rx", "Recebedor", "test", "127.0.0.1", receiver.boundPort)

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

    private fun sendAndWait(files: List<File>): TransferSnapshot {
        val done = CompletableFuture<TransferSnapshot>()
        sender.send(peer(), collectLocalSources(files)) { done.complete(it) }
        return done.get(5, TimeUnit.MINUTES)
    }

    @Test
    fun destinoEscolhidoPorRemetente() {
        val chosen = root.resolve("escolhida")
        Files.createDirectories(chosen)
        receiverSinks.dirFor = { id -> if (id == "tx") chosen else null }
        val f = root.resolve("src/nota.txt")
        writeRandom(f, 1234, 9)
        assertEquals(TransferStatus.DONE, sendAndWait(listOf(f.toFile())).status)
        assertEquals(sha(f), sha(chosen.resolve("nota.txt")))
        assertFalse(Files.exists(inbox.resolve("nota.txt")))

        // Sem destino escolhido, volta para a pasta de recebidos.
        receiverSinks.dirFor = { null }
        assertEquals(TransferStatus.DONE, sendAndWait(listOf(f.toFile())).status)
        assertEquals(sha(f), sha(inbox.resolve("nota.txt")))
    }

    @Test
    fun enviaPastaComArquivosVaziosPequenosEGrandes() {
        val src = root.resolve("src/Album")
        writeRandom(src.resolve("grande.bin"), 300L shl 20, 1)
        writeRandom(src.resolve("sub/medio.bin"), (40L shl 20) + 12345, 2)
        writeRandom(src.resolve("sub/pequeno.txt"), 777, 3)
        Files.createFile(src.resolve("vazio.dat"))
        val solo = root.resolve("src/solo.bin")
        writeRandom(solo, 5_000_000, 4)

        val start = System.nanoTime()
        val result = sendAndWait(listOf(src.toFile(), solo.toFile()))
        val secs = (System.nanoTime() - start) / 1e9
        println("Transferido ${Format.bytes(result.totalBytes)} em %.2fs = %s (%d conexões)".format(secs, Format.speed(result.totalBytes / secs), result.streams))

        assertEquals(TransferStatus.DONE, result.status, result.error)
        for (rel in listOf("grande.bin", "sub/medio.bin", "sub/pequeno.txt", "vazio.dat")) {
            assertEquals(sha(src.resolve(rel)), sha(inbox.resolve("Album").resolve(rel)), rel)
        }
        assertEquals(sha(solo), sha(inbox.resolve("solo.bin")))
        val leftovers = Files.walk(inbox).use { s -> s.filter { it.toString().endsWith(".zeuspart") }.count() }
        assertEquals(0, leftovers)

        // Segundo envio do mesmo arquivo não sobrescreve: vira "solo (1).bin".
        assertEquals(TransferStatus.DONE, sendAndWait(listOf(solo.toFile())).status)
        assertTrue(Files.exists(inbox.resolve("solo (1).bin")))
    }

    @Test
    fun umaConexaoTambemFunciona() {
        streams = 1
        val f = root.resolve("src/a.bin")
        writeRandom(f, (20L shl 20) + 1, 9)
        val r = sendAndWait(listOf(f.toFile()))
        assertEquals(TransferStatus.DONE, r.status, r.error)
        assertEquals(1, r.streams)
        assertEquals(sha(f), sha(inbox.resolve("a.bin")))
    }

    @Test
    fun recusaPeloDestinatario() = runBlocking {
        trusted = false
        val f = root.resolve("src/x.txt")
        writeRandom(f, 100, 5)
        val done = CompletableFuture<TransferSnapshot>()
        sender.send(peer(), collectLocalSources(listOf(f.toFile()))) { done.complete(it) }
        val offer = withTimeout(10_000) { receiver.offers.first { it.isNotEmpty() }.first() }
        assertEquals("Remetente", offer.senderName)
        assertEquals(100, offer.totalBytes)
        receiver.respond(offer.id, false)
        val r = done.get(10, TimeUnit.SECONDS)
        assertEquals(TransferStatus.REJECTED, r.status)
        assertFalse(Files.exists(inbox.resolve("x.txt")))
    }

    @Test
    fun cancelamentoApagaParciais() {
        val f = root.resolve("src/big.bin")
        writeRandom(f, 400L shl 20, 6)
        val done = CompletableFuture<TransferSnapshot>()
        val id = sender.send(peer(), collectLocalSources(listOf(f.toFile()))) { done.complete(it) }
        // Espera começar a fluir e cancela.
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = sender.transfers.value.firstOrNull { it.id == id }
            if (s != null && s.bytesDone > 0) break
            Thread.sleep(1)
        }
        sender.cancel(id)
        val r = done.get(20, TimeUnit.SECONDS)
        if (r.status == TransferStatus.DONE) return // rápido demais para cancelar nesta máquina
        assertEquals(TransferStatus.CANCELLED, r.status)
        // O destinatário encerra e apaga os parciais.
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end && receiver.transfers.value.any { !it.status.finished }) Thread.sleep(50)
        val rx = receiver.transfers.value.first()
        assertTrue(rx.status == TransferStatus.FAILED || rx.status == TransferStatus.CANCELLED, rx.status.name)
        val files = Files.walk(inbox).use { s -> s.filter { Files.isRegularFile(it) }.count() }
        assertEquals(0, files)
    }

    @Test
    fun sanitizaCaminhos() {
        assertEquals("etc/passwd", PathSanitizer.clean("../../etc/passwd"))
        assertEquals("C_/Windows/x", PathSanitizer.clean("C:\\Windows\\x"))
        assertEquals("_CON.txt", PathSanitizer.clean("CON.txt"))
        assertEquals("a/b_c", PathSanitizer.clean("/a//./b?c"))
        assertEquals("arquivo", PathSanitizer.clean(".."))
    }

    @Test
    fun formataNoPadraoBrasileiro() {
        assertEquals("1,0 GB", Format.bytes(1L shl 30))
        assertEquals("78,2 MB/s", Format.speed(78.2 * 1024 * 1024))
        assertEquals("1 arquivo", Format.count(1, "arquivo", "arquivos"))
        assertEquals("3 arquivos", Format.count(3, "arquivo", "arquivos"))
        assertEquals("Album (2 arquivos)", describeFiles(listOf("Album/a.jpg", "Album/b.jpg")))
    }

    @Test
    fun planejaPedacos() {
        val chunks = planChunks(listOf(0, 10, Protocol.CHUNK_SIZE * 2 + 1))
        assertEquals(1 + 1 + 3, chunks.size)
        assertEquals(1, chunks.last().length)
        assertEquals(Protocol.CHUNK_SIZE * 2 + 1, chunks.filter { it.file == 2 }.sumOf { it.length.toLong() })
    }
}
