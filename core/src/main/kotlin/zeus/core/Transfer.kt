package zeus.core

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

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
    @Volatile var cancelled = false
    @Volatile var streams = 0
    @Volatile var savedTo: String? = null
    val startedAt = System.currentTimeMillis()
    @Volatile var dataStartedAt = 0L
    @Volatile var finishedAt: Long? = null

    // Medição de velocidade (somente a thread do ticker mexe nestes campos).
    private var lastBytes = 0L
    private var lastTime = 0L
    private var ema = 0.0

    fun track(c: Closeable) {
        closeables += c
        if (cancelled || error != null || status.finished) runCatching { c.close() }
    }

    private fun closeData() {
        for (c in closeables) runCatching { c.close() }
    }

    fun closeAll() {
        closeData()
        control?.let { runCatching { it.close() } }
    }

    /** Marca a primeira falha e derruba todas as conexões para destravar as outras threads. */
    fun fail(message: String) {
        synchronized(this) {
            if (status.finished) return
            if (error == null) error = message
        }
        closeData()
    }

    fun cancel() {
        cancelled = true
        // O destinatário ainda usa o controle para avisar o remetente do cancelamento.
        if (direction == Direction.SEND) closeAll() else closeData()
    }

    fun finish(newStatus: TransferStatus, message: String? = null) {
        synchronized(this) {
            if (status.finished) return
            status = newStatus
            if (message != null && error == null) error = message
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
        val avg = if (end > start) done * 1000.0 / (end - start) else 0.0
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
