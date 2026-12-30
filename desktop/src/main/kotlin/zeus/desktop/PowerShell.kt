package zeus.desktop

import java.util.Base64

/** O PowerShell que vem com o Windows, sem janela. */
object PowerShell {
    /** Código de [elevate] quando ninguém dá a permissão (ERROR_CANCELLED do Windows). */
    const val DENIED = 1223

    class Result(val code: Int, val output: String)

    /** O script vai codificado: como argumento comum, o Java perderia as aspas duplas de dentro dele. */
    fun run(script: String): Result {
        val setup = "\$ProgressPreference = 'SilentlyContinue'; [Console]::OutputEncoding = [Text.Encoding]::UTF8; "
        val encoded = Base64.getEncoder().encodeToString((setup + script).toByteArray(Charsets.UTF_16LE))
        val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-OutputFormat", "Text", "-EncodedCommand", encoded)
            .redirectErrorStream(true)
            // Herdada de um PowerShell 7, impediria este de achar os próprios módulos.
            .apply { environment().remove("PSModulePath") }
            .start()
        p.outputStream.close()
        val output = p.inputStream.bufferedReader().readText().trim()
        return Result(p.waitFor(), output)
    }

    /** Abre [exe] pedindo administrador e espera terminar. Devolve o código de saída dele, ou [DENIED]. */
    fun elevate(exe: String, arguments: String): Int = open(exe, arguments, admin = true)

    internal fun open(exe: String, arguments: String, admin: Boolean): Int {
        val verb = if (admin) "-Verb RunAs" else ""
        return run("try { \$p = Start-Process -FilePath ${quote(exe)} -ArgumentList ${quote(arguments)} $verb -Wait -PassThru -WindowStyle Hidden; exit \$p.ExitCode } catch { exit $DENIED }").code
    }

    fun quote(value: Any) = "'${value.toString().replace("'", "''")}'"
}
