package zeus.core

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Arquivo a ser enviado. [open] deve devolver um canal que aceite leitura posicional. */
interface FileSource {
    /** Caminho relativo com "/" (ex.: "Fotos/2026/img.jpg"). */
    val relativePath: String
    val size: Long
    fun open(): FileChannel
}

/** Destino de um arquivo recebido. Escritas posicionais concorrentes são permitidas. */
interface FileSink {
    val channel: FileChannel
    /** Chamado quando todos os bytes chegaram. Devolve onde o arquivo ficou. */
    fun commit(): String
    /** Chamado em falha ou cancelamento: apaga o arquivo parcial. */
    fun abort()
}

fun interface SinkProvider {
    fun create(relativePath: String, size: Long): FileSink
}

object PathSanitizer {
    private val reserved = Regex("^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$", RegexOption.IGNORE_CASE)
    private val invalid = Regex("[<>:\"|?*\\u0000-\\u001F]")

    /** Converte um caminho vindo da rede em segmentos seguros (sem "..", sem raiz, sem nomes reservados). */
    fun segments(path: String): List<String> {
        val parts = path.replace('\\', '/').split('/')
            .map { it.replace(invalid, "_").trim().trimEnd('.', ' ') }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { if (reserved.matches(it)) "_$it" else it }
            .map { if (it.length > 200) it.take(200) else it }
        return parts.ifEmpty { listOf("arquivo") }
    }

    fun clean(path: String): String = segments(path).joinToString("/")
}

class LocalFileSource(private val file: Path, override val relativePath: String) : FileSource {
    override val size: Long = Files.size(file)
    override fun open(): FileChannel = FileChannel.open(file, StandardOpenOption.READ)
}

/** Monta a lista de envio a partir de arquivos e pastas locais, preservando a estrutura das pastas. */
fun collectLocalSources(items: List<File>): List<FileSource> {
    val out = ArrayList<FileSource>()
    for (item in items) {
        val root = item.toPath().toAbsolutePath().normalize()
        if (Files.isDirectory(root)) {
            val base = root.parent ?: root
            Files.walk(root).use { stream ->
                stream.filter { Files.isRegularFile(it) && Files.isReadable(it) }
                    .sorted()
                    .forEach { p ->
                        val rel = base.relativize(p).joinToString("/") { it.toString() }
                        out += LocalFileSource(p, rel)
                    }
            }
        } else if (Files.isRegularFile(root)) {
            out += LocalFileSource(root, root.fileName.toString())
        }
    }
    return out
}

/** Grava os arquivos recebidos dentro de [baseDir], usando ".zeuspart" até concluir. */
class LocalDirSinkProvider(private val baseDir: () -> Path) : SinkProvider {
    override fun create(relativePath: String, size: Long): FileSink {
        val base = baseDir().toAbsolutePath().normalize()
        val segments = PathSanitizer.segments(relativePath)
        var target = base
        for (s in segments) target = target.resolve(s)
        target = target.normalize()
        if (!target.startsWith(base)) throw IOException("Caminho inválido: $relativePath")
        Files.createDirectories(target.parent)
        val final = uniquePath(target)
        val partial = openPartial(final)
        return LocalSink(partial.first, final, partial.second)
    }

    private fun openPartial(final: Path): Pair<Path, FileChannel> {
        var n = 0
        while (true) {
            val name = final.fileName.toString() + (if (n == 0) "" else ".$n") + ".zeuspart"
            val partial = final.resolveSibling(name)
            try {
                val ch = FileChannel.open(partial, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                return partial to ch
            } catch (e: FileAlreadyExistsException) {
                n++
            }
        }
    }

    private class LocalSink(val partial: Path, var final: Path, override val channel: FileChannel) : FileSink {
        override fun commit(): String {
            channel.close()
            val dest = uniquePath(final)
            Files.move(partial, dest, StandardCopyOption.ATOMIC_MOVE)
            return dest.toString()
        }

        override fun abort() {
            runCatching { channel.close() }
            runCatching { Files.deleteIfExists(partial) }
        }
    }

    companion object {
        fun uniquePath(target: Path): Path {
            if (!Files.exists(target)) return target
            val name = target.fileName.toString()
            val dot = name.lastIndexOf('.')
            val stem = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var i = 1
            while (true) {
                val candidate = target.resolveSibling("$stem ($i)$ext")
                if (!Files.exists(candidate)) return candidate
                i++
            }
        }
    }
}
