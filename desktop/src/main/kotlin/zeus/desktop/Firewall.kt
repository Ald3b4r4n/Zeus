package zeus.desktop

import zeus.core.Protocol
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Regras de entrada do Firewall do Windows. Sem elas o celular não consegue
 * conectar no PC. Criá-las exige elevação (UAC), pedida só quando o usuário clica.
 */
object Firewall {
    private const val RULE_TCP = "Zeus (TCP ${Protocol.TCP_PORT})"
    private const val RULE_UDP = "Zeus (UDP ${Protocol.UDP_PORT})"
    private const val RULE_APP = "Zeus"

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win")

    /** Caminho do Zeus.exe quando instalado (null rodando pelo Gradle). */
    private fun installedExe(): String? {
        val cmd = ProcessHandle.current().info().command().orElse(null) ?: return null
        return cmd.takeIf { File(it).name.equals("Zeus.exe", ignoreCase = true) }
    }

    fun rulesPresent(): Boolean {
        if (!isWindows) return true
        return ruleExists(RULE_TCP) && ruleExists(RULE_UDP)
    }

    private fun ruleExists(name: String): Boolean = runCatching {
        val p = ProcessBuilder("netsh", "advfirewall", "firewall", "show", "rule", "name=$name")
            .redirectErrorStream(true).start()
        p.inputStream.readAllBytes()
        p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    /** Cria as regras com elevação. Também remove bloqueios criados quando o aviso do Windows foi cancelado. */
    fun install(): Boolean {
        if (!isWindows) return true
        val exe = installedExe()
        val script = buildString {
            appendLine("@echo off")
            if (exe != null) {
                appendLine("netsh advfirewall firewall delete rule name=all program=\"$exe\" >nul 2>&1")
                appendLine("netsh advfirewall firewall add rule name=\"$RULE_APP\" dir=in action=allow program=\"$exe\" enable=yes profile=any >nul")
            }
            appendLine("netsh advfirewall firewall delete rule name=\"$RULE_TCP\" >nul 2>&1")
            appendLine("netsh advfirewall firewall delete rule name=\"$RULE_UDP\" >nul 2>&1")
            appendLine("netsh advfirewall firewall add rule name=\"$RULE_TCP\" dir=in action=allow protocol=TCP localport=${Protocol.TCP_PORT} enable=yes profile=any >nul")
            appendLine("netsh advfirewall firewall add rule name=\"$RULE_UDP\" dir=in action=allow protocol=UDP localport=${Protocol.UDP_PORT} enable=yes profile=any >nul")
        }
        val bat = Files.createTempFile("zeus-firewall", ".cmd").toFile()
        bat.writeText(script.replace("\n", "\r\n"))
        return try {
            val ps = "Start-Process -FilePath '${bat.absolutePath.replace("'", "''")}' -Verb RunAs -Wait -WindowStyle Hidden"
            val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", ps).redirectErrorStream(true).start()
            p.inputStream.readAllBytes()
            p.waitFor(120, TimeUnit.SECONDS)
            rulesPresent()
        } catch (_: Exception) {
            false
        } finally {
            bat.delete()
        }
    }
}
