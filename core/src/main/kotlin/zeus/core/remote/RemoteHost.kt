package zeus.core.remote

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** O que o PC acessado precisa saber a cada conexão. */
interface RemoteHostConfig {
    val enabled: Boolean
    val credentials: RemoteCredentials?
    val hostId: String
    val hostName: String
    /** Motivo para recusar todo mundo agora, mostrado a quem tenta entrar. Null = atende. */
    val refusal: String? get() = null
}

data class RemoteViewerInfo(
    val sessionId: Long,
    val viewerId: String,
    val name: String,
    val platform: String,
    val address: String,
    val since: Long,
)

sealed class RemoteAccessEvent {
    abstract val time: Long
    data class Connected(val viewer: RemoteViewerInfo, override val time: Long = System.currentTimeMillis()) : RemoteAccessEvent()
    data class Disconnected(val viewer: RemoteViewerInfo, val reason: String?, override val time: Long = System.currentTimeMillis()) : RemoteAccessEvent()
    data class Refused(val name: String, val address: String, val reason: String, override val time: Long = System.currentTimeMillis()) : RemoteAccessEvent()
}

/** Captura e controle do PC durante uma sessão (implementado pelo app desktop). */
interface RemoteHostBackend {
    /** Mensagem do visualizador (mouse, teclado, configuração...). Chamada na thread de leitura. */
    fun onMessage(msg: ViewerMsg)
    fun stop()
}

/** Uma sessão autenticada, vista pelo [RemoteHostBackend]. */
class RemoteHostSession internal constructor(
    val viewer: RemoteViewerInfo,
    private val channel: SecureChannel,
    private val closer: () -> Unit,
) {
    private val open = AtomicBoolean(true)
    val isOpen: Boolean get() = open.get()

    fun send(msg: HostMsg) {
        if (!open.get()) throw IOException("Sessão encerrada")
        val (type, data) = msg.encode()
        try {
            channel.send(type, data)
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    fun close() {
        if (open.compareAndSet(true, false)) closer()
    }
}

/**
 * Lado do PC: autentica quem conecta (SRP com a senha do acesso remoto), bloqueia depois de
 * [RemoteProtocol.MAX_FAILURES] erros e entrega a sessão cifrada ao [RemoteHostBackend].
 */
class RemoteHostServer(
    private val config: RemoteHostConfig,
    private val backendFactory: (RemoteHostSession) -> RemoteHostBackend,
) {
    private val _sessions = MutableStateFlow<List<RemoteViewerInfo>>(emptyList())
    val sessions: StateFlow<List<RemoteViewerInfo>> = _sessions.asStateFlow()
    private val _events = MutableSharedFlow<RemoteAccessEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<RemoteAccessEvent> = _events.asSharedFlow()

    private val live = ConcurrentHashMap<Long, RemoteHostSession>()
    private val ids = AtomicLong(1)
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "zeus-remote-timer").apply { isDaemon = true } }
    private var failures = 0
    private var lockedUntil = 0L
    /** Quem foi encerrado aqui no PC e até quando fica de fora (o aparelho tenta voltar sozinho). */
    private val ended = ConcurrentHashMap<String, Long>()

    val maxSessions = 4

    fun isViewerActive(viewerId: String): Boolean = _sessions.value.any { it.viewerId == viewerId }

    /** Encerra um acesso a pedido de quem está no PC: o aparelho não volta sozinho. */
    fun disconnect(sessionId: Long) { live[sessionId]?.let(::end) }

    /** Encerra todos os acessos a pedido de quem está no PC. */
    fun endAll() { live.values.forEach(::end) }

    /** Fecha as conexões; quem estava acessando reconecta quando o PC voltar a atender. */
    fun disconnectAll() { live.values.forEach { it.close() } }

    /** Alguém acabou de ser encerrado e ainda está de fora. */
    val ending: Boolean get() = ended.values.any { it > System.currentTimeMillis() }

    private fun end(session: RemoteHostSession) {
        ended[session.viewer.viewerId] = System.currentTimeMillis() + ENDED_MS
        session.close()
    }

    private fun wasEnded(viewerId: String): Boolean {
        val now = System.currentTimeMillis()
        ended.values.removeIf { it <= now }
        return ended.containsKey(viewerId)
    }

    @Synchronized fun unlock() { failures = 0; lockedUntil = 0 }

    /** Atende uma conexão TYPE_REMOTE (o cabeçalho Zeus já foi lido). Bloqueia até a sessão acabar. */
    fun handle(ch: SocketChannel, address: String) {
        val authenticated = AtomicBoolean(false)
        val watchdog = timer.schedule({ if (!authenticated.get()) runCatching { ch.close() } }, RemoteProtocol.AUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        // Os fluxos do socket (e não Channels.newInputStream) permitem ler e escrever ao mesmo tempo.
        val rawIn = BufferedInputStream(ch.socket().getInputStream(), 64 * 1024)
        val rawOut = BufferedOutputStream(ch.socket().getOutputStream(), 64 * 1024)
        val inp = DataInputStream(rawIn)
        val out = DataOutputStream(rawOut)
        var viewerName = "?"
        try {
            val version = inp.readByte()
            if (version < 1) throw IOException("versão inválida")
            val viewerId = inp.readUTF()
            viewerName = inp.readUTF().take(80)
            val platform = inp.readUTF().take(20)
            val aBytes = inp.readBlob(1024)

            fun refuse(code: Byte, reason: String) {
                out.writeByte(code.toInt())
                if (code == RemoteProtocol.HELLO_LOCKED) out.writeLong(lockSecondsLeft()) else out.writeUTF(reason)
                out.flush()
                _events.tryEmit(RemoteAccessEvent.Refused(viewerName, address, reason))
            }

            val creds = config.credentials
            val refusal = config.refusal
            when {
                !config.enabled -> return refuse(RemoteProtocol.HELLO_DISABLED, "O acesso remoto está desligado neste PC")
                refusal != null -> return refuse(RemoteProtocol.HELLO_DISABLED, refusal)
                wasEnded(viewerId) -> return refuse(RemoteProtocol.HELLO_DISABLED, "O acesso foi encerrado no PC")
                creds == null -> return refuse(RemoteProtocol.HELLO_NO_PASSWORD, "Este PC ainda não tem senha de acesso remoto")
                lockSecondsLeft() > 0 -> return refuse(RemoteProtocol.HELLO_LOCKED, "Bloqueado por tentativas erradas")
                live.size >= maxSessions -> return refuse(RemoteProtocol.HELLO_BUSY, "Muitas sessões abertas neste PC")
            }

            val srp = Srp.Server(creds.verifier)
            val bBytes = Srp.pad(srp.publicB)
            out.writeByte(RemoteProtocol.HELLO_OK.toInt())
            out.writeUTF(config.hostId)
            out.writeUTF(config.hostName)
            out.writeBlob(creds.salt)
            out.writeInt(creds.iterations)
            out.writeBlob(bBytes)
            out.flush()

            val m1 = inp.readBlob(64)
            val aPad = Srp.pad(BigInteger(1, aBytes))
            val t = RemoteProtocol.transcript(viewerId, config.hostId, creds.salt, creds.iterations, aPad, bBytes)
            val k = runCatching { srp.session(BigInteger(1, aBytes)) }.getOrNull()
            val expected = k?.let { RemoteCrypto.hmac(it, "C".toByteArray(), t) }
            if (k == null || expected == null || !RemoteCrypto.equal(expected, m1)) {
                registerFailure()
                out.writeByte(RemoteProtocol.AUTH_FAIL.toInt())
                out.writeUTF("Senha incorreta")
                out.flush()
                _events.tryEmit(RemoteAccessEvent.Refused(viewerName, address, "Senha incorreta"))
                return
            }
            synchronized(this) { failures = 0 }
            out.writeByte(RemoteProtocol.AUTH_OK.toInt())
            out.writeBlob(RemoteCrypto.hmac(k, "S".toByteArray(), t, m1))
            out.flush()
            authenticated.set(true)

            val keys = RemoteCrypto.hkdf(k, t, "zeus-remote-keys".toByteArray(), 64)
            val channel = SecureChannel(rawIn, rawOut, sendKey = keys.copyOfRange(32, 64), recvKey = keys.copyOfRange(0, 32))
            runSession(ch, channel, RemoteViewerInfo(ids.getAndIncrement(), viewerId, viewerName, platform, address, System.currentTimeMillis()))
        } catch (_: Throwable) {
            // conexão caiu ou dados inválidos
        } finally {
            watchdog.cancel(false)
            runCatching { ch.close() }
        }
    }

    private fun runSession(ch: SocketChannel, channel: SecureChannel, info: RemoteViewerInfo) {
        val session = RemoteHostSession(info, channel) { runCatching { ch.close() } }
        live[info.sessionId] = session
        _sessions.update { it + info }
        _events.tryEmit(RemoteAccessEvent.Connected(info))
        val lastRx = AtomicLong(System.currentTimeMillis())
        val idle = timer.scheduleWithFixedDelay({
            if (System.currentTimeMillis() - lastRx.get() > RemoteProtocol.IDLE_TIMEOUT_MS) session.close()
        }, 2, 2, TimeUnit.SECONDS)
        var reason: String? = null
        var backend: RemoteHostBackend? = null
        try {
            backend = backendFactory(session)
            while (session.isOpen) {
                val rec = channel.receive()
                lastRx.set(System.currentTimeMillis())
                when (val msg = ViewerMsg.decode(rec.type, rec.data)) {
                    null -> Unit
                    is ViewerMsg.Ping -> session.send(HostMsg.Pong(msg.time))
                    else -> backend.onMessage(msg)
                }
            }
        } catch (e: Throwable) {
            if (session.isOpen) reason = e.message
        } finally {
            idle.cancel(false)
            session.close()
            runCatching { backend?.stop() }
            live.remove(info.sessionId)
            _sessions.update { list -> list.filter { it.sessionId != info.sessionId } }
            _events.tryEmit(RemoteAccessEvent.Disconnected(info, reason))
        }
    }

    @Synchronized private fun registerFailure() {
        failures++
        if (failures >= RemoteProtocol.MAX_FAILURES) {
            lockedUntil = System.currentTimeMillis() + RemoteProtocol.LOCK_MS
            failures = 0
        }
    }

    @Synchronized private fun lockSecondsLeft(): Long = ((lockedUntil - System.currentTimeMillis()) / 1000).coerceAtLeast(0)

    private companion object {
        /** Maior que a espera do visualizador entre duas tentativas de reconexão. */
        const val ENDED_MS = 15_000L
    }
}
