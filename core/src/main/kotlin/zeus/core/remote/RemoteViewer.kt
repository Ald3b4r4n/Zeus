package zeus.core.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import zeus.core.DeviceIdentity
import zeus.core.Protocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Como se identificar no PC: a senha digitada ou a chave salva da última vez. */
sealed class RemoteSecret {
    class Password(val password: String) : RemoteSecret()
    class Saved(val key: SavedRemoteKey) : RemoteSecret()
}

/**
 * Lado de quem acessa (celular ou outro PC). Conecta, autentica e reconecta sozinho se a rede
 * oscilar, sem limite de tempo de sessão. As mensagens do PC chegam em [Listener.onMessage].
 */
class RemoteViewer(
    private val me: DeviceIdentity,
    val host: String,
    val port: Int = Protocol.TCP_PORT,
    secret: RemoteSecret,
    private val listener: Listener,
) {
    sealed class State {
        object Connecting : State()
        data class Connected(val hostName: String) : State()
        data class Reconnecting(val reason: String, val attempt: Int) : State()
        /** Parou de tentar. [needPassword]: a senha está errada ou mudou. */
        data class Failed(val reason: String, val needPassword: Boolean = false) : State()
        object Closed : State()
    }

    interface Listener {
        /** Chamado na thread de leitura. Responda [HostMsg.Frame] com [RemoteViewer.ack] depois de desenhar. */
        fun onMessage(msg: HostMsg)
        /** Autenticou com a senha: guarde a chave para não pedir de novo. */
        fun onAuthenticated(hostId: String, hostName: String, key: SavedRemoteKey) {}
    }

    private class AuthException(message: String, val needPassword: Boolean) : IOException(message)

    private val _state = MutableStateFlow<State>(State.Connecting)
    val state: StateFlow<State> = _state.asStateFlow()
    private val _rtt = MutableStateFlow(-1L)
    /** Tempo de ida e volta, em ms (-1 = ainda não medido). */
    val rtt: StateFlow<Long> = _rtt.asStateFlow()

    @Volatile private var secret: RemoteSecret = secret
    @Volatile private var closed = false
    @Volatile private var socket: Socket? = null
    @Volatile private var channel: SecureChannel? = null
    /** Fila de saída da sessão atual. Uma thread própria escreve na rede (o Android proíbe rede na thread da tela). */
    @Volatile private var outbox: LinkedBlockingQueue<ViewerMsg>? = null
    @Volatile var hostId: String? = null
        private set

    /** Reenviada a cada reconexão. */
    @Volatile var config: ViewerMsg.Config = ViewerMsg.Config(1920, 1080, 70, 30)
        set(v) { field = v; send(v) }

    fun start() {
        thread(name = "zeus-remote-viewer", isDaemon = true) { loop() }
    }

    fun close() {
        closed = true
        _state.value = State.Closed
        val s = socket
        if (s != null) thread(name = "zeus-remote-close", isDaemon = true) { runCatching { s.close() } }
    }

    /**
     * Enfileira para enviar se estiver conectado; senão descarta (entradas antigas não fazem
     * sentido depois). Não bloqueia nem toca na rede: pode ser chamado de qualquer thread.
     */
    fun send(msg: ViewerMsg) {
        outbox?.offer(msg)
    }

    fun ack(seq: Int) = send(ViewerMsg.Ack(seq))

    private fun loop() {
        var attempt = 0
        var everConnected = false
        while (!closed) {
            try {
                session { everConnected = true; attempt = 0 }
                if (closed) break
                throw IOException("Conexão encerrada pelo PC")
            } catch (e: AuthException) {
                if (!closed) _state.value = State.Failed(e.message ?: "Falha ao entrar", e.needPassword)
                break
            } catch (e: Throwable) {
                if (closed) break
                attempt++
                val reason = describe(e)
                if (!everConnected && attempt >= 3) {
                    _state.value = State.Failed(reason)
                    break
                }
                _state.value = State.Reconnecting(reason, attempt)
                try { Thread.sleep(minOf(attempt, 5) * 1000L) } catch (_: InterruptedException) { break }
            } finally {
                channel = null
                outbox = null
                runCatching { socket?.close() }
            }
        }
    }

    private fun describe(e: Throwable): String = when (e) {
        is SocketTimeoutException -> "O PC parou de responder"
        is java.net.ConnectException -> "Não foi possível conectar em $host"
        is java.net.UnknownHostException -> "Endereço não encontrado: $host"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Conexão perdida"
    }

    private fun session(onConnected: () -> Unit) {
        if (_state.value !is State.Reconnecting) _state.value = State.Connecting
        val s = Socket()
        socket = s
        s.tcpNoDelay = true
        runCatching { s.receiveBufferSize = 1 shl 20 }
        s.connect(InetSocketAddress(host, port), Protocol.CONNECT_TIMEOUT_MS)
        s.soTimeout = RemoteProtocol.AUTH_TIMEOUT_MS.toInt()
        val rawIn = BufferedInputStream(s.getInputStream(), 256 * 1024)
        val rawOut = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
        val inp = DataInputStream(rawIn)
        val out = DataOutputStream(rawOut)

        out.writeInt(Protocol.MAGIC)
        out.writeByte(Protocol.VERSION.toInt())
        out.writeByte(Protocol.TYPE_REMOTE.toInt())
        val srp = Srp.Client()
        val aBytes = Srp.pad(srp.publicA)
        out.writeByte(RemoteProtocol.VERSION.toInt())
        out.writeUTF(me.id)
        out.writeUTF(me.name)
        out.writeUTF(me.platform)
        out.writeBlob(aBytes)
        out.flush()

        when (inp.readByte()) {
            RemoteProtocol.HELLO_OK -> Unit
            RemoteProtocol.HELLO_LOCKED -> {
                val secs = inp.readLong()
                throw AuthException("Bloqueado por tentativas erradas. Tente de novo em ${(secs + 59) / 60} min.", false)
            }
            RemoteProtocol.HELLO_DISABLED, RemoteProtocol.HELLO_NO_PASSWORD, RemoteProtocol.HELLO_BUSY -> throw AuthException(inp.readUTF(), false)
            else -> throw AuthException("Resposta desconhecida do PC (atualize o Zeus dos dois lados)", false)
        }
        val hostId = inp.readUTF()
        val hostName = inp.readUTF()
        val salt = inp.readBlob(256)
        val iterations = inp.readInt()
        if (iterations !in 10_000..10_000_000) throw IOException("Resposta inválida do PC")
        val bBytes = inp.readBlob(1024)

        val current = secret
        val key: ByteArray = when (current) {
            is RemoteSecret.Saved -> {
                if (!current.key.salt.contentEquals(salt) || current.key.iterations != iterations) {
                    throw AuthException("A senha de acesso deste PC mudou. Digite a nova senha.", true)
                }
                current.key.key
            }
            is RemoteSecret.Password -> RemoteCrypto.passwordKey(current.password, salt, iterations)
        }
        val k = srp.session(salt, key, BigInteger(1, bBytes))
        val t = RemoteProtocol.transcript(me.id, hostId, salt, iterations, aBytes, Srp.pad(BigInteger(1, bBytes)))
        val m1 = RemoteCrypto.hmac(k, "C".toByteArray(), t)
        out.writeBlob(m1)
        out.flush()
        if (inp.readByte() != RemoteProtocol.AUTH_OK) {
            val msg = runCatching { inp.readUTF() }.getOrDefault("Senha incorreta")
            throw AuthException(msg, true)
        }
        val m2 = inp.readBlob(64)
        if (!RemoteCrypto.equal(m2, RemoteCrypto.hmac(k, "S".toByteArray(), t, m1))) {
            throw AuthException("O PC não confirmou a senha (conexão suspeita)", false)
        }
        this.hostId = hostId
        if (current is RemoteSecret.Password) {
            val saved = SavedRemoteKey(salt, iterations, key)
            secret = RemoteSecret.Saved(saved)
            runCatching { listener.onAuthenticated(hostId, hostName, saved) }
        }

        val keys = RemoteCrypto.hkdf(k, t, "zeus-remote-keys".toByteArray(), 64)
        val ch = SecureChannel(rawIn, rawOut, sendKey = keys.copyOfRange(0, 32), recvKey = keys.copyOfRange(32, 64))
        s.soTimeout = RemoteProtocol.IDLE_TIMEOUT_MS.toInt()
        val queue = LinkedBlockingQueue<ViewerMsg>(8192)
        queue.offer(config)
        channel = ch
        outbox = queue
        onConnected()
        _state.value = State.Connected(hostName)

        // Escreve na rede e manda o ping a cada PING_INTERVAL_MS.
        val writer = thread(name = "zeus-remote-writer", isDaemon = true) {
            var lastPing = 0L
            try {
                while (channel === ch && !closed) {
                    val now = System.currentTimeMillis()
                    if (now - lastPing >= RemoteProtocol.PING_INTERVAL_MS) {
                        lastPing = now
                        val (type, data) = ViewerMsg.Ping(System.nanoTime()).encode()
                        ch.send(type, data)
                    }
                    val wait = maxOf(1L, RemoteProtocol.PING_INTERVAL_MS - (System.currentTimeMillis() - lastPing))
                    val msg = queue.poll(wait, TimeUnit.MILLISECONDS) ?: continue
                    val (type, data) = msg.encode()
                    ch.send(type, data)
                }
            } catch (_: InterruptedException) {
            } catch (_: Throwable) {
                runCatching { s.close() }
            }
        }
        try {
            while (!closed) {
                val rec = ch.receive()
                when (val msg = HostMsg.decode(rec.type, rec.data)) {
                    null -> Unit
                    is HostMsg.Pong -> _rtt.value = (System.nanoTime() - msg.time) / 1_000_000
                    else -> listener.onMessage(msg)
                }
            }
        } finally {
            channel = null
            outbox = null
            writer.interrupt()
        }
    }
}
