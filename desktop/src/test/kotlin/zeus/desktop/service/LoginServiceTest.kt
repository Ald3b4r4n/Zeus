package zeus.desktop.service

import org.junit.After
import org.junit.Before
import org.junit.Test
import zeus.core.DeviceIdentity
import zeus.core.LocalDirSinkProvider
import zeus.core.NodeSettings
import zeus.core.ZeusNode
import zeus.core.remote.HostMsg
import zeus.core.remote.RemoteCredentials
import zeus.core.remote.RemoteHostBackend
import zeus.core.remote.RemoteHostConfig
import zeus.core.remote.RemoteHostServer
import zeus.core.remote.RemoteHostSession
import zeus.core.remote.RemoteSecret
import zeus.core.remote.RemoteViewer
import zeus.core.remote.SavedRemoteKey
import zeus.core.remote.ViewerMsg
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.Properties
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A passagem do acesso entre o app e o agente, com telas de mentira e portas livres. */
class LoginServiceTest {
    private val dir: Path = Files.createTempDirectory("zeus-login")
    private val settings: Path = dir.resolve("settings.properties")
    private val app: Path = Files.createFile(dir.resolve("Zeus.exe"))
    private val tcp = freePort()
    private val linkPort = freePort()
    private val creds = RemoteCredentials.create(PASSWORD, iterations = 10_000)
    private val profile = HostProfile("pc-1", "PC de teste", creds.encode(), settings, app)

    private lateinit var agent: ZeusAgent
    private val closing = ArrayList<() -> Unit>()

    @Before
    fun setUp() {
        writeSettings()
        agent = ZeusAgent(profile, dir.resolve("pending.log"), tcpPort = tcp, udpPort = 0, linkPort = linkPort, discovery = false) { NamedBackend(it, "agente") }
    }

    @After
    fun tearDown() {
        closing.asReversed().forEach { runCatching(it) }
        agent.stop()
        dir.toFile().deleteRecursively()
    }

    // ------------------------------------------------------------------ apoio

    /** Diz a quem conecta de que lado ele está. */
    private class NamedBackend(private val session: RemoteHostSession, private val name: String) : RemoteHostBackend {
        override fun onMessage(msg: ViewerMsg) { if (msg is ViewerMsg.Config) session.send(HostMsg.Notice(name)) }
        override fun stop() = Unit
    }

    private class Collector : RemoteViewer.Listener {
        val sides = CopyOnWriteArrayList<String>()
        override fun onMessage(msg: HostMsg) { if (msg is HostMsg.Notice) sides += msg.text }
        override fun onAuthenticated(hostId: String, hostName: String, key: SavedRemoteKey) = Unit
    }

    /** O app do Zeus: mesma identidade e mesma porta do agente. */
    private inner class App(relay: Boolean = false) {
        val lines = CopyOnWriteArrayList<String>()
        val link = AgentLink({ true }, linkPort) { lines += it }
        private val server = RemoteHostServer(object : RemoteHostConfig {
            override val enabled = true
            override val credentials = creds
            override val hostId = "pc-1"
            override val hostName = "PC de teste"
        }) { NamedBackend(it, "app") }
        private val node = ZeusNode(
            DeviceIdentity("pc-1", "PC de teste", "test"), LocalDirSinkProvider { dir }, NoTrust, tcpPort = tcp, enableDiscovery = false,
        )
        @Volatile var secure = relay

        init {
            node.remoteHandler = { ch, address -> if (!(secure && link.relay(ch, address))) server.handle(ch, address) }
            assertTrue(link.claim())
            node.start()
            link.keep()
            closing += ::close
        }

        fun close() {
            server.disconnectAll()
            node.stop()
            link.close()
            node.dropConnections()
        }
    }

    private object NoTrust : NodeSettings {
        override val streams = 1
        override fun isTrusted(deviceId: String) = false
    }

    private fun writeSettings(enabled: Boolean = true, credentials: String = creds.encode()) {
        val p = Properties()
        p["deviceId"] = "pc-1"
        p["remoteEnabled"] = enabled.toString()
        p["remoteCredentials"] = credentials
        Files.newOutputStream(settings).use { p.store(it, null) }
        // Fora da janela em que o arquivo ainda poderia estar sendo gravado.
        Files.setLastModifiedTime(settings, FileTime.fromMillis(firstWrite + 10 * changes++))
    }
    private val firstWrite = System.currentTimeMillis() - 60_000
    private var changes = 0

    private fun viewer(listener: Collector): RemoteViewer {
        val v = RemoteViewer(DeviceIdentity("cel-1", "Celular", "android"), "127.0.0.1", tcp, RemoteSecret.Password(PASSWORD), listener)
        closing += { v.close() }
        v.config = ViewerMsg.Config(800, 600, 60, 20)
        v.start()
        return v
    }

    private fun startAgent() {
        agent.start()
        waitUntil("agente atender") { agent.serving }
    }

    private fun waitUntil(what: String, timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Tempo esgotado: $what")
            Thread.sleep(20)
        }
    }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    // ------------------------------------------------------------------ testes

    @Test
    fun agenteEntregaAoAppEReassumeQuandoEleFecha() {
        startAgent()
        val seen = Collector()
        viewer(seen)
        waitUntil("entrar pelo agente") { seen.sides.lastOrNull() == "agente" }

        val app = App()
        assertFalse(agent.serving)
        waitUntil("voltar pelo app") { seen.sides.lastOrNull() == "app" }
        waitUntil("receber o registro do agente") { app.lines.any { "Celular entrou na tela do Windows" in it } && app.lines.any { "Celular saiu na tela do Windows" in it } }
        assertEquals(app.lines.size, app.lines.distinct().size)

        app.close()
        waitUntil("voltar pelo agente") { seen.sides.lastOrNull() == "agente" }
    }

    @Test
    fun appRepassaATelaProtegidaAoAgente() {
        startAgent()
        val app = App(relay = true)
        waitUntil("agente pronto") { app.link.state == AgentState.READY }
        val seen = Collector()
        viewer(seen)
        waitUntil("chegar ao agente") { seen.sides.lastOrNull() == "agente" }
        assertTrue(app.link.relaying)

        app.secure = false
        app.link.closeRelays()
        waitUntil("voltar ao app") { seen.sides.lastOrNull() == "app" }
        assertFalse(app.link.relaying)
    }

    @Test
    fun semAgenteOAppAtendeSozinho() {
        startAgent()
        val app = App(relay = true)
        agent.stop()
        val seen = Collector()
        viewer(seen)
        waitUntil("atender pelo app") { seen.sides.lastOrNull() == "app" }
        assertFalse(app.link.relaying)
    }

    @Test
    fun appAbertoAntesDoAgenteFicaComAsPortas() {
        val holder = ServerSocket(tcp)
        agent.start()
        Thread.sleep(2_500)
        assertFalse(agent.serving)
        holder.close()
        waitUntil("assumir a porta livre") { agent.serving }
    }

    @Test
    fun senhaTrocadaSoValeDepoisDeAtualizar() {
        startAgent()
        writeSettings(credentials = RemoteCredentials.create("outra-senha-456", iterations = 10_000).encode())
        val link = AgentLink({ true }, linkPort) { }
        closing += link::close
        link.keep()
        waitUntil("perceber a senha nova") { link.state == AgentState.STALE }
        link.close()
        waitUntil("reassumir") { agent.serving }
        val v = viewer(Collector())
        waitUntil("recusar") { v.state.value is RemoteViewer.State.Failed }
        assertTrue("Atualizar" in (v.state.value as RemoteViewer.State.Failed).reason)
    }

    @Test
    fun acessoDesligadoSoltaAsPortasEDerrubaQuemEstava() {
        startAgent()
        val seen = Collector()
        val v = viewer(seen)
        waitUntil("entrar") { v.state.value is RemoteViewer.State.Connected }
        writeSettings(enabled = false)
        waitUntil("parar") { !agent.serving }
        waitUntil("derrubar") { v.state.value !is RemoteViewer.State.Connected }
        writeSettings()
        waitUntil("voltar") { agent.serving }
        waitUntil("reconectar") { v.state.value is RemoteViewer.State.Connected }
    }

    @Test
    fun situacaoSegueOSettingsDoUsuario() {
        var now = System.currentTimeMillis()
        val watch = SettingsWatch(profile) { now }
        assertEquals(AgentState.READY, watch.poll())
        assertEquals("PC de teste", watch.deviceName)

        // Gravação pela metade: mantém o que já se sabia até o arquivo ficar completo.
        Files.writeString(settings, "remoteEnabled=false")
        assertEquals(AgentState.READY, watch.poll())
        now += 1_000
        assertEquals(AgentState.READY, watch.poll())

        writeSettings(enabled = false)
        assertEquals(AgentState.DISABLED, watch.poll())
        writeSettings()
        assertEquals(AgentState.READY, watch.poll())

        // Atualizar o Zeus tira o Zeus.exe do lugar por instantes; desinstalar, para sempre.
        Files.delete(app)
        assertEquals(AgentState.READY, watch.poll())
        now += 11 * 60_000
        assertEquals(AgentState.DISABLED, watch.poll())

        Files.delete(settings)
        Files.createFile(app)
        assertEquals(AgentState.DISABLED, watch.poll())
    }

    @Test
    fun linhasGuardadasSobrevivemAoReinicio() {
        val file = dir.resolve("linhas.log")
        val first = PendingLines(file)
        repeat(45) { first.add("linha $it\tcom\nquebra") }
        val again = PendingLines(file)
        assertEquals(40, again.peek().size)
        assertEquals("linha 5 com quebra", again.peek().first())
        again.drop(39)
        assertEquals(listOf("linha 44 com quebra"), PendingLines(file).peek())
    }

    @Test
    fun semServicoInstaladoNadaMuda() {
        val link = AgentLink({ false }, linkPort) { }
        assertFalse(link.claim())
        assertNull(link.state)
        link.close()
    }

    private companion object { const val PASSWORD = "senha-certa-123" }
}
