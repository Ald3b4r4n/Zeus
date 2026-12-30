package zeus.desktop

import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.assertEquals

class PowerShellTest {
    /** Sem as aspas, o caminho de quem tem espaço no nome da conta chegava cortado ao programa aberto. */
    @Test
    fun `caminho com espaco, apostrofo e acento chega inteiro ao programa aberto`() {
        val dir = Files.createTempDirectory("Zeus D'Ávila teste")
        val out = dir.resolve("recebido.txt")
        val program = dir.resolve("Recebe.java")
        Files.writeString(
            program,
            """public class Recebe { public static void main(String[] a) throws Exception {
                java.nio.file.Files.writeString(java.nio.file.Path.of(a[1]), a.length + " " + a[0]); System.exit(7); } }""",
        )
        try {
            val java = Paths.get(System.getProperty("java.home"), "bin", "java.exe").toString()
            val code = PowerShell.open(java, "\"$program\" --service-install \"$out\"", admin = false)
            assertEquals("2 --service-install", Files.readString(out))
            assertEquals(7, code)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `saida em portugues chega legivel`() {
        val result = PowerShell.run("Write-Output ${PowerShell.quote("não é \"possível\" d'água 日本")}; exit 3")
        assertEquals("não é \"possível\" d'água 日本", result.output)
        assertEquals(3, result.code)
    }
}
