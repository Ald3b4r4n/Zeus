package zeus.core.remote

import java.util.ArrayDeque
import kotlin.math.sqrt

/**
 * Fila da voz que chega do celular (PCM 16 bits, mono, little-endian, [RemoteProtocol.MIC_RATE] Hz).
 * A rede entrega em rajadas. Junta um pouco antes de começar a tocar, para a voz não picotar, e, quando
 * atrasa, recupera o tempo pulando só os silêncios: nenhuma palavra se perde até [MAX_MS] de fila.
 */
class AudioChunks {
    companion object {
        const val START_MS = 100
        const val LATE_MS = 300
        const val MAX_MS = 10_000
        /** Volume médio abaixo disto conta como silêncio (a escala vai até 32767). */
        const val SILENCE_RMS = 120.0
        private const val BYTES_PER_MS = RemoteProtocol.MIC_RATE * 2 / 1000

        fun rms(pcm: ByteArray): Double {
            val n = pcm.size / 2
            if (n == 0) return 0.0
            var sum = 0.0
            for (i in 0 until n) {
                val v = (pcm[i * 2].toInt() and 0xFF) or (pcm[i * 2 + 1].toInt() shl 8)
                sum += v.toDouble() * v
            }
            return sqrt(sum / n)
        }
    }

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()
    private val queue = ArrayDeque<ByteArray>()
    private var bytes = 0
    private var playing = false

    val queuedMs: Int get() = synchronized(lock) { bytes / BYTES_PER_MS }

    fun offer(pcm: ByteArray) = synchronized(lock) {
        if (pcm.isEmpty()) return@synchronized
        queue.add(pcm)
        bytes += pcm.size
        while (bytes > MAX_MS * BYTES_PER_MS) bytes -= queue.poll().size
        lock.notifyAll()
    }

    /** Próximo pedaço para tocar, ou null se nada chegou em [timeoutMs]. */
    fun take(timeoutMs: Long): ByteArray? = synchronized(lock) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (queue.isEmpty() || (!playing && bytes < START_MS * BYTES_PER_MS)) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) {
                // Sobrou um restinho menor que o mínimo (fim da fala): toca mesmo assim.
                if (queue.isNotEmpty()) break
                playing = false
                return null
            }
            lock.wait(left)
        }
        playing = true
        while (queue.size > 1 && bytes > LATE_MS * BYTES_PER_MS && rms(queue.peek()) < SILENCE_RMS) bytes -= queue.poll().size
        queue.poll().also { bytes -= it.size }
    }
}
