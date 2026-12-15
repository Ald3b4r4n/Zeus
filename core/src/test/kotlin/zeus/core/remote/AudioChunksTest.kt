package zeus.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioChunksTest {
    /** 20 ms com todas as amostras iguais a [v]. */
    private fun chunk(v: Int) = ByteArray(640) { if (it % 2 == 0) v.toByte() else (v shr 8).toByte() }
    private fun value(c: ByteArray?) = c?.let { (it[0].toInt() and 0xFF) or (it[1].toInt() shl 8) }

    @Test
    fun entregaNaOrdemSemPerderNada() {
        val q = AudioChunks()
        (1..10).forEach { q.offer(chunk(1000 + it)) }
        assertEquals((1001..1010).toList(), (1..10).map { value(q.take(50)) })
        assertNull(q.take(10))
    }

    @Test
    fun atrasadoPulaSoOSilencio() {
        val q = AudioChunks()
        repeat(30) { q.offer(chunk(0)) } // 600 ms de silêncio
        (1..30).forEach { q.offer(chunk(-2000 - it)) } // 600 ms de fala
        val heard = generateSequence { q.take(10) }.map { value(it)!! }.toList()
        assertEquals((1..30).map { -2000 - it }, heard.filter { it != 0 })
        assertTrue(heard.count { it == 0 } < 5, "silêncio demais: ${heard.count { it == 0 }}")
    }

    @Test
    fun restinhoDaFalaTambemToca() {
        val q = AudioChunks()
        q.offer(chunk(500))
        assertEquals(500, value(q.take(30)))
    }

    @Test
    fun filaTemLimite() {
        val q = AudioChunks()
        repeat(1000) { q.offer(chunk(3000)) }
        assertTrue(q.queuedMs <= AudioChunks.MAX_MS)
    }
}
