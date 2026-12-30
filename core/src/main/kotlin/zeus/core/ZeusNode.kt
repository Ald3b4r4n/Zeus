package zeus.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.ClosedChannelException
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Path
import java.security.SecureRandom
import java.util.BitSet
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Preferências que o núcleo consulta a cada transferência. */
interface NodeSettings {
    /** Quantidade de conexões TCP paralelas por transferência (1..16). */
    val streams: Int
    /** Aparelhos confiáveis têm os envios aceitos automaticamente. */
    fun isTrusted(deviceId: String): Boolean
}

/** Falha que não adianta repetir (arquivo de origem mudou, disco cheio, dados inválidos). */
internal class FatalTransferException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** O destinatário pausou. [auto] = o remetente deve tentar de novo sozinho. */
private class RemotePausedException(message: String, val auto: Boolean) : IOException(message)

/** O destinatário parece ser Zeus 1.1 ou anterior (sem retomada). */
private class FallbackToV1Exception : IOException("Protocolo v1")

/**
 * Um nó Zeus: escuta na porta TCP, anuncia-se na rede e envia/recebe arquivos.
 * O mesmo código roda no PC e no Android.
 *
 * Retomada (protocolo v2): toda transferência tem uma chave. O destinatário guarda quais pedaços
 * de [Protocol.CHUNK_SIZE] já gravou e mantém os arquivos parciais; ao retomar, o remetente manda
 * só o que falta. Com [stateDir], isso sobrevive a fechar ou atualizar o app.
 *
 * Com [remoteOnly], atende só o acesso remoto (tela de login do Windows, com o app fechado).
 */
class ZeusNode(
    identity: DeviceIdentity,
    private val sinks: SinkProvider,
    private val settings: NodeSettings,
    private val tcpPort: Int = Protocol.TCP_PORT,
    udpPort: Int = Protocol.UDP_PORT,
    enableDiscovery: Boolean = true,
    stateDir: Path? = null,
    private val sourceResolver: SourceResolver = LocalSourceResolver,
    private val remoteOnly: Boolean = false,
) {
    @Volatile var identity: DeviceIdentity = identity

    /** Atende conexões de acesso remoto (Zeus 2.0). Null = recusa. */
    @Volatile var remoteHandler: ((SocketChannel, String) -> Unit)? = null

    /** Só para testes: espera antes de cada pedaço enviado, para dar tempo de pausar no meio. */
    @Volatile internal var chunkDelayMs: Long = 0

    private val discovery: Discovery? = if (enableDiscovery) Discovery({ this.identity }, { boundPort }, udpPort) else null
    val peers: StateFlow<List<Peer>> = discovery?.peers ?: MutableStateFlow(emptyList())

    private val _transfers = MutableStateFlow<List<TransferSnapshot>>(emptyList())
    val transfers: StateFlow<List<TransferSnapshot>> = _transfers.asStateFlow()

    private val _offers = MutableStateFlow<List<IncomingOffer>>(emptyList())
    val offers: StateFlow<List<IncomingOffer>> = _offers.asStateFlow()

    private val _events = MutableSharedFlow<NodeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<NodeEvent> = _events.asSharedFlow()

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private val store = ResumeStore(stateDir)
    private val active = ConcurrentHashMap<Long, Transfer>()
    private val order = ArrayList<Long>() // mais recente primeiro
    private val pendingOffers = ConcurrentHashMap<Long, CompletableFuture<Boolean>>()
    private val sessions = ConcurrentHashMap<Long, IncomingSession>()
    private val outgoing = ConcurrentHashMap<Long, OutgoingJob>()
    private val incoming = ConcurrentHashMap<String, ReceiveJob>()
    private val incomingById = ConcurrentHashMap<Long, ReceiveJob>()
    private val connections = ConcurrentHashMap.newKeySet<SocketChannel>()
    private val random = SecureRandom()
    private val ioPool = Executors.newCachedThreadPool { r -> Thread(r, "zeus-io").apply { isDaemon = true } }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "zeus-timer").apply { isDaemon = true } }
    private val saving = AtomicBoolean(false)
    private var lastSave = 0L
    private var loaded = false

    @Volatile private var server: ServerSocketChannel? = null
    @Volatile private var ticker: java.util.concurrent.ScheduledFuture<*>? = null
    @Volatile private var retrier: java.util.concurrent.ScheduledFuture<*>? = null
    @Volatile var boundPort: Int = tcpPort
        private set

    // ------------------------------------------------------------------ ciclo de vida

    @Throws(IOException::class)
    fun start() {
        if (server != null) return
        val ssc = ServerSocketChannel.open()
        try {
            runCatching { ssc.setOption(StandardSocketOptions.SO_RCVBUF, Protocol.SOCKET_BUFFER) }
            ssc.bind(InetSocketAddress(tcpPort), 64)
        } catch (e: IOException) {
            runCatching { ssc.close() }
            throw IOException("Não foi possível abrir a porta $tcpPort (o Zeus já está aberto?)", e)
        }
        server = ssc
        boundPort = (ssc.localAddress as InetSocketAddress).port
        _listening.value = true
        synchronized(this) {
            if (!loaded) { loaded = true; runCatching { loadPersisted() } }
        }
        thread(name = "zeus-accept", isDaemon = true) { acceptLoop(ssc) }
        ticker = scheduler.scheduleAtFixedRate({ runCatching { tick() } }, 250, 250, TimeUnit.MILLISECONDS)
        retrier = scheduler.scheduleWithFixedDelay({ runCatching { retryPaused() } }, 1, 1, TimeUnit.SECONDS)
        runCatching { discovery?.start() }
    }

    val isRunning: Boolean get() = server != null

    /** Há transferência ou pedido usando a rede agora? (pausadas não contam) */
    val busy: Boolean get() = pendingOffers.isNotEmpty() || active.values.any { it.status.active }

    /** Para de ouvir. Transferências em andamento são pausadas e continuam no próximo [start]. */
    fun stop() {
        discovery?.stop()
        runCatching { server?.close() }
        server = null
        _listening.value = false
        ticker?.cancel(false)
        ticker = null
        retrier?.cancel(false)
        retrier = null
        active.values.forEach { if (it.resumable) it.pause(PauseKind.AUTO) else it.cancel() }
        pendingOffers.values.forEach { it.complete(false) }
    }

    /**
     * Derruba as conexões recebidas que continuam abertas depois de [stop]. No Windows, outro
     * programa só consegue abrir a mesma porta quando não resta nenhuma.
     */
    fun dropConnections() {
        connections.forEach { ch ->
            runCatching { ch.setOption(StandardSocketOptions.SO_LINGER, 0) } // sem espera no fechamento
            runCatching { ch.close() }
        }
    }

    fun refreshDiscovery() = discovery?.refresh()
    fun addManualPeer(host: String) = discovery?.addManual(host)
    fun removeManualPeer(host: String) = discovery?.removeManual(host)
    /** Sonda também estes endereços a cada ciclo (aparelhos do Tailscale). */
    fun setExtraProbeTargets(hosts: List<String>) { discovery?.extraTargets = hosts }

    // ------------------------------------------------------------------ API para a interface

    fun respond(offerId: Long, accept: Boolean) {
        pendingOffers[offerId]?.complete(accept)
    }

    /** Pausa uma transferência em andamento (os dados já transferidos ficam guardados). */
    fun pause(transferId: Long) {
        active[transferId]?.pause(PauseKind.USER)
    }

    /** Continua uma transferência pausada de onde parou. */
    fun resume(transferId: Long) {
        outgoing[transferId]?.let { job ->
            if (job.t.status != TransferStatus.PAUSED) return
            job.userPaused = false
            job.autoRetry = true
            job.failures = 0
            job.nextTry = 0
            job.t.note = "Retomando…"
            publishTransfers()
            return
        }
        val job = incomingById[transferId] ?: return
        if (job.t.status != TransferStatus.PAUSED) return
        job.userPaused = false
        persistReceive(job)
        val key = job.key ?: return
        job.t.note = "Pedindo para ${job.senderName} continuar…"
        publishTransfers()
        val host = peers.value.firstOrNull { it.id == job.senderId }?.host ?: job.senderHost
        ioPool.execute {
            val ok = sendCtrl(host, job.senderPort, key, Protocol.CTRL_RESUME)
            if (!ok && job.t.status == TransferStatus.PAUSED) {
                job.t.note = "${job.senderName} não está acessível agora. Continua quando ele voltar a enviar."
                publishTransfers()
            }
        }
    }

    fun cancel(transferId: Long) {
        val t = active[transferId] ?: return
        if (t.status != TransferStatus.PAUSED) { t.cancel(); return }
        outgoing[transferId]?.let { job ->
            if (job.running.get()) { t.cancel(); return }
            t.cancelled = true
            t.finish(TransferStatus.CANCELLED)
            afterSenderAttempt(job)
            notifyCancel(job.peer.host, job.peer.port, job.key)
            return
        }
        incomingById[transferId]?.let { job ->
            discardReceive(job, TransferStatus.CANCELLED, null)
            job.key?.let { notifyCancel(job.senderHost, job.senderPort, it) }
        }
    }

    /**
     * Pausa tudo que está em andamento para o app poder ser fechado ou atualizado; ao abrir de novo,
     * as transferências continuam sozinhas. Espera até [waitMs] o estado ser salvo.
     */
    fun pauseAll(waitMs: Long = 4_000) {
        val running = active.values.filter { it.status.active }
        running.forEach { if (it.resumable) it.pause(PauseKind.AUTO) }
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline && running.any { it.resumable && it.status.active }) Thread.sleep(50)
        incoming.values.forEach { persistReceive(it) }
    }

    fun clearFinished() {
        synchronized(order) {
            val it = order.iterator()
            while (it.hasNext()) {
                val id = it.next()
                val t = active[id]
                if (t == null || t.status.finished) { it.remove(); active.remove(id) }
            }
        }
        publishTransfers()
    }

    /** Envia [sources] para [peer]. Retorna o id da transferência; o progresso sai em [transfers]. */
    fun send(peer: Peer, sources: List<FileSource>, onDone: ((TransferSnapshot) -> Unit)? = null): Long {
        require(sources.isNotEmpty()) { "Nada para enviar" }
        val id = newId()
        val files = sources.map { OfferFile(PathSanitizer.clean(it.relativePath), it.size) }
        val t = Transfer(id, Direction.SEND, peer.name, files)
        t.resumable = peer.id !in v1Peers
        val job = OutgoingJob(t, peer, sources, UUID.randomUUID().toString(), sources.all { it.locator != null }, onDone, System.currentTimeMillis())
        outgoing[id] = job
        register(t)
        if (job.persist) saveSend(job)
        attempt(job)
        return id
    }

    // ------------------------------------------------------------------ remetente

    private inner class OutgoingJob(
        val t: Transfer,
        @Volatile var peer: Peer,
        val sources: List<FileSource>,
        val key: String,
        val persist: Boolean,
        val onDone: ((TransferSnapshot) -> Unit)?,
        val createdAt: Long,
    ) {
        val running = AtomicBoolean(false)
        @Volatile var userPaused = false
        @Volatile var autoRetry = false
        @Volatile var nextTry = 0L
        @Volatile var failures = 0
        @Volatile var v1 = peer.id in v1Peers
    }

    /** Aparelhos que responderam como Zeus 1.1 ou anterior (sem retomada). */
    private val v1Peers = ConcurrentHashMap.newKeySet<String>()

    private fun attempt(job: OutgoingJob) {
        if (!job.running.compareAndSet(false, true)) return
        val t = job.t
        t.resetForAttempt(t.bytes.get())
        ioPool.execute {
            var err: Throwable? = null
            try {
                try {
                    runSender(job)
                } catch (e: FallbackToV1Exception) {
                    job.v1 = true
                    v1Peers += job.peer.id
                    t.resumable = false
                    t.resetForAttempt(0)
                    runSender(job)
                }
            } catch (e: Throwable) {
                err = e
            }
            try {
                if (err != null || t.status.active) handleSenderEnd(job, err ?: IOException("Transferência interrompida"))
            } finally {
                job.running.set(false)
                afterSenderAttempt(job)
            }
        }
    }

    private fun handleSenderEnd(job: OutgoingJob, e: Throwable) {
        val t = job.t
        val peerName = job.peer.name
        when {
            t.status.finished -> {}
            t.cancelled -> {
                t.finish(TransferStatus.CANCELLED)
                if (t.resumable) notifyCancel(job.peer.host, job.peer.port, job.key)
            }
            e is RemotePausedException -> {
                job.userPaused = !e.auto
                job.autoRetry = e.auto
                job.failures = 0
                job.nextTry = System.currentTimeMillis() + Protocol.RETRY_INTERVAL_MS
                t.markPaused(e.message ?: "Pausado por $peerName")
            }
            t.pauseRequested == PauseKind.USER -> {
                job.userPaused = true
                job.autoRetry = false
                t.markPaused("Pausado por você")
            }
            t.pauseRequested == PauseKind.AUTO -> {
                job.userPaused = false
                job.autoRetry = true
                job.nextTry = System.currentTimeMillis() + Protocol.RETRY_INTERVAL_MS
                t.markPaused("Pausado. Continua sozinho quando o Zeus voltar.")
            }
            e is FatalTransferException || t.fatal -> t.finish(TransferStatus.FAILED, t.error ?: errorText(e))
            !job.v1 && e is IOException -> {
                job.autoRetry = true
                job.failures++
                job.nextTry = System.currentTimeMillis() + (Protocol.RETRY_INTERVAL_MS * job.failures).coerceAtMost(30_000)
                val neverConnected = e is java.net.ConnectException || e is java.net.NoRouteToHostException ||
                    e is java.net.SocketTimeoutException || e is java.net.UnknownHostException
                t.markPaused(
                    if (neverConnected) "Aguardando $peerName ficar disponível na rede…"
                    else "Conexão perdida. Tentando de novo…",
                )
            }
            else -> t.finish(TransferStatus.FAILED, t.error ?: errorText(e))
        }
    }

    private fun afterSenderAttempt(job: OutgoingJob) {
        val t = job.t
        if (t.status.finished) {
            store.deleteSend(job.key)
            outgoing.remove(t.id)
            onFinished(t)
            job.onDone?.invoke(t.snapshot())
        } else {
            if (job.persist) saveSend(job)
            publishTransfers()
        }
    }

    /** Tenta de novo, sozinho, os envios interrompidos por queda de rede, atualização ou app fechado. */
    private fun retryPaused() {
        val now = System.currentTimeMillis()
        for (job in outgoing.values) {
            if (job.t.status != TransferStatus.PAUSED || !job.autoRetry || job.running.get() || now < job.nextTry) continue
            if (now - job.createdAt > Protocol.RESUME_MAX_AGE_MS) {
                job.t.finish(TransferStatus.FAILED, "Pausada há mais de 7 dias")
                afterSenderAttempt(job)
                continue
            }
            // O IP pode ter mudado (DHCP): usa o endereço mais recente anunciado na rede.
            peers.value.firstOrNull { it.id == job.peer.id }?.let { fresh ->
                if (fresh.host != job.peer.host || fresh.port != job.peer.port) job.peer = job.peer.copy(host = fresh.host, port = fresh.port)
            }
            attempt(job)
        }
    }

    private fun saveSend(job: OutgoingJob) {
        if (!job.persist || job.v1) return
        store.saveSend(
            SendRecord(
                key = job.key, peerId = job.peer.id, peerName = job.peer.name, peerPlatform = job.peer.platform,
                host = job.peer.host, port = job.peer.port, files = job.t.files, locators = job.sources.map { it.locator!! },
                userPaused = job.userPaused, createdAt = job.createdAt,
            ),
        )
    }

    private fun runSender(job: OutgoingJob) {
        val t = job.t
        val peer = job.peer
        val sources = job.sources
        val v2 = !job.v1
        val control = Protocol.connect(peer.host, peer.port)
        t.control = control
        if (t.cancelled || t.pauseRequested != null) { runCatching { control.close() }; throw ClosedChannelException() }
        val out = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(control), 64 * 1024))
        val inp = DataInputStream(BufferedInputStream(Channels.newInputStream(control), 64 * 1024))
        val me = identity
        val wanted = settings.streams.coerceIn(1, Protocol.MAX_STREAMS)
        val sessionId = newId()
        val version = if (v2) Protocol.VERSION else Protocol.VERSION_1

        out.writeInt(Protocol.MAGIC)
        out.writeByte(version.toInt())
        out.writeByte(Protocol.TYPE_OFFER.toInt())
        out.writeLong(sessionId)
        out.writeStr(me.id)
        out.writeStr(me.name)
        out.writeStr(me.platform)
        out.writeInt(wanted)
        out.writeInt(t.files.size)
        for (f in t.files) {
            out.writeStr(f.path)
            out.writeLong(f.size)
        }
        if (v2) {
            out.writeStr(job.key)
            out.writeLong(Protocol.CHUNK_SIZE)
            out.writeInt(boundPort)
        }
        out.flush()
        val offeredAt = System.currentTimeMillis()

        val decision = try {
            inp.readByte()
        } catch (e: EOFException) {
            // Zeus 1.1 ou anterior fecha na hora uma oferta v2: tenta de novo no formato antigo.
            if (v2 && peer.id !in v2Peers && System.currentTimeMillis() - offeredAt < 3_000 && !t.cancelled && t.pauseRequested == null) {
                runCatching { control.close() }
                throw FallbackToV1Exception()
            }
            throw e
        }
        val accepted = inp.readInt()
        if (decision != Protocol.DECISION_ACCEPT) {
            t.finish(TransferStatus.REJECTED, "Recusado por ${peer.name}")
            return
        }
        val all = planChunks(sources.map { it.size })
        val done = BitSet()
        if (v2) {
            v2Peers += peer.id
            val n = inp.readInt()
            if (n < 0 || n > all.size) throw FatalTransferException("Resposta inválida do outro aparelho")
            repeat(n) {
                val i = inp.readInt()
                if (i < 0 || i >= all.size) throw FatalTransferException("Resposta inválida do outro aparelho")
                done.set(i)
            }
        }
        t.resumable = v2
        if (t.cancelled) throw ClosedChannelException()

        val chunks = all.filterIndexed { i, _ -> !done[i] }
        val alreadyDone = all.withIndex().sumOf { (i, c) -> if (done[i]) c.length.toLong() else 0L }
        val streams = accepted.coerceIn(1, Protocol.MAX_STREAMS).coerceAtMost(maxOf(1, chunks.size))
        out.writeInt(streams)
        out.flush()
        t.streams = streams
        t.status = TransferStatus.RUNNING
        t.startData(alreadyDone)
        job.failures = 0

        val next = AtomicInteger(0)
        val latch = CountDownLatch(streams)
        repeat(streams) {
            ioPool.execute {
                try {
                    sendStream(t, peer, sources, chunks, next, sessionId, version)
                } catch (e: Throwable) {
                    t.fail(if (t.cancelled) "Cancelado" else errorText(e), e is FatalTransferException)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
        if (t.cancelled) throw ClosedChannelException()
        if (t.pauseRequested != null) throw ClosedChannelException()
        t.error?.let { local ->
            // Tenta descobrir o motivo real do outro lado (ex.: disco cheio, pausa).
            val w = scheduler.schedule({ runCatching { control.close() } }, 3, TimeUnit.SECONDS)
            val remote = try {
                runCatching { readResult(inp) }.getOrNull()
            } finally {
                w.cancel(false)
            }
            if (remote != null) remote.throwIfNotOk()
            throw if (t.fatal) FatalTransferException(local) else IOException(local)
        }

        // Espera a confirmação de que tudo foi gravado do outro lado.
        readResult(inp).throwIfNotOk()
        t.finish(TransferStatus.DONE)
    }

    private class Result(val code: Byte, val message: String, val auto: Boolean) {
        fun throwIfNotOk() {
            when (code) {
                Protocol.RESULT_OK -> return
                Protocol.RESULT_PAUSED -> throw RemotePausedException(message, auto)
                else -> throw FatalTransferException(message.ifBlank { "Falha no outro aparelho" })
            }
        }
    }

    private fun readResult(inp: DataInputStream): Result {
        val code = inp.readByte()
        val message = inp.readStr()
        val auto = if (code == Protocol.RESULT_PAUSED) inp.readByte().toInt() != 0 else false
        return Result(code, message, auto)
    }

    /** Aparelhos que já responderam no protocolo v2. */
    private val v2Peers = ConcurrentHashMap.newKeySet<String>()

    private fun sendStream(t: Transfer, peer: Peer, sources: List<FileSource>, chunks: List<Chunk>, next: AtomicInteger, sessionId: Long, version: Byte) {
        val ch = Protocol.connect(peer.host, peer.port)
        t.track(ch)
        ch.use {
            val header = ByteBuffer.allocate(14 + Protocol.FRAME_HEADER)
            header.putInt(Protocol.MAGIC).put(version).put(Protocol.TYPE_DATA).putLong(sessionId).flip()
            ch.writeFully(header)

            var fallback: ByteBuffer? = null
            var openIndex = -1
            var open: FileChannel? = null
            try {
                while (true) {
                    if (t.cancelled || t.error != null || t.pauseRequested != null) throw ClosedChannelException()
                    val i = next.getAndIncrement()
                    if (i >= chunks.size) break
                    val c = chunks[i]
                    if (chunkDelayMs > 0) Thread.sleep(chunkDelayMs)
                    header.clear()
                    header.putInt(c.file).putLong(c.offset).putInt(c.length).flip()
                    ch.writeFully(header)
                    if (c.length == 0) continue
                    if (openIndex != c.file) {
                        open?.close()
                        open = try {
                            sources[c.file].open()
                        } catch (e: Exception) {
                            throw FatalTransferException("Não foi possível abrir ${sources[c.file].relativePath}", e)
                        }
                        openIndex = c.file
                    }
                    val fc = open!!
                    var pos = c.offset
                    var rem = c.length.toLong()
                    while (rem > 0) {
                        var n = fc.transferTo(pos, minOf(rem, 4L shl 20), ch)
                        if (n <= 0) {
                            // Sem zero-copy (ou arquivo encolheu): cópia via buffer.
                            val buf = fallback ?: ByteBuffer.allocateDirect(Protocol.IO_BUFFER).also { fallback = it }
                            buf.clear()
                            if (rem < buf.capacity()) buf.limit(rem.toInt())
                            val r = fc.read(buf, pos)
                            if (r < 0) throw FatalTransferException("O arquivo ${sources[c.file].relativePath} mudou durante o envio")
                            buf.flip()
                            ch.writeFully(buf)
                            n = r.toLong()
                        }
                        pos += n
                        rem -= n
                        t.bytes.addAndGet(n)
                    }
                }
            } finally {
                runCatching { open?.close() }
            }
            header.clear()
            header.putInt(Protocol.END_OF_STREAM).putLong(0).putInt(0).flip()
            ch.writeFully(header)
        }
    }

    // ------------------------------------------------------------------ servidor / destinatário

    private fun acceptLoop(ssc: ServerSocketChannel) {
        while (ssc.isOpen) {
            val ch = try { ssc.accept() } catch (e: IOException) { if (!ssc.isOpen) return else continue }
            Protocol.tuneSocket(ch)
            connections += ch
            ioPool.execute { handleConnection(ch) }
        }
    }

    private fun handleConnection(ch: SocketChannel) {
        val host = (ch.remoteAddress as? InetSocketAddress)?.address?.hostAddress ?: "?"
        // Fecha conexões que não se identificam a tempo.
        val identified = AtomicBoolean(false)
        val watchdog = scheduler.schedule({ if (!identified.get()) runCatching { ch.close() } }, Protocol.HANDSHAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        try {
            val head = ByteBuffer.allocate(6)
            ch.readFully(head)
            head.flip()
            if (head.int != Protocol.MAGIC) throw IOException("Conexão desconhecida")
            val version = head.get()
            if (version < Protocol.VERSION_1 || version > Protocol.VERSION) throw IOException("Versão de protocolo incompatível ($version)")
            val type = head.get()
            if (remoteOnly && type != Protocol.TYPE_REMOTE) {
                identified.set(true)
                // Recusa na hora seria lida como "Zeus antigo" pelo remetente; depois de um tempo, ele
                // pausa o envio e tenta de novo sozinho até o app abrir.
                if (type == Protocol.TYPE_OFFER) Thread.sleep(REMOTE_ONLY_OFFER_DELAY_MS)
                throw IOException("Só o acesso remoto está disponível")
            }
            when (type) {
                Protocol.TYPE_OFFER -> handleOffer(ch, host, identified, version)
                Protocol.TYPE_DATA -> {
                    val sid = ByteBuffer.allocate(8)
                    ch.readFully(sid)
                    sid.flip()
                    val session = sessions[sid.long] ?: throw IOException("Sessão desconhecida")
                    identified.set(true)
                    session.runStream(ch)
                }
                Protocol.TYPE_CTRL -> {
                    identified.set(true)
                    handleCtrl(ch, host)
                }
                Protocol.TYPE_REMOTE -> {
                    val handler = remoteHandler ?: throw IOException("Acesso remoto desligado")
                    identified.set(true) // o acesso remoto tem o próprio prazo de autenticação
                    handler(ch, host)
                }
                else -> throw IOException("Tipo de conexão desconhecido")
            }
        } catch (_: Throwable) {
            runCatching { ch.close() }
        } finally {
            watchdog.cancel(false)
            connections -= ch
        }
    }

    /** Pedido avulso de outro aparelho: retomar ou cancelar uma transferência pausada. */
    private fun handleCtrl(ch: SocketChannel, host: String) {
        ch.use {
            val inp = DataInputStream(BufferedInputStream(Channels.newInputStream(ch), 4096))
            val from = inp.readStr()
            val key = inp.readStr()
            val op = inp.readByte()
            // Lado remetente: o envio com esta chave para este aparelho.
            outgoing.values.firstOrNull { it.key == key && it.peer.id == from }?.let { job ->
                when (op) {
                    Protocol.CTRL_RESUME -> if (job.t.status == TransferStatus.PAUSED) {
                        job.peer = job.peer.copy(host = host)
                        job.userPaused = false
                        job.autoRetry = true
                        job.failures = 0
                        job.nextTry = 0
                        job.t.note = "Retomando a pedido de ${job.peer.name}…"
                        publishTransfers()
                    }
                    Protocol.CTRL_CANCEL -> if (job.t.status == TransferStatus.PAUSED && !job.running.get()) {
                        job.t.cancelled = true
                        job.t.finish(TransferStatus.CANCELLED, "Cancelado por ${job.peer.name}")
                        afterSenderAttempt(job)
                    } else {
                        job.t.cancel()
                    }
                }
                return
            }
            // Lado destinatário: o remetente desistiu.
            incoming["$from/$key"]?.let { job ->
                if (op == Protocol.CTRL_CANCEL) {
                    job.t.cancel()
                    // Se já estava pausado (ou acabou de pausar), apaga os parciais agora.
                    discardIfCancelled(job)
                }
            }
        }
    }

    private fun sendCtrl(host: String, port: Int, key: String, op: Byte): Boolean = runCatching {
        Protocol.connect(host, port).use { ch ->
            val out = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(ch), 4096))
            out.writeInt(Protocol.MAGIC)
            out.writeByte(Protocol.VERSION.toInt())
            out.writeByte(Protocol.TYPE_CTRL.toInt())
            out.writeStr(identity.id)
            out.writeStr(key)
            out.writeByte(op.toInt())
            out.flush()
        }
    }.isSuccess

    private fun notifyCancel(host: String, port: Int, key: String) {
        ioPool.execute { sendCtrl(host, port, key, Protocol.CTRL_CANCEL) }
    }

    private fun handleOffer(ch: SocketChannel, host: String, identified: AtomicBoolean, version: Byte) {
        val inp = DataInputStream(BufferedInputStream(Channels.newInputStream(ch), 64 * 1024))
        val out = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(ch), 64 * 1024))
        val sessionId = inp.readLong()
        val senderId = inp.readStr()
        val senderName = inp.readStr()
        val platform = inp.readStr()
        val wanted = inp.readInt()
        val count = inp.readInt()
        if (count < 1 || count > Protocol.MAX_FILES) throw IOException("Quantidade de arquivos inválida")
        val files = ArrayList<OfferFile>(count)
        repeat(count) {
            val path = PathSanitizer.clean(inp.readStr())
            val size = inp.readLong()
            if (size < 0) throw IOException("Tamanho inválido")
            files += OfferFile(path, size)
        }
        var key: String? = null
        var chunkSize = Protocol.CHUNK_SIZE
        var senderPort = Protocol.TCP_PORT
        if (version >= Protocol.VERSION) {
            key = inp.readStr().takeIf { it.isNotBlank() }
            chunkSize = inp.readLong()
            if (chunkSize < (1L shl 20) || chunkSize > (256L shl 20)) throw IOException("Tamanho de pedaço inválido")
            senderPort = inp.readInt().takeIf { it in 1..65535 } ?: Protocol.TCP_PORT
        }
        identified.set(true)

        val mapKey = key?.let { "$senderId/$it" }
        var existing = mapKey?.let { incoming[it] }
        if (existing != null && (existing.files != files || existing.chunkSize != chunkSize)) {
            // Mesma chave com outra lista de arquivos: o parcial antigo não serve mais.
            discardReceive(existing, TransferStatus.CANCELLED, "Substituída por um novo envio")
            existing = null
        }
        if (existing != null && existing.t.status.active) {
            // O remetente reconectou antes de percebermos a queda: encerra a sessão antiga.
            existing.t.pause(PauseKind.AUTO)
            val deadline = System.currentTimeMillis() + 10_000
            while (existing.t.status.active && System.currentTimeMillis() < deadline) Thread.sleep(50)
        }
        if (existing != null && existing.t.status != TransferStatus.PAUSED) existing = null

        val offer = IncomingOffer(sessionId, senderId, senderName, platform, host, files)
        // Retomada de algo que já foi aceito não pergunta de novo.
        val accept = existing != null || settings.isTrusted(senderId) || askUser(offer)
        val streams = wanted.coerceIn(1, Protocol.MAX_STREAMS)
        if (!accept) {
            out.writeByte(Protocol.DECISION_REJECT.toInt())
            out.writeInt(0)
            out.flush()
            ch.close()
            return
        }

        val job = existing ?: ReceiveJob(
            Transfer(newId(), Direction.RECEIVE, senderName, files), key, senderId, senderName, host, chunkSize, files, System.currentTimeMillis(),
        ).also { j ->
            j.t.resumable = key != null
            if (mapKey != null) incoming[mapKey] = j
            incomingById[j.t.id] = j
            register(j.t)
        }
        val t = job.t
        job.senderHost = host
        job.senderPort = senderPort
        job.senderName = senderName
        job.prepareResume()
        t.resetForAttempt(job.doneBytes())
        val session = IncomingSession(job, version)
        sessions[sessionId] = session
        job.session = session
        t.control = ch
        publishTransfers()
        try {
            out.writeByte(Protocol.DECISION_ACCEPT.toInt())
            out.writeInt(streams)
            if (version >= Protocol.VERSION) {
                val done = job.doneSnapshot()
                out.writeInt(done.cardinality())
                var i = done.nextSetBit(0)
                while (i >= 0) { out.writeInt(i); i = done.nextSetBit(i + 1) }
            }
            out.flush()
            val actual = inp.readInt()
            if (actual < 1 || actual > Protocol.MAX_STREAMS) throw IOException("Quantidade de conexões inválida")
            t.streams = actual
            t.startData(job.doneBytes())
            persistReceive(job)
            session.awaitStreams(actual)

            val pause = t.pauseRequested
            when {
                t.cancelled -> {
                    sendResult(out, Protocol.RESULT_FAIL, "Cancelado pelo destinatário")
                    t.finish(TransferStatus.CANCELLED)
                }
                pause != null && key != null -> {
                    sendResult(out, Protocol.RESULT_PAUSED, "Pausado por ${identity.name}", auto = pause == PauseKind.AUTO)
                    pauseReceive(job, session, pause == PauseKind.USER, if (pause == PauseKind.USER) "Pausado por você" else "Pausado. Continua quando ${job.senderName} reenviar.")
                }
                else -> {
                    val failure = t.error ?: session.incompleteReason()
                    if (failure == null) {
                        t.savedTo = session.savedLocation()
                        sendResult(out, Protocol.RESULT_OK, "ok")
                        t.finish(TransferStatus.DONE)
                    } else if (key != null && !t.fatal) {
                        // Queda de rede: guarda o que chegou e espera o remetente voltar.
                        sendResult(out, Protocol.RESULT_PAUSED, "Conexão interrompida", auto = true)
                        pauseReceive(job, session, false, "Conexão interrompida. Continua quando ${job.senderName} reconectar.")
                    } else {
                        sendResult(out, Protocol.RESULT_FAIL, failure)
                        t.finish(TransferStatus.FAILED, failure)
                    }
                }
            }
        } catch (e: Throwable) {
            if (key != null && !t.cancelled && !t.fatal && !t.status.finished) {
                pauseReceive(job, session, t.pauseRequested == PauseKind.USER, "Conexão interrompida. Continua quando ${job.senderName} reconectar.")
            } else {
                finishWithError(t, e)
            }
        } finally {
            if (t.status.active) {
                if (key != null && !t.cancelled && !t.fatal) pauseReceive(job, session, false, "Conexão interrompida. Continua quando ${job.senderName} reconectar.")
                else finishWithError(t, IOException("Transferência interrompida"))
            }
            sessions.remove(sessionId)
            job.session = null
            if (t.status.finished) {
                session.abortIncomplete()
                job.abortAll()
                if (forgetReceive(job)) onFinished(t)
            } else {
                publishTransfers()
            }
        }
    }

    private fun sendResult(out: DataOutputStream, code: Byte, message: String, auto: Boolean = false) {
        runCatching {
            out.writeByte(code.toInt())
            out.writeStr(message)
            if (code == Protocol.RESULT_PAUSED) out.writeByte(if (auto) 1 else 0)
            out.flush()
        }
    }

    private fun pauseReceive(job: ReceiveJob, session: IncomingSession, byUser: Boolean, note: String) {
        session.suspendAll()
        job.userPaused = byUser
        job.t.markPaused(note)
        persistReceive(job)
        // O remetente pode ter cancelado enquanto a conexão caía: não fica pausado à toa.
        discardIfCancelled(job)
    }

    private fun discardIfCancelled(job: ReceiveJob) = synchronized(job) {
        if (job.t.cancelled && job.t.status == TransferStatus.PAUSED) {
            discardReceive(job, TransferStatus.CANCELLED, "Cancelado por ${job.senderName}")
        }
    }

    /** Apaga os parciais de um recebimento pausado e o encerra. */
    private fun discardReceive(job: ReceiveJob, status: TransferStatus, message: String?) {
        if (status == TransferStatus.CANCELLED) job.t.cancelled = true
        // Apaga parciais e estado salvo antes de publicar o status final.
        job.abortAll()
        val first = forgetReceive(job)
        job.t.finish(status, message)
        if (first) onFinished(job.t)
    }

    /** Tira o recebimento das listas; false se outra thread já tinha feito isso. */
    private fun forgetReceive(job: ReceiveJob): Boolean {
        job.key?.let { k ->
            incoming.remove("${job.senderId}/$k", job)
            store.deleteReceive(job.senderId, k)
        }
        return incomingById.remove(job.t.id) != null
    }

    private fun askUser(offer: IncomingOffer): Boolean {
        val future = CompletableFuture<Boolean>()
        pendingOffers[offer.id] = future
        _offers.value = _offers.value + offer
        _events.tryEmit(NodeEvent.OfferReceived(offer))
        return try {
            future.get(Protocol.OFFER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            false
        } finally {
            pendingOffers.remove(offer.id)
            _offers.value = _offers.value.filter { it.id != offer.id }
            _events.tryEmit(NodeEvent.OfferClosed(offer.id))
        }
    }

    /**
     * Estado de um recebimento que sobrevive entre tentativas: pedaços já gravados, parciais e
     * arquivos concluídos. [key] null = remetente antigo (sem retomada).
     */
    private inner class ReceiveJob(
        val t: Transfer,
        val key: String?,
        val senderId: String,
        @Volatile var senderName: String,
        @Volatile var senderHost: String,
        val chunkSize: Long,
        val files: List<OfferFile>,
        val createdAt: Long,
    ) {
        val sizes = files.map { it.size }
        val bases = chunkBases(sizes, chunkSize)
        private val done = BitSet()
        val locators = arrayOfNulls<String>(files.size)
        val saved = arrayOfNulls<String>(files.size)
        val committed = BooleanArray(files.size)
        /** Parciais reabertos na preparação da retomada, entregues à sessão. */
        val preopened = arrayOfNulls<FileSink>(files.size)
        @Volatile var userPaused = false
        @Volatile var senderPort = Protocol.TCP_PORT
        @Volatile var session: IncomingSession? = null
        @Volatile var dirty = false

        fun chunkCount(i: Int): Long = if (sizes[i] == 0L) 1 else (sizes[i] + chunkSize - 1) / chunkSize
        fun chunkLength(i: Int, k: Long): Long = if (sizes[i] == 0L) 0 else minOf(chunkSize, sizes[i] - k * chunkSize)

        fun globalIndex(i: Int, offset: Long): Int = (bases[i] + offset / chunkSize).toInt()

        @Synchronized fun markDone(g: Int) { done.set(g); dirty = true }
        @Synchronized fun isDone(g: Int) = done[g]
        @Synchronized fun doneSnapshot(): BitSet = done.clone() as BitSet
        @Synchronized fun restore(bits: BitSet) { done.clear(); done.or(bits) }

        @Synchronized
        fun doneBytesOf(i: Int): Long {
            var sum = 0L
            val base = bases[i].toInt()
            for (k in 0 until chunkCount(i)) if (done[base + k.toInt()]) sum += chunkLength(i, k)
            return sum
        }

        fun doneBytes(): Long = files.indices.sumOf { if (committed[it]) sizes[it] else doneBytesOf(it) }

        @Synchronized
        private fun clearFile(i: Int) {
            val base = bases[i].toInt()
            done.clear(base, base + chunkCount(i).toInt())
        }

        @Synchronized
        private fun setFile(i: Int) {
            val base = bases[i].toInt()
            done.set(base, base + chunkCount(i).toInt())
        }

        /** Reabre os parciais que já têm dados; o que não puder ser reaberto recomeça do zero. */
        fun prepareResume() {
            for (i in files.indices) {
                if (committed[i]) { setFile(i); continue }
                if (preopened[i] != null) continue
                val loc = locators[i]
                if (doneBytesOf(i) == 0L && (sizes[i] > 0 || !fileHasDone(i))) {
                    if (loc != null) { runCatching { sinks.discard(loc) }; locators[i] = null }
                    continue
                }
                val sink = loc?.let { runCatching { sinks.reopen(it, files[i].path, sizes[i]) }.getOrNull() }
                if (sink == null) {
                    clearFile(i)
                    locators[i] = null
                    continue
                }
                if (doneBytesOf(i) == sizes[i]) {
                    // Tudo chegou mas o app fechou antes de concluir o arquivo.
                    runCatching { saved[i] = sink.commit(); committed[i] = true; locators[i] = null }
                        .onFailure { runCatching { sink.abort() }; clearFile(i); locators[i] = null }
                } else {
                    preopened[i] = sink
                }
            }
            dirty = true
        }

        @Synchronized private fun fileHasDone(i: Int): Boolean = done[bases[i].toInt()]

        fun abortAll() {
            for (i in files.indices) {
                if (committed[i]) continue
                val s = preopened[i]
                if (s != null) { runCatching { s.abort() }; preopened[i] = null }
                else locators[i]?.let { runCatching { sinks.discard(it) } }
                locators[i] = null
            }
            session?.abortIncomplete()
        }

        fun record(): ReceiveRecord = ReceiveRecord(
            key = key!!, senderId = senderId, senderName = senderName, senderHost = senderHost, senderPort = senderPort, chunkSize = chunkSize,
            files = files, locators = locators.copyOf(), saved = saved.copyOf(), done = doneSnapshot(),
            userPaused = userPaused, createdAt = createdAt,
        )
    }

    private fun persistReceive(job: ReceiveJob, flush: Boolean = true) {
        if (job.key == null || job.t.status.finished) return
        // Primeiro o retrato dos pedaços, depois o flush: tudo no retrato já está no disco.
        val rec = job.record()
        if (flush) job.session?.forceAll()
        job.dirty = false
        store.saveReceive(rec)
    }

    /** Lado destinatário de uma tentativa de recebimento. */
    private inner class IncomingSession(val job: ReceiveJob, private val version: Byte) {
        private val t = job.t
        private val files = job.files
        private val states = Array(files.size) { FileState(it) }
        private val attached = AtomicInteger(0)
        private val finishedStreams = AtomicInteger(0)
        private val lock = java.util.concurrent.locks.ReentrantLock()
        private val changed = lock.newCondition()

        fun awaitStreams(expected: Int) {
            val deadline = System.currentTimeMillis() + Protocol.HANDSHAKE_TIMEOUT_MS
            lock.lock()
            try {
                while (finishedStreams.get() < expected) {
                    if (t.cancelled || t.error != null || t.pauseRequested != null) {
                        // Espera as threads de dados soltarem os arquivos antes de seguir.
                        if (finishedStreams.get() >= attached.get()) return
                    } else if (attached.get() < expected && System.currentTimeMillis() > deadline) {
                        t.fail("O remetente não abriu as conexões de dados")
                        continue
                    }
                    changed.await(500, TimeUnit.MILLISECONDS)
                }
            } finally {
                lock.unlock()
            }
        }

        fun runStream(ch: SocketChannel) {
            attached.incrementAndGet()
            t.track(ch)
            try {
                receiveStream(ch)
            } catch (e: Throwable) {
                t.fail(if (t.cancelled) "Cancelado" else errorText(e), e is FatalTransferException)
            } finally {
                runCatching { ch.close() }
                finishedStreams.incrementAndGet()
                lock.lock()
                try { changed.signalAll() } finally { lock.unlock() }
            }
        }

        private fun receiveStream(ch: SocketChannel) {
            val header = ByteBuffer.allocate(Protocol.FRAME_HEADER)
            val buf = ByteBuffer.allocateDirect(Protocol.IO_BUFFER)
            val checkChunks = version >= Protocol.VERSION
            while (true) {
                header.clear()
                ch.readFully(header)
                header.flip()
                val index = header.int
                val offset = header.long
                val length = header.int
                if (index == Protocol.END_OF_STREAM) return
                if (index < 0 || index >= states.size) throw FatalTransferException("Arquivo inválido no fluxo")
                val st = states[index]
                if (length < 0 || offset < 0 || offset + length > files[index].size) throw FatalTransferException("Trecho inválido no fluxo")
                var g = -1
                if (checkChunks) {
                    if (offset % job.chunkSize != 0L || length.toLong() != job.chunkLength(index, offset / job.chunkSize)) {
                        throw FatalTransferException("Pedaço fora do padrão no fluxo")
                    }
                    g = job.globalIndex(index, offset)
                    if (job.isDone(g)) throw FatalTransferException("Pedaço repetido para ${files[index].path}")
                }
                val sink = st.open()
                var pos = offset
                var rem = length.toLong()
                while (rem > 0) {
                    buf.clear()
                    if (rem < buf.capacity()) buf.limit(rem.toInt())
                    while (buf.hasRemaining()) {
                        if (ch.read(buf) < 0) throw IOException("Conexão encerrada no meio do arquivo")
                    }
                    buf.flip()
                    val n = buf.remaining()
                    try {
                        while (buf.hasRemaining()) pos += sink.channel.write(buf, pos)
                    } catch (e: IOException) {
                        if (t.pauseRequested != null || t.cancelled) throw e
                        throw FatalTransferException("Erro ao gravar ${files[index].path}: ${e.message ?: "sem espaço?"}", e)
                    }
                    rem -= n
                    t.bytes.addAndGet(n.toLong())
                }
                if (g >= 0) job.markDone(g)
                st.received(length.toLong())
            }
        }

        fun incompleteReason(): String? {
            val missing = states.count { !it.committed }
            return if (missing == 0) null else Format.count(missing, "arquivo incompleto", "arquivos incompletos")
        }

        fun savedLocation(): String? {
            val paths = job.saved.filterNotNull()
            if (paths.isEmpty()) return null
            if (paths.size == 1) return paths[0]
            val first = paths[0].replace('\\', '/')
            return first.substringBeforeLast('/')
        }

        fun forceAll() {
            for (s in states) s.force()
        }

        /** Pausa: fecha os arquivos mantendo o que foi gravado. */
        fun suspendAll() {
            for (s in states) s.suspend()
        }

        fun abortIncomplete() {
            for (s in states) s.abortIfOpen()
        }

        private inner class FileState(val i: Int) {
            val file = files[i]
            private var sink: FileSink? = null
            private val remaining = AtomicLong(file.size - job.doneBytesOf(i))
            private var aborted = false
            @Volatile var committed = job.committed[i]

            @Synchronized
            fun open(): FileSink {
                if (committed) throw FatalTransferException("Dados repetidos para ${file.path}")
                if (aborted) throw IOException("Transferência encerrada")
                sink?.let { return it }
                val reopened = job.preopened[i]
                if (reopened != null) {
                    job.preopened[i] = null
                    sink = reopened
                    return reopened
                }
                val created = try {
                    sinks.create(file.path, file.size, job.senderId)
                } catch (e: IOException) {
                    throw FatalTransferException(e.message ?: "Não foi possível criar ${file.path}", e)
                }
                sink = created
                job.locators[i] = created.locator
                job.dirty = true
                return created
            }

            fun received(n: Long) {
                val left = remaining.addAndGet(-n)
                if (left < 0) throw FatalTransferException("Dados a mais para ${file.path}")
                if (left == 0L) commit()
            }

            @Synchronized
            private fun commit() {
                if (committed) return
                val s = sink ?: open()
                job.saved[i] = try {
                    s.commit()
                } catch (e: Exception) {
                    throw FatalTransferException("Não foi possível concluir ${file.path}: ${e.message}", e)
                }
                committed = true
                job.committed[i] = true
                job.locators[i] = null
                job.dirty = true
                sink = null
            }

            @Synchronized
            fun force() {
                sink?.let { s -> runCatching { if (s.channel.isOpen) s.channel.force(false) } }
            }

            @Synchronized
            fun suspend() {
                sink?.let { runCatching { it.suspend() } }
                sink = null
                aborted = true
            }

            @Synchronized
            fun abortIfOpen() {
                if (!committed) sink?.abort()
                sink = null
                aborted = true
            }
        }
    }

    // ------------------------------------------------------------------ estado salvo

    /** Recarrega as transferências interrompidas da execução anterior. */
    private fun loadPersisted() {
        val now = System.currentTimeMillis()
        for (rec in store.loadReceives()) {
            if (now - rec.createdAt > Protocol.RESUME_MAX_AGE_MS) {
                rec.locators.filterNotNull().forEach { runCatching { sinks.discard(it) } }
                store.deleteReceive(rec.senderId, rec.key)
                continue
            }
            val t = Transfer(newId(), Direction.RECEIVE, rec.senderName, rec.files)
            t.resumable = true
            val job = ReceiveJob(t, rec.key, rec.senderId, rec.senderName, rec.senderHost, rec.chunkSize, rec.files, rec.createdAt)
            job.restore(rec.done)
            rec.locators.copyInto(job.locators)
            rec.saved.copyInto(job.saved)
            rec.saved.forEachIndexed { i, s -> if (s != null) job.committed[i] = true }
            job.userPaused = rec.userPaused
            job.senderPort = rec.senderPort
            t.bytes.set(job.doneBytes())
            t.markPaused(if (rec.userPaused) "Pausado por você" else "Interrompido. Continua quando ${rec.senderName} reconectar.")
            incoming["${rec.senderId}/${rec.key}"] = job
            incomingById[t.id] = job
            register(t)
        }
        for (rec in store.loadSends()) {
            if (now - rec.createdAt > Protocol.RESUME_MAX_AGE_MS) { store.deleteSend(rec.key); continue }
            val sources = rec.files.mapIndexed { i, f -> runCatching { sourceResolver.resolve(rec.locators[i], f.path, f.size) }.getOrNull() }
            val t = Transfer(newId(), Direction.SEND, rec.peerName, rec.files)
            t.resumable = true
            if (sources.any { it == null }) {
                // Os arquivos de origem sumiram ou mudaram: não dá para continuar.
                store.deleteSend(rec.key)
                register(t)
                t.finish(TransferStatus.FAILED, "Os arquivos de origem mudaram ou não estão mais acessíveis. Envie de novo.")
                notifyCancel(rec.host, rec.port, rec.key)
                publishTransfers()
                continue
            }
            val peer = Peer(rec.peerId, rec.peerName, rec.peerPlatform, rec.host, rec.port)
            val job = OutgoingJob(t, peer, sources.map { it!! }, rec.key, true, null, rec.createdAt)
            job.userPaused = rec.userPaused
            job.autoRetry = !rec.userPaused
            job.nextTry = now + 1_000
            t.markPaused(if (rec.userPaused) "Pausado por você" else "Retomando…")
            outgoing[t.id] = job
            register(t)
        }
    }

    // ------------------------------------------------------------------ utilidades

    private fun newId(): Long {
        var id: Long
        do { id = random.nextLong() and Long.MAX_VALUE } while (id == 0L || active.containsKey(id))
        return id
    }

    private fun register(t: Transfer) {
        active[t.id] = t
        synchronized(order) { order.add(0, t.id) }
        publishTransfers()
    }

    private fun finishWithError(t: Transfer, e: Throwable) {
        when {
            t.cancelled -> t.finish(TransferStatus.CANCELLED)
            else -> t.finish(TransferStatus.FAILED, t.error ?: errorText(e))
        }
    }

    private fun onFinished(t: Transfer) {
        publishTransfers()
        _events.tryEmit(NodeEvent.TransferFinished(t.snapshot()))
    }

    private fun errorText(e: Throwable): String = when (e) {
        is java.net.ConnectException -> "Não foi possível conectar (o Zeus está aberto no outro aparelho?)"
        is java.net.SocketTimeoutException -> "Tempo esgotado ao conectar"
        is java.net.NoRouteToHostException -> "Aparelho inalcançável na rede"
        is ClosedChannelException -> "Conexão interrompida"
        is EOFException -> e.message ?: "Conexão interrompida"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    private val progressAt = ConcurrentHashMap<Long, Pair<Long, Long>>()

    private fun tick() {
        val now = System.currentTimeMillis()
        // Conexão parada (Wi-Fi caiu sem fechar o TCP): derruba para pausar e tentar de novo.
        for (t in active.values) {
            if (t.status != TransferStatus.RUNNING || t.dataStartedAt == 0L) { progressAt.remove(t.id); continue }
            val b = t.bytes.get()
            val last = progressAt[t.id]
            if (last == null || last.first != b) progressAt[t.id] = b to now
            else if (now - last.second > STALL_MS && b < t.totalBytes) { progressAt.remove(t.id); t.fail("Sem resposta do outro aparelho") }
        }
        publishTransfers()
        if (now - lastSave >= Protocol.RESUME_SAVE_INTERVAL_MS && saving.compareAndSet(false, true)) {
            lastSave = now
            ioPool.execute {
                try {
                    for (job in incoming.values) if (job.dirty && job.session != null) persistReceive(job)
                } finally {
                    saving.set(false)
                }
            }
        }
    }

    @Synchronized
    private fun publishTransfers() {
        val now = System.currentTimeMillis()
        val ids = synchronized(order) { order.toList() }
        _transfers.value = ids.mapNotNull { active[it]?.snapshot(now) }
    }

    private companion object {
        const val STALL_MS = 30_000L
        /** Acima dos 3 s em que o remetente ainda acha que falou com um Zeus sem retomada. */
        const val REMOTE_ONLY_OFFER_DELAY_MS = 4_000L
    }
}
