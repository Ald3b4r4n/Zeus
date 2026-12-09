package zeus.core.remote

/**
 * Controle de fluxo dos quadros de tela (inspirado no BBR).
 *
 * Mede o tempo de ida e volta mínimo (a latência da rede sem fila) e a taxa com que o visualizador
 * confirma os bytes. Sempre deixa [MIN_IN_FLIGHT] quadros a caminho; acima disso, só manda mais
 * enquanto o que está em trânsito cabe no que a rede escoa num RTT. Assim, em redes com latência alta
 * (Tailscale pelo relay, 4G) a imagem continua fluida, e em redes lentas não se acumula atraso.
 *
 * [congested] avisa quando o RTT sobe muito acima do mínimo (fila crescendo): hora de baixar a
 * qualidade do JPEG. [relaxed]: a fila esvaziou, dá para subir de novo.
 */
class FrameFlow(private val clock: () -> Long = { System.nanoTime() }) {
    companion object {
        const val MIN_IN_FLIGHT = 2
        const val MAX_IN_FLIGHT = 6
        /** Mesmo sem medição de banda, deixa este tanto em trânsito (quadros pequenos: digitação, mouse). */
        const val FLOOR_BYTES = 64 * 1024L
        private const val MIN_RTT_WINDOW_MS = 10_000.0
        private const val RATE_WINDOW_MS = 5_000.0
    }

    private class Sent(val seq: Int, val atMs: Double, val bytes: Int, val delivered: Long, val deliveredAtMs: Double)

    private val pending = ArrayDeque<Sent>()
    private var delivered = 0L
    private var deliveredAtMs = now()
    private var minRttMs = Double.MAX_VALUE
    private var minRttAtMs = 0.0
    private var maxRate = 0.0 // bytes por ms
    private var maxRateAtMs = 0.0
    private var srttMs = -1.0

    private fun now(): Double = clock() / 1_000_000.0

    @Synchronized fun reset() {
        pending.clear()
    }

    @Synchronized fun onSent(seq: Int, bytes: Int) {
        pending.addLast(Sent(seq, now(), bytes, delivered, deliveredAtMs))
    }

    /** Confirmação cumulativa: o visualizador desenhou até [seq]. */
    @Synchronized fun onAck(seq: Int) {
        val t = now()
        while (pending.isNotEmpty() && pending.first().seq <= seq) {
            val f = pending.removeFirst()
            delivered += f.bytes
            deliveredAtMs = t
            val rtt = t - f.atMs
            if (rtt <= minRttMs || t - minRttAtMs > MIN_RTT_WINDOW_MS) { minRttMs = rtt; minRttAtMs = t }
            srttMs = if (srttMs < 0) rtt else srttMs * 0.8 + rtt * 0.2
            val interval = t - f.deliveredAtMs
            if (interval > 1.0) {
                val rate = (delivered - f.delivered) / interval
                if (rate >= maxRate || t - maxRateAtMs > RATE_WINDOW_MS) { maxRate = rate; maxRateAtMs = t }
            }
        }
    }

    @Synchronized fun inFlight(): Int = pending.size

    /** Pode mandar mais um quadro agora? */
    @Synchronized fun canSend(): Boolean {
        val n = pending.size
        if (n < MIN_IN_FLIGHT) return true
        if (n >= MAX_IN_FLIGHT || minRttMs == Double.MAX_VALUE || congestedLocked()) return false
        val inFlightBytes = pending.sumOf { it.bytes.toLong() }
        val avg = inFlightBytes / n
        val budget = maxOf(FLOOR_BYTES.toDouble(), maxRate * minRttMs * 1.25)
        return inFlightBytes + avg <= budget
    }

    @Synchronized fun congested(): Boolean = congestedLocked()

    private fun congestedLocked() = srttMs > 0 && minRttMs != Double.MAX_VALUE && srttMs > minRttMs * 1.8 + 60

    @Synchronized fun relaxed(): Boolean = srttMs < 0 || srttMs < minRttMs * 1.3 + 25

    /** Para diagnóstico: RTT mínimo, RTT suavizado (ms) e taxa (KB/s). */
    @Synchronized fun stats(): Triple<Double, Double, Double> =
        Triple(if (minRttMs == Double.MAX_VALUE) -1.0 else minRttMs, srttMs, maxRate * 1000 / 1024)
}
