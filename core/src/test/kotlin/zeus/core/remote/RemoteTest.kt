package zeus.core.remote

import org.junit.After
import org.junit.Before
import org.junit.Test
import zeus.core.DeviceIdentity
import zeus.core.LocalDirSinkProvider
import zeus.core.NodeSettings
import zeus.core.ZeusNode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RemoteTest {
    private lateinit var node: ZeusNode
    private lateinit var server: RemoteHostServer
    private val received = CopyOnWriteArrayList<ViewerMsg>()
    private val viewers = ArrayList<RemoteViewer>()

    private var enabled = true
    private var refusal: String? = null
    private var creds: RemoteCredentials? = RemoteCredentials.create("senha-certa-123", iterations = 10_000)

    private val config = object : RemoteHostConfig {
        override val enabled get() = this@RemoteTest.enabled
        override val credentials get() = creds
        override val hostId = "pc-1"
        override val hostName = "PC de teste"
        override val refusal get() = this@RemoteTest.refusal
    }

    @Before
    fun setUp() {
        val settings = object : NodeSettings {
            override val streams = 1
            override fun isTrusted(deviceId: String) = false
        }
        node = ZeusNode(DeviceIdentity("pc-1", "PC de teste", "test"), LocalDirSinkProvider { Files.createTempDirectory("zr") }, settings, tcpPort = 0, enableDiscovery = false)
        server = RemoteHostServer(config) { session ->
            object : RemoteHostBackend {
                override fun onMessage(msg: ViewerMsg) {
                    received += msg
                    when (msg) {
                        is ViewerMsg.Config -> {
                            session.send(HostMsg.Info("PC de teste", listOf(RemoteScreen(0, "Tela 1", 0, 0, 1920, 1080, true)), 0, msg.maxWidth, msg.maxHeight))
                            session.send(HostMsg.Frame(1, msg.maxWidth, msg.maxHeight, listOf(ImageRect(0, 0, 4, 4, RemoteProtocol.IMG_JPEG, byteArrayOf(1, 2, 3)))))
                        }
                        is ViewerMsg.Clipboard -> session.send(HostMsg.Clipboard(msg.text.uppercase()))
                        else -> Unit
                    }
                }
                override fun stop() = Unit
            }
        }
        node.remoteHandler = server::handle
        node.start()
    }

    @After
    fun tearDown() {
        viewers.forEach { it.close() }
        node.stop()
    }

    private class Collector : RemoteViewer.Listener {
        val messages = CopyOnWriteArrayList<HostMsg>()
        var saved: SavedRemoteKey? = null
        override fun onMessage(msg: HostMsg) { messages += msg }
        override fun onAuthenticated(hostId: String, hostName: String, key: SavedRemoteKey) { saved = key }
    }

    private fun viewer(secret: RemoteSecret, listener: RemoteViewer.Listener = Collector()): RemoteViewer {
        val v = RemoteViewer(DeviceIdentity("cel-1", "Celular", "android"), "127.0.0.1", node.boundPort, secret, listener)
        viewers += v
        v.config = ViewerMsg.Config(800, 600, 60, 20)
        v.start()
        return v
    }

    private fun waitUntil(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Tempo esgotado: $what")
            Thread.sleep(20)
        }
    }

    @Test
    fun grupoSrpEPrimoSeguro() {
        assertTrue(Srp.N.isProbablePrime(40))
        assertTrue(Srp.N.subtract(BigInteger.ONE).shiftRight(1).isProbablePrime(40))
    }

    @Test
    fun conectaComSenhaETrocaMensagens() {
        val c = Collector()
        val v = viewer(RemoteSecret.Password("senha-certa-123"), c)
        waitUntil("conectar") { v.state.value is RemoteViewer.State.Connected }
        waitUntil("info e quadro") { c.messages.any { it is HostMsg.Info } && c.messages.any { it is HostMsg.Frame } }
        val frame = c.messages.filterIsInstance<HostMsg.Frame>().first()
        assertEquals(800, frame.width)
        assertEquals(listOf<Byte>(1, 2, 3), frame.rects[0].data.toList())

        v.send(ViewerMsg.MouseMove(10, 20))
        v.send(ViewerMsg.Text("Olá, ção"))
        v.send(ViewerMsg.Clipboard("copiado"))
        waitUntil("entradas no PC") { received.any { it == ViewerMsg.Text("Olá, ção") } && received.any { it == ViewerMsg.MouseMove(10, 20) } }
        waitUntil("área de transferência") { c.messages.any { it == HostMsg.Clipboard("COPIADO") } }
        waitUntil("ping") { v.rtt.value >= 0 }
        assertTrue(server.isViewerActive("cel-1"))
        assertTrue(c.saved != null)
    }

    @Test
    fun senhaErradaPedeSenhaEBloqueiaDepoisDeCincoErros() {
        repeat(RemoteProtocol.MAX_FAILURES) {
            val v = viewer(RemoteSecret.Password("errada"))
            waitUntil("falhar") { v.state.value is RemoteViewer.State.Failed }
            val st = v.state.value as RemoteViewer.State.Failed
            assertTrue(st.needPassword, st.reason)
        }
        val v = viewer(RemoteSecret.Password("senha-certa-123"))
        waitUntil("bloqueio") { v.state.value is RemoteViewer.State.Failed }
        val st = v.state.value as RemoteViewer.State.Failed
        assertTrue(st.reason.contains("Bloqueado"), st.reason)
        server.unlock()
        val ok = viewer(RemoteSecret.Password("senha-certa-123"))
        waitUntil("entrar depois de desbloquear") { ok.state.value is RemoteViewer.State.Connected }
    }

    @Test
    fun chaveSalvaFuncionaAteASenhaMudar() {
        val c = Collector()
        val first = viewer(RemoteSecret.Password("senha-certa-123"), c)
        waitUntil("conectar") { first.state.value is RemoteViewer.State.Connected }
        first.close()
        val saved = c.saved!!
        val again = viewer(RemoteSecret.Saved(saved))
        waitUntil("conectar com a chave salva") { again.state.value is RemoteViewer.State.Connected }
        again.close()

        creds = RemoteCredentials.create("outra-senha-456", iterations = 10_000)
        val old = viewer(RemoteSecret.Saved(saved))
        waitUntil("recusar chave antiga") { old.state.value is RemoteViewer.State.Failed }
        assertTrue((old.state.value as RemoteViewer.State.Failed).needPassword)
    }

    @Test
    fun desligadoRecusa() {
        enabled = false
        val v = viewer(RemoteSecret.Password("senha-certa-123"))
        waitUntil("recusar") { v.state.value is RemoteViewer.State.Failed }
        val st = v.state.value as RemoteViewer.State.Failed
        assertTrue(st.reason.contains("desligado"), st.reason)
        assertTrue(!st.needPassword)
    }

    @Test
    fun reconectaSozinhoQuandoAConexaoCai() {
        val c = Collector()
        val v = viewer(RemoteSecret.Password("senha-certa-123"), c)
        waitUntil("conectar") { v.state.value is RemoteViewer.State.Connected }
        val before = c.messages.count { it is HostMsg.Info }
        server.disconnectAll()
        waitUntil("reconectar") { c.messages.count { it is HostMsg.Info } > before && v.state.value is RemoteViewer.State.Connected }
    }

    @Test
    fun recusaComOMotivoDoPc() {
        refusal = "A senha deste PC mudou"
        val v = viewer(RemoteSecret.Password("senha-certa-123"))
        waitUntil("recusar") { v.state.value is RemoteViewer.State.Failed }
        assertEquals(RemoteViewer.State.Failed("A senha deste PC mudou", false), v.state.value)
    }

    @Test
    fun acessoEncerradoNoPcNaoVoltaSozinho() {
        val v = viewer(RemoteSecret.Password("senha-certa-123"))
        waitUntil("conectar") { server.sessions.value.isNotEmpty() }
        server.endAll()
        assertTrue(server.ending)
        waitUntil("ficar de fora") { v.state.value is RemoteViewer.State.Failed }
        assertEquals("O acesso foi encerrado no PC", (v.state.value as RemoteViewer.State.Failed).reason)
        assertTrue(server.sessions.value.isEmpty())
    }

    @Test
    fun canalDetectaAdulteracao() {
        val key1 = RemoteCrypto.random(32)
        val key2 = RemoteCrypto.random(32)
        val wire = ByteArrayOutputStream()
        val a = SecureChannel(ByteArrayInputStream(ByteArray(0)), wire, key1, key2)
        a.send(7, "segredo".toByteArray())
        a.send(8, ByteArray(100_000) { it.toByte() })
        val bytes = wire.toByteArray()
        val b = SecureChannel(ByteArrayInputStream(bytes), ByteArrayOutputStream(), key2, key1)
        val r1 = b.receive()
        assertEquals(7, r1.type)
        assertEquals("segredo", String(r1.data))
        assertEquals(100_000, b.receive().data.size)

        val tampered = bytes.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        val c = SecureChannel(ByteArrayInputStream(tampered), ByteArrayOutputStream(), key2, key1)
        assertFailsWith<IOException> { c.receive() }
    }
}
