package zeus.desktop.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import zeus.core.DeviceIdentity
import zeus.core.NodeSettings
import zeus.core.Platforms
import zeus.core.Protocol
import zeus.core.SinkProvider
import zeus.core.ZeusNode
import zeus.core.remote.RemoteCredentials
import zeus.core.remote.RemoteHostBackend
import zeus.core.remote.RemoteHostConfig
import zeus.core.remote.RemoteHostServer
import zeus.core.remote.RemoteHostSession
import zeus.desktop.remote.ScreenHost
import zeus.desktop.remote.Tailscale
import zeus.desktop.remote.Win
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Atende o acesso remoto quando o app não pode: antes de alguém entrar no Windows, com o Zeus fechado
 * e nas telas protegidas. Usa a mesma identidade e a mesma senha do app, então para quem acessa é o
 * mesmo PC. App e agente dividem as portas do Zeus uma vez de cada (ver [AgentProtocol]).
 */
class ZeusAgent internal constructor(
    private val profile: HostProfile,
    pendingLog: Path?,
    tcpPort: Int = Protocol.TCP_PORT,
    udpPort: Int = Protocol.UDP_PORT,
    private val linkPort: Int = LoginService.PORT,
    discovery: Boolean = true,
    private val log: (String) -> Unit = {},
    backend: (RemoteHostSession) -> RemoteHostBackend,
) {
    private val watch = SettingsWatch(profile)
    private val credentials = RemoteCredentials.decode(profile.credentials) ?: throw IllegalStateException("Senha de acesso ausente no perfil do serviço")
    private val pending = PendingLines(pendingLog)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "zeus-agent-timer").apply { isDaemon = true } }
    private val turn = Any()
    private var apps = 0
    private var link: ServerSocketChannel? = null
    private var portBusy = false
    @Volatile private var state = AgentState.DISABLED

    private val node = ZeusNode(
        identity = DeviceIdentity(profile.deviceId, profile.deviceName, Platforms.currentDesktop()),
        sinks = SinkProvider { _, _ -> throw IOException("O serviço não recebe arquivos") },
        settings = object : NodeSettings {
            override val streams = 1
            override fun isTrusted(deviceId: String) = false
        },
        tcpPort = tcpPort, udpPort = udpPort, enableDiscovery = discovery, remoteOnly = true,
    )

    private val server = RemoteHostServer(object : RemoteHostConfig {
        override val enabled get() = state != AgentState.DISABLED
        override val credentials get() = this@ZeusAgent.credentials
        override val hostId get() = profile.deviceId
        override val hostName get() = watch.deviceName
        override val refusal get() = if (state == AgentState.STALE) STALE_REASON else null
    }, backend)

    /** Atendendo a rede agora (o app está fechado). */
    val serving: Boolean get() = node.isRunning
    val port: Int get() = node.boundPort

    /** @throws IOException se outro agente ainda estiver no ar. */
    fun start() {
        node.remoteHandler = server::handle
        // UNDISPATCHED: já está ouvindo antes da primeira conexão.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            server.events.collect { pending.add(accessLine(it, " na tela do Windows")) }
        }
        val listener = ServerSocketChannel.open()
        try {
            listener.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), linkPort), 16)
        } catch (e: IOException) {
            listener.close()
            throw e
        }
        link = listener
        thread(name = "zeus-agent-link", isDaemon = true) { acceptLoop(listener) }
        timer.scheduleWithFixedDelay({ runCatching(::tick).onFailure { log("Falha no laço do agente: $it") } }, 0, TICK_MS, TimeUnit.MILLISECONDS)
    }

    fun stop() {
        timer.shutdownNow()
        runCatching { link?.close() }
        synchronized(turn) { release() }
        scope.cancel()
    }

    /** Sonda os aparelhos do Tailscale, que não recebem o anúncio da rede local. */
    fun probe(hosts: List<String>) = node.setExtraProbeTargets(hosts)

    private fun tick() {
        val now = watch.poll()
        if (now != state) log("Situação: $now")
        state = now
        if (node.identity.name != watch.deviceName) node.identity = node.identity.copy(name = watch.deviceName)
        synchronized(turn) {
            if (now == AgentState.DISABLED) {
                if (node.isRunning) release() else server.disconnectAll()
            } else if (apps == 0 && !node.isRunning) {
                val error = runCatching { node.start() }.exceptionOrNull()
                if (error != null && !portBusy) log("Porta em uso, tentando de novo: ${error.message}")
                portBusy = error != null
            }
        }
    }

    /** Solta as portas do Zeus; quem estava acessando reconecta em quem assumir. */
    private fun release() {
        node.stop()
        server.disconnectAll()
        node.dropConnections()
    }

    private fun acceptLoop(listener: ServerSocketChannel) {
        while (listener.isOpen) {
            val ch = try { listener.accept() } catch (_: IOException) { if (!listener.isOpen) return else continue }
            thread(name = "zeus-agent-client", isDaemon = true) {
                try { serve(ch) } catch (_: Exception) { /* o app fechou */ } finally { runCatching { ch.close() } }
            }
        }
    }

    private fun serve(ch: SocketChannel) {
        ch.setOption(StandardSocketOptions.TCP_NODELAY, true)
        ch.socket().soTimeout = AgentProtocol.TIMEOUT_MS
        val command = AgentProtocol.readLine(ch.socket().getInputStream())
        when {
            command == AgentProtocol.APP -> serveApp(ch)
            command.startsWith("${AgentProtocol.RELAY} ") -> {
                AgentProtocol.writeLine(ch, AgentProtocol.OK)
                ch.socket().soTimeout = 0
                server.handle(ch, command.substringAfter(' ').take(64))
            }
        }
    }

    private fun serveApp(ch: SocketChannel) {
        synchronized(turn) { if (apps++ == 0 && node.isRunning) release() }
        try {
            AgentProtocol.writeLine(ch, AgentProtocol.OK)
            while (AgentProtocol.readLine(ch.socket().getInputStream()) == AgentProtocol.STATE) {
                val lines = pending.peek()
                AgentProtocol.writeLine(ch, (listOf(state.name) + lines).joinToString("\t"))
                pending.drop(lines.size)
            }
        } finally {
            synchronized(turn) { apps-- }
        }
    }

    companion object {
        private const val TICK_MS = 1_000L
        private const val STALE_REASON = "A senha deste PC mudou. Abra o Zeus no PC, em Acesso remoto, e toque em Atualizar no \"Acesso antes do login\""

        /**
         * `ZeusAgent.exe --parent <pid do serviço>`. As propriedades `zeus.agent.tcp`, `.udp` e `.link`
         * trocam as portas para testar ao lado de um Zeus em uso.
         */
        @JvmStatic
        fun main(args: Array<String>) {
            val files = ServiceFiles.ofThisProcess()
            val log = ServiceLog(files.logs.resolve("agent.log"))
            Thread.setDefaultUncaughtExceptionHandler { t, e -> log.write("Erro em ${t.name}: ${e.stackTraceToString()}") }
            try {
                followParent(args)
                Win.followDesktop = true
                val agent = ZeusAgent(
                    HostProfile.load(files.profile), files.pendingLog,
                    tcpPort = Integer.getInteger("zeus.agent.tcp", Protocol.TCP_PORT),
                    udpPort = Integer.getInteger("zeus.agent.udp", Protocol.UDP_PORT),
                    linkPort = Integer.getInteger("zeus.agent.link", LoginService.PORT),
                    log = log::write,
                ) { session ->
                    try { ScreenHost(session, login = true) } catch (e: Throwable) { log.write("Falha ao abrir a tela: ${e.stackTraceToString()}"); throw e }
                }
                agent.start()
                log.write("Agente no ar (processo ${ProcessHandle.current().pid()})")
                // Carrega já o motor de imagem: a primeira conexão abre sem espera, e uma falha aparece no registro.
                runCatching { org.jetbrains.skia.Bitmap().close() }.onFailure { log.write("Motor de imagem não carregou: ${it.stackTraceToString()}") }
                while (true) {
                    val ts = Tailscale.status()
                    agent.probe(ts.peers.filter { it.online }.map { it.ip })
                    Thread.sleep(if (ts.installed) 20_000 else 120_000)
                }
            } catch (e: Throwable) {
                log.write("O agente não abriu: ${e.stackTraceToString()}")
                exitProcess(1)
            }
        }

        /** Sem o serviço para trocá-lo de sessão, o agente não pode continuar sozinho. */
        private fun followParent(args: Array<String>) {
            val pid = args.getOrNull(args.indexOf("--parent") + 1)?.toLongOrNull() ?: return
            val parent = ProcessHandle.of(pid).orElseThrow { IllegalStateException("O serviço já fechou") }
            parent.onExit().thenRun { Runtime.getRuntime().halt(0) }
        }
    }
}

/** Linhas do registro de acessos à espera do app, guardadas em disco: o PC pode reiniciar antes de ele abrir. */
internal class PendingLines(private val file: Path?) {
    private val lines = ArrayDeque<String>()

    init {
        if (file != null && Files.exists(file)) runCatching { lines.addAll(Files.readAllLines(file).filter { it.isNotBlank() }.takeLast(MAX)) }
    }

    @Synchronized fun add(line: String) {
        lines += line.replace(Regex("[\\t\\r\\n]"), " ")
        while (lines.size > MAX) lines.removeFirst()
        save()
    }

    @Synchronized fun peek(): List<String> = lines.toList()

    /** Descarta as [count] mais antigas, já entregues. */
    @Synchronized fun drop(count: Int) {
        if (count == 0) return
        repeat(minOf(count, lines.size)) { lines.removeFirst() }
        save()
    }

    private fun save() {
        if (file != null) runCatching { Files.write(file, lines) }
    }

    private companion object { const val MAX = 40 }
}
