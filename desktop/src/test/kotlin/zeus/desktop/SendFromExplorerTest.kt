package zeus.desktop

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Do "Enviar com Zeus" do Explorador até a janela do Zeus. */
class SendFromExplorerTest {
    private val temp: File = Files.createTempDirectory("zeus-lista").toFile().apply { deleteOnExit() }

    private fun list(name: String, text: String) = File(temp, name).apply { writeText(text, Charsets.UTF_16LE) }

    @Test
    fun `le a selecao e apaga a lista`() {
        val file = list("zeu1A2B.tmp", "C:\\Fotos\\praia é aqui.jpg\nD:\\Jogos\\日本 🎮\n")
        assertEquals(listOf(File("C:\\Fotos\\praia é aqui.jpg"), File("D:\\Jogos\\日本 🎮")), SendList.take(arrayOf("--send-list", file.name), temp))
        assertFalse(file.exists())
    }

    @Test
    fun `ignora o que nao e uma lista do menu`() {
        val other = list("documento.txt", "C:\\x\n")
        for (args in listOf(emptyArray(), arrayOf("--tray"), arrayOf("--send-list"), arrayOf("--send-list", other.name), arrayOf("--send-list", "..\\zeu1.tmp"), arrayOf("--send-list", "zeu9.tmp"))) {
            assertEquals(emptyList(), SendList.take(args, temp), args.joinToString(" "))
        }
        assertTrue(other.exists())
    }

    @Test
    fun `entrega a selecao ao Zeus ja aberto`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val selection = List(3_000) { File("C:\\Pasta com espaço\\ação 日本 $it.jpg") }
        assertFalse(SingleInstance(port).notifyRunningInstance(selection), "ninguém aberto ainda")

        val open = SingleInstance(port).apply { listen() }
        // A janela ainda não existe quando os pedidos chegam: nenhum pode se perder.
        assertTrue(SingleInstance(port).notifyRunningInstance(selection))
        assertTrue(SingleInstance(port).notifyRunningInstance(emptyList()))
        withTimeout(5_000) {
            assertEquals(selection, open.requests.first())
            assertEquals(emptyList(), open.requests.first())
        }
    }
}
