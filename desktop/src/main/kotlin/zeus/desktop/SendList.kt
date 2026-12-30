package zeus.desktop

import java.io.File

/** A seleção que chega do menu do Explorador: `Zeus.exe --send-list <arquivo>`, gravado pela ZeusShell.dll. */
object SendList {
    private const val ARGUMENT = "--send-list"
    private val NAME = Regex("zeu[0-9A-Fa-f]+\\.tmp")

    /** Lê a lista, um caminho por linha, e a apaga. Vazia = o Zeus foi aberto normalmente. */
    fun take(args: Array<String>, temp: File = File(System.getProperty("java.io.tmpdir"))): List<File> {
        val name = args.getOrNull(args.indexOf(ARGUMENT).takeIf { it >= 0 }?.plus(1) ?: return emptyList()) ?: return emptyList()
        if (!NAME.matches(name)) return emptyList()
        val list = File(temp, name)
        return runCatching { list.readText(Charsets.UTF_16LE) }.getOrDefault("").also { list.delete() }
            .lines().filter { it.isNotEmpty() }.map(::File)
    }
}
