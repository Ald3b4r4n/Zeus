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
import java.io.IOException
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.ClosedChannelException
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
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

/**
 * Um nó Zeus: escuta na porta TCP, anuncia-se na rede e envia/recebe arquivos.
 * O mesmo código roda no PC e no Android.
 */
class ZeusNode(
    identity: DeviceIdentity,
    private val sinks: SinkProvider,
    private val settings: NodeSettings,
    private val tcpPort: Int = Protocol.TCP_PORT,
    udpPort: Int = Protocol.UDP_PORT,
    enableDiscovery: Boolean = true,
) {
    @Volatile var identity: DeviceIdentity = identity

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

    private val active = ConcurrentHashMap<Long, Transfer>()
    private val order = ArrayList<Long>() // mais recente primeiro
    private val pendingOffers = ConcurrentHashMap<Long, CompletableFuture<Boolean>>()
    private val sessions = ConcurrentHashMap<Long, IncomingSession>()
    private val random = SecureRandom()
    private val ioPool = Executors.newCachedThreadPool { r -> Thread(r, "zeus-io").apply { isDaemon = true } }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "zeus-timer").apply { isDaemon = true } }

    @Volatile private var server: ServerSocketChannel? = null
    @Volatile private var ticker: java.util.concurrent.ScheduledFuture<*>? = null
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
        thread(name = "zeus-accept", isDaemon = true) { acceptLoop(ssc) }
        ticker = scheduler.scheduleAtFixedRate({ runCatching { publishTransfers() } }, 250, 250, TimeUnit.MILLISECONDS)
        runCatching { discovery?.start() }
    }

    val isRunning: Boolean get() = server != null

    /** Há transferência ou pedido em andamento? */
    val busy: Boolean get() = pendingOffers.isNotEmpty() || active.values.any { !it.status.finished }

    fun stop() {
        discovery?.stop()
        runCatching { server?.close() }
        server = null
        _listening.value = false
        ticker?.cancel(false)
        ticker = null
        active.values.forEach { it.cancel() }
        pendingOffers.values.forEach { it.complete(false) }
    }

    fun refreshDiscovery() = discovery?.refresh()
    fun addManualPeer(host: String) = discovery?.addManual(host)
    fun removeManualPeer(host: String) = discovery?.removeManual(host)

    // ------------------------------------------------------------------ API para a interface

    fun respond(offerId: Long, accept: Boolean) {
        pendingOffers[offerId]?.complete(accept)
    }

    fun cancel(transferId: Long) {
        active[transferId]?.cancel()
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
        register(t)
        ioPool.execute {
            try {
                runSender(t, peer, sources)
            } catch (e: Throwable) {
                finishWithError(t, e)
            } finally {
                if (!t.status.finished) finishWithError(t, IOException("Transferência interrompida"))
                onFinished(t)
                onDone?.invoke(t.snapshot())
            }
        }
        return id
    }

    // ------------------------------------------------------------------ remetente

    private fun runSender(t: Transfer, peer: Peer, sources: List<FileSource>) {
        val control = Protocol.connect(peer.host, peer.port)
        t.control = control
        if (t.cancelled) throw ClosedChannelException()
        val out = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(control), 64 * 1024))
        val inp = DataInputStream(BufferedInputStream(Channels.newInputStream(control), 64 * 1024))
        val me = identity
        val wanted = settings.streams.coerceIn(1, Protocol.MAX_STREAMS)

        out.writeInt(Protocol.MAGIC)
        out.writeByte(Protocol.VERSION.toInt())
        out.writeByte(Protocol.TYPE_OFFER.toInt())
        out.writeLong(t.id)
        out.writeStr(me.id)
        out.writeStr(me.name)
        out.writeStr(me.platform)
        out.writeInt(wanted)
        out.writeInt(t.files.size)
        for (f in t.files) {
            out.writeStr(f.path)
            out.writeLong(f.size)
        }
        out.flush()

        val decision = inp.readByte()
        val accepted = inp.readInt()
        if (decision != Protocol.DECISION_ACCEPT) {
            t.finish(TransferStatus.REJECTED, "Recusado por ${peer.name}")
            return
        }
        if (t.cancelled) throw ClosedChannelException()

        val chunks = planChunks(sources.map { it.size })
        val streams = accepted.coerceIn(1, Protocol.MAX_STREAMS).coerceAtMost(chunks.size)
        out.writeInt(streams)
        out.flush()
        t.streams = streams
        t.status = TransferStatus.RUNNING
        t.dataStartedAt = System.currentTimeMillis()

        val next = AtomicInteger(0)
        val done = CountDownLatch(streams)
        repeat(streams) {
            ioPool.execute {
                try {
                    sendStream(t, peer, sources, chunks, next)
                } catch (e: Throwable) {
                    t.fail(if (t.cancelled) "Cancelado" else errorText(e))
                } finally {
                    done.countDown()
                }
            }
        }
        done.await()
        if (t.cancelled) { t.finish(TransferStatus.CANCELLED); return }
        t.error?.let { local ->
            // Tenta descobrir o motivo real do outro lado (ex.: disco cheio).
            val remote = runCatching {
                val w = scheduler.schedule({ runCatching { control.close() } }, 3, TimeUnit.SECONDS)
                try {
                    inp.readByte()
                    inp.readStr()
                } finally {
                    w.cancel(false)
                }
            }.getOrNull()
            throw IOException(remote?.takeIf { it != "ok" && it.isNotBlank() } ?: local)
        }

        // Espera a confirmação de que tudo foi gravado do outro lado.
        val result = inp.readByte()
        val message = inp.readStr()
        if (result == Protocol.RESULT_OK) t.finish(TransferStatus.DONE) else t.finish(TransferStatus.FAILED, message)
    }

    private fun sendStream(t: Transfer, peer: Peer, sources: List<FileSource>, chunks: List<Chunk>, next: AtomicInteger) {
        val ch = Protocol.connect(peer.host, peer.port)
        t.track(ch)
        ch.use {
            val header = ByteBuffer.allocate(14 + Protocol.FRAME_HEADER)
            header.putInt(Protocol.MAGIC).put(Protocol.VERSION).put(Protocol.TYPE_DATA).putLong(t.id).flip()
            ch.writeFully(header)

            var fallback: ByteBuffer? = null
            var openIndex = -1
            var open: FileChannel? = null
            try {
                while (true) {
                    if (t.cancelled || t.error != null) throw ClosedChannelException()
                    val i = next.getAndIncrement()
                    if (i >= chunks.size) break
                    val c = chunks[i]
                    header.clear()
                    header.putInt(c.file).putLong(c.offset).putInt(c.length).flip()
                    ch.writeFully(header)
                    if (c.length == 0) continue
                    if (openIndex != c.file) {
                        open?.close()
                        open = sources[c.file].open()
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
                            if (r < 0) throw IOException("O arquivo ${sources[c.file].relativePath} mudou durante o envio")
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
            ioPool.execute { handleConnection(ch) }
        }
    }

    private fun handleConnection(ch: SocketChannel) {
        val host = (ch.remoteAddress as? InetSocketAddress)?.address?.hostAddress ?: "?"
        // Fecha conexões que não se identificam a tempo.
        val identified = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = scheduler.schedule({ if (!identified.get()) runCatching { ch.close() } }, Protocol.HANDSHAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        try {
            val head = ByteBuffer.allocate(6)
            ch.readFully(head)
            head.flip()
            if (head.int != Protocol.MAGIC) throw IOException("Conexão desconhecida")
            val version = head.get()
            if (version != Protocol.VERSION) throw IOException("Versão de protocolo incompatível ($version)")
            when (head.get()) {
                Protocol.TYPE_OFFER -> handleOffer(ch, host, identified)
                Protocol.TYPE_DATA -> {
                    val sid = ByteBuffer.allocate(8)
                    ch.readFully(sid)
                    sid.flip()
                    val session = sessions[sid.long] ?: throw IOException("Sessão desconhecida")
                    identified.set(true)
                    session.runStream(ch)
                }
                else -> throw IOException("Tipo de conexão desconhecido")
            }
        } catch (_: Throwable) {
            runCatching { ch.close() }
        } finally {
            watchdog.cancel(false)
        }
    }

    private fun handleOffer(ch: SocketChannel, host: String, identified: java.util.concurrent.atomic.AtomicBoolean) {
        val inp = DataInputStream(BufferedInputStream(Channels.newInputStream(ch), 64 * 1024))
        val out = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(ch), 4096))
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
        identified.set(true)

        val offer = IncomingOffer(sessionId, senderId, senderName, platform, host, files)
        val accept = if (settings.isTrusted(senderId)) true else askUser(offer)
        val streams = wanted.coerceIn(1, Protocol.MAX_STREAMS)
        if (!accept) {
            out.writeByte(Protocol.DECISION_REJECT.toInt())
            out.writeInt(0)
            out.flush()
            ch.close()
            return
        }

        val t = Transfer(newId(), Direction.RECEIVE, senderName, files)
        val session = IncomingSession(t, files)
        sessions[sessionId] = session
        register(t)
        t.control = ch
        try {
            out.writeByte(Protocol.DECISION_ACCEPT.toInt())
            out.writeInt(streams)
            out.flush()
            val actual = inp.readInt()
            if (actual < 1 || actual > Protocol.MAX_STREAMS) throw IOException("Quantidade de conexões inválida")
            t.streams = actual
            t.dataStartedAt = System.currentTimeMillis()
            session.awaitStreams(actual)

            if (t.cancelled) {
                runCatching {
                    out.writeByte(Protocol.RESULT_FAIL.toInt())
                    out.writeStr("Cancelado pelo destinatário")
                    out.flush()
                }
                t.finish(TransferStatus.CANCELLED)
            } else {
                val failure = t.error ?: session.incompleteReason()
                if (failure == null) {
                    t.savedTo = session.savedLocation()
                    out.writeByte(Protocol.RESULT_OK.toInt())
                    out.writeStr("ok")
                    out.flush()
                    t.finish(TransferStatus.DONE)
                } else {
                    runCatching {
                        out.writeByte(Protocol.RESULT_FAIL.toInt())
                        out.writeStr(failure)
                        out.flush()
                    }
                    t.finish(TransferStatus.FAILED, failure)
                }
            }
        } catch (e: Throwable) {
            finishWithError(t, e)
        } finally {
            if (!t.status.finished) finishWithError(t, IOException("Transferência interrompida"))
            session.abortIncomplete()
            sessions.remove(sessionId)
            onFinished(t)
        }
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

    /** Lado destinatário de uma transferência aceita. */
    private inner class IncomingSession(val t: Transfer, val files: List<OfferFile>) {
        private val states = Array(files.size) { FileState(files[it]) }
        private val attached = AtomicInteger(0)
        private val finishedStreams = AtomicInteger(0)
        private val lock = java.util.concurrent.locks.ReentrantLock()
        private val changed = lock.newCondition()

        fun awaitStreams(expected: Int) {
            val deadline = System.currentTimeMillis() + Protocol.HANDSHAKE_TIMEOUT_MS
            lock.lock()
            try {
                while (finishedStreams.get() < expected) {
                    if (t.cancelled || t.error != null) {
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
                t.fail(if (t.cancelled) "Cancelado" else errorText(e))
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
            while (true) {
                header.clear()
                ch.readFully(header)
                header.flip()
                val index = header.int
                val offset = header.long
                val length = header.int
                if (index == Protocol.END_OF_STREAM) return
                if (index < 0 || index >= states.size) throw IOException("Arquivo inválido no fluxo")
                val st = states[index]
                if (length < 0 || offset < 0 || offset + length > st.file.size) throw IOException("Trecho inválido no fluxo")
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
                    while (buf.hasRemaining()) pos += sink.channel.write(buf, pos)
                    rem -= n
                    t.bytes.addAndGet(n.toLong())
                }
                st.received(length.toLong())
            }
        }

        fun incompleteReason(): String? {
            val missing = states.count { !it.committed }
            return if (missing == 0) null else Format.count(missing, "arquivo incompleto", "arquivos incompletos")
        }

        fun savedLocation(): String? {
            val paths = states.mapNotNull { it.savedPath }
            if (paths.isEmpty()) return null
            if (paths.size == 1) return paths[0]
            val first = paths[0].replace('\\', '/')
            return first.substringBeforeLast('/')
        }

        fun abortIncomplete() {
            for (s in states) s.abortIfOpen()
        }

        private inner class FileState(val file: OfferFile) {
            private var sink: FileSink? = null
            private val remaining = AtomicLong(file.size)
            private var aborted = false
            @Volatile var committed = false
            @Volatile var savedPath: String? = null

            @Synchronized
            fun open(): FileSink {
                if (committed) throw IOException("Dados repetidos para ${file.path}")
                if (aborted) throw IOException("Transferência encerrada")
                return sink ?: sinks.create(file.path, file.size).also { sink = it }
            }

            fun received(n: Long) {
                val left = remaining.addAndGet(-n)
                if (left < 0) throw IOException("Dados a mais para ${file.path}")
                if (left == 0L) commit()
            }

            @Synchronized
            private fun commit() {
                if (committed) return
                savedPath = sink?.commit()
                committed = true
                sink = null
            }

            @Synchronized
            fun abortIfOpen() {
                if (!committed) sink?.abort()
                sink = null
                aborted = true
            }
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
        is java.io.EOFException -> e.message ?: "Conexão interrompida"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    @Synchronized
    private fun publishTransfers() {
        val now = System.currentTimeMillis()
        val ids = synchronized(order) { order.toList() }
        _transfers.value = ids.mapNotNull { active[it]?.snapshot(now) }
    }
}
