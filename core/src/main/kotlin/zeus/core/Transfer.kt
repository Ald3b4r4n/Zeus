package zeus.core

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** Quem pediu a pausa. AUTO = o próprio Zeus (atualização, app fechando): continua sozinho depois. */
internal enum class PauseKind { USER, AUTO }

/** Estado mutável de uma transferência, compartilhado entre as threads de E/S. */
internal class Transfer(
    val id: Long,
    val direction: Direction,
    val peerName: String,
    val files: List<OfferFile>,
) {
    val totalBytes: Long = files.sumOf { it.size }
    val title: String = describeFiles(files.map { it.path })
    val bytes = AtomicLong()
    private val closeables = CopyOnWriteArrayList<Closeable>()
    /** Conexão de controle: só é fechada em cancelamento/fim, para ainda poder trocar o motivo da falha. */
    @Volatile var control: Closeable? = null

    @Volatile var status: TransferStatus = if (direction == Direction.SEND) TransferStatus.WAITING else TransferStatus.RUNNING
    @Volatile var error: String? = null
    /** Falha que não adianta repetir (arquivo de origem mudou, disco cheio...). */
    @Volatile var fatal = false
    @Volatile var cancelled = false
    @Volatile var pauseRequested: PauseKind? = null
    @Volatile var note: String? = null
    @Volatile var resumable = false
    @Volatile var streams = 0
    @Volatile var savedTo: String? = null
    val startedAt = System.currentTimeMillis()
    @Volatile var dataStartedAt = 0L
    @Volatile var finishedAt: Long? = null
    /** Bytes que já estavam prontos no início da tentativa atual (para a média de velocidade). */
    @Volatile private var baseBytes = 0L

    // Medição de velocidade (somente a thread do ticker mexe nestes campos).
    private var lastBytes = 0L
    private var lastTime = 0L
    private var ema = 0.0

    /** Prepara uma nova tentativa (retomada) do zero de conexões. */
    @Synchronized
    fun resetForAttempt(alreadyDone: Long) {
        closeables.clear()
        control = null
        error = null
        fatal = false
        pauseRequested = null
        note = null
        status = if (direction == Direction.SEND) TransferStatus.WAITING else TransferStatus.RUNNING
        bytes.set(alreadyDone)
        baseBytes = alreadyDone
        dataStartedAt = 0L
        lastTime = 0L
        ema = 0.0
    }

    fun startData(alreadyDone: Long) {
        bytes.set(alreadyDone)
        baseBytes = alreadyDone
        dataStartedAt = System.currentTimeMillis()
    }

    private fun stopping() = cancelled || error != null || pauseRequested != null || status.finished || status == TransferStatus.PAUSED

    fun track(c: Closeable) {
        closeables += c
        if (stopping()) runCatching { c.close() }
    }

    private fun closeData() {
        for (c in closeables) runCatching { c.close() }
    }

    fun closeAll() {
        closeData()
        control?.let { runCatching { it.close() } }
    }

    /** Marca a primeira falha e derruba as conexões de dados para destravar as outras threads. */
    fun fail(message: String, isFatal: Boolean = false) {
        synchronized(this) {
            if (status.finished) return
            if (error == null) { error = message; fatal = isFatal }
        }
        closeData()
    }

    fun cancel() {
        cancelled = true
        // O destinatário ainda usa o controle para avisar o remetente do cancelamento.
        if (direction == Direction.SEND) closeAll() else closeData()
    }

    /** Pede a pausa: derruba os dados; quem conduz a tentativa decide o estado final. */
    fun pause(kind: PauseKind) {
        if (!status.active) return
        pauseRequested = kind
        if (direction == Direction.SEND) closeAll() else closeData()
    }

    @Synchronized
    fun markPaused(message: String) {
        if (status.finished) return
        status = TransferStatus.PAUSED
        note = message
        closeAll()
    }

    fun finish(newStatus: TransferStatus, message: String? = null) {
        synchronized(this) {
            if (status.finished) return
            status = newStatus
            if (message != null && (error == null || newStatus == TransferStatus.FAILED)) error = message
            note = null
            finishedAt = System.currentTimeMillis()
        }
        closeAll()
    }

    fun snapshot(now: Long = System.currentTimeMillis()): TransferSnapshot {
        val done = bytes.get()
        val running = status == TransferStatus.RUNNING
        if (running) {
            if (lastTime == 0L) {
                lastTime = now; lastBytes = done
            } else if (now - lastTime >= 200) {
                val inst = (done - lastBytes) * 1000.0 / (now - lastTime)
                ema = if (ema == 0.0) inst else ema * 0.6 + inst * 0.4
                lastTime = now; lastBytes = done
            }
        }
        val start = if (dataStartedAt > 0) dataStartedAt else startedAt
        val end = finishedAt ?: now
        val avg = if (end > start) (done - baseBytes).coerceAtLeast(0) * 1000.0 / (end - start) else 0.0
        return TransferSnapshot(
            id = id,
            direction = direction,
            peerName = peerName,
            title = title,
            fileCount = files.size,
            totalBytes = totalBytes,
            bytesDone = done,
            status = status,
            speed = if (running) ema else 0.0,
            averageSpeed = avg,
            streams = streams,
            startedAt = startedAt,
            finishedAt = finishedAt,
            error = error,
            savedTo = savedTo,
            note = note,
            resumable = resumable,
        )
    }
}

internal data class Chunk(val file: Int, val offset: Long, val length: Int)

internal fun planChunks(sizes: List<Long>, chunkSize: Long = Protocol.CHUNK_SIZE): List<Chunk> {
    val out = ArrayList<Chunk>()
    sizes.forEachIndexed { i, size ->
        if (size == 0L) {
            out += Chunk(i, 0, 0)
        } else {
            var off = 0L
            while (off < size) {
                val len = minOf(chunkSize, size - off)
                out += Chunk(i, off, len.toInt())
                off += len
            }
        }
    }
    return out
}

/** Índice global do primeiro pedaço de cada arquivo (mesma ordem de [planChunks]). */
internal fun chunkBases(sizes: List<Long>, chunkSize: Long): LongArray {
    val bases = LongArray(sizes.size)
    var acc = 0L
    sizes.forEachIndexed { i, size ->
        bases[i] = acc
        acc += if (size == 0L) 1 else (size + chunkSize - 1) / chunkSize
    }
    return bases
}
