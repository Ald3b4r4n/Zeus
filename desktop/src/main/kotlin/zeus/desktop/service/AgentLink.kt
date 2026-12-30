package zeus.desktop.service

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Conversa entre o app e o agente, em linhas de texto por 127.0.0.1:
 * - `APP`: o app abriu e vai atender a rede. O agente solta as portas e responde `OK`. A conexão fica
 *   aberta enquanto o app existir, com um `STATE` a cada [POLL_MS]; quando ela cai, o agente reassume.
 * - `STATE` -> `READY|STALE|DISABLED`, seguido das linhas novas do registro de acessos, separadas por tab.
 * - `RELAY <endereço>`: a resposta é `OK`, e o resto da conexão é a de quem está acessando.
 *
 * Quem se conecta por aqui não ganha nada sem a senha: o agente autentica como faria pela rede.
 */
internal object AgentProtocol {
    const val APP = "APP"
    const val STATE = "STATE"
    const val RELAY = "RELAY"
    const val OK = "OK"
    const val POLL_MS = 2_000L
    const val TIMEOUT_MS = 15_000
    private const val MAX_LINE = 64 * 1024

    /** Lê uma linha sem tirar do fluxo nada que venha depois dela. */
    fun readLine(input: InputStream): String {
        val line = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException()
            if (b == '\n'.code) return line.toString(Charsets.UTF_8)
            if (line.size() >= MAX_LINE) throw IOException("Linha longa demais")
            line.write(b)
        }
    }

    fun writeLine(ch: SocketChannel, line: String) {
        ch.socket().getOutputStream().apply { write("$line\n".toByteArray()); flush() }
    }
}

/**
 * Lado do app: avisa o agente que o Zeus está aberto e repassa a ele quem chega com uma tela protegida
 * do Windows na frente. Sem o serviço instalado, não faz nada.
 */
class AgentLink(
    private val installed: () -> Boolean,
    private val port: Int = LoginService.PORT,
    /** Linhas do registro de acessos que o agente guardou. */
    private val onLines: (List<String>) -> Unit,
) {
    /** Situação do agente. Null = ele não respondeu. */
    @Volatile var state: AgentState? = null
        private set
    @Volatile private var channel: SocketChannel? = null
    @Volatile private var running = true
    private val relays = ConcurrentHashMap.newKeySet<SocketChannel>()

    val connected: Boolean get() = channel != null
    /** Alguém está vendo a tela protegida por aqui agora. */
    val relaying: Boolean get() = relays.isNotEmpty()

    /** Pede as portas ao agente. Volta depois de ele soltá-las, ou na hora se não houver agente. */
    @Synchronized fun claim(): Boolean {
        if (channel != null) return true
        if (!installed()) return false
        val ch = connect() ?: return false
        try {
            AgentProtocol.writeLine(ch, AgentProtocol.APP)
            if (AgentProtocol.readLine(ch.socket().getInputStream()) != AgentProtocol.OK) throw IOException("Resposta inesperada")
            poll(ch)
            channel = ch
            return true
        } catch (_: Exception) {
            runCatching { ch.close() }
            return false
        }
    }

    /** Mantém a ligação de pé, inclusive se o serviço for instalado ou reiniciado com o app aberto. */
    fun keep() {
        thread(name = "zeus-agent-link", isDaemon = true) {
            while (running) {
                val ch = channel
                if (ch == null) claim()
                else if (runCatching { poll(ch) }.isFailure) {
                    state = null
                    channel = null
                    runCatching { ch.close() }
                    continue // o agente pode já ter voltado
                }
                Thread.sleep(AgentProtocol.POLL_MS)
            }
        }
    }

    private fun poll(ch: SocketChannel) {
        AgentProtocol.writeLine(ch, AgentProtocol.STATE)
        val parts = AgentProtocol.readLine(ch.socket().getInputStream()).split('\t')
        state = AgentState.valueOf(parts[0])
        if (parts.size > 1) onLines(parts.drop(1))
    }

    private fun connect(): SocketChannel? {
        val ch = SocketChannel.open()
        return try {
            ch.socket().connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_500)
            ch.socket().soTimeout = AgentProtocol.TIMEOUT_MS
            ch.setOption(StandardSocketOptions.TCP_NODELAY, true)
            ch
        } catch (_: Exception) {
            runCatching { ch.close() }
            null
        }
    }

    /**
     * Entrega ao agente uma conexão de acesso remoto recebida pelo app e fica no meio até ela acabar.
     * False = o agente não atendeu, e nada foi lido de [viewer].
     */
    fun relay(viewer: SocketChannel, address: String): Boolean {
        val agent = connect()
        val accepted = agent != null && runCatching {
            AgentProtocol.writeLine(agent, "${AgentProtocol.RELAY} $address")
            AgentProtocol.readLine(agent.socket().getInputStream()) == AgentProtocol.OK
        }.getOrDefault(false)
        if (agent == null || !accepted) {
            runCatching { agent?.close() }
            state = null // até a próxima consulta: sem isto, app e agente ficariam jogando a conexão de um para o outro
            return false
        }
        agent.socket().soTimeout = 0
        relays += viewer
        try {
            thread(name = "zeus-relay", isDaemon = true) { copy(agent, viewer) }
            copy(viewer, agent)
        } finally {
            relays -= viewer
        }
        return true
    }

    private fun copy(from: SocketChannel, to: SocketChannel) {
        try {
            val input = from.socket().getInputStream()
            val output = to.socket().getOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
            }
        } catch (_: IOException) {
            // um dos lados fechou
        } finally {
            runCatching { from.close() }
            runCatching { to.close() }
        }
    }

    /** Devolve ao app quem está vendo a tela protegida: o aparelho reconecta sozinho. */
    fun closeRelays() = relays.forEach { runCatching { it.close() } }

    /** O app vai fechar: o agente reassume assim que as portas ficarem livres. */
    fun close() {
        running = false
        closeRelays()
        runCatching { channel?.close() }
    }
}
