package zeus.desktop.remote

import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import zeus.core.remote.HostMsg
import zeus.core.remote.MAX_DIR_ENTRIES
import zeus.core.remote.RemoteFile
import java.awt.Desktop
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import javax.swing.filechooser.FileSystemView

/** Pastas do PC para o gerenciador de arquivos do acesso remoto. */
object RemoteFiles {
    /** Pastas do usuário que aparecem no início (Área de Trabalho do OneDrive incluída, se for o caso). */
    private fun userFolders(): List<Pair<String, String>> {
        val known = listOf(
            "Área de Trabalho" to KnownFolders.FOLDERID_Desktop,
            "Downloads" to KnownFolders.FOLDERID_Downloads,
            "Documentos" to KnownFolders.FOLDERID_Documents,
            "Imagens" to KnownFolders.FOLDERID_Pictures,
            "Vídeos" to KnownFolders.FOLDERID_Videos,
            "Músicas" to KnownFolders.FOLDERID_Music,
        )
        return known.mapNotNull { (name, id) ->
            runCatching { Shell32Util.getKnownFolderPath(id) }.getOrNull()?.takeIf { File(it).isDirectory }?.let { name to it }
        }
    }

    private fun drives(): List<RemoteFile> {
        val fsv = runCatching { FileSystemView.getFileSystemView() }.getOrNull()
        return File.listRoots().map { root ->
            val label = runCatching { fsv?.getSystemDisplayName(root) }.getOrNull()?.takeIf { it.isNotBlank() } ?: root.path
            RemoteFile(label, root.path, true, root.totalSpace, 0)
        }
    }

    fun list(req: Int, path: String): HostMsg.DirList {
        if (path.isBlank()) {
            val entries = userFolders().map { (name, p) -> RemoteFile(name, p, true, 0, 0) } + drives()
            return HostMsg.DirList(req, "", null, entries, null)
        }
        val dir = runCatching { Paths.get(path).toAbsolutePath().normalize() }.getOrNull()
            ?: return HostMsg.DirList(req, path, "", emptyList(), "Caminho inválido")
        val parent = dir.parent?.toString() ?: ""
        if (!Files.isDirectory(dir)) return HostMsg.DirList(req, dir.toString(), parent, emptyList(), "Pasta não encontrada")
        return try {
            val out = ArrayList<RemoteFile>()
            var cut = false
            Files.newDirectoryStream(dir).use { stream ->
                for (p in stream) {
                    if (out.size >= MAX_DIR_ENTRIES) { cut = true; break }
                    val attrs = runCatching { Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: continue
                    if (isHidden(p)) continue
                    out += RemoteFile(p.fileName.toString(), p.toString(), attrs.isDirectory, if (attrs.isDirectory) 0 else attrs.size(), attrs.lastModifiedTime().toMillis())
                }
            }
            out.sortWith(compareBy<RemoteFile>({ !it.dir }, { it.name.lowercase() }))
            HostMsg.DirList(req, dir.toString(), parent, out, if (cut) "Mostrando só os primeiros $MAX_DIR_ENTRIES itens" else null)
        } catch (e: Exception) {
            HostMsg.DirList(req, dir.toString(), parent, emptyList(), "Sem permissão para abrir esta pasta")
        }
    }

    private fun isHidden(p: Path): Boolean = runCatching {
        val dos = Files.readAttributes(p, java.nio.file.attribute.DosFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        dos.isHidden && dos.isSystem
    }.getOrDefault(false)

    /** Abre no PC como um clique duplo (programa padrão, ou a pasta no Explorador). */
    fun open(path: String): Boolean = runCatching {
        val f = File(path)
        if (!f.exists()) return false
        if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(f) else ProcessBuilder("explorer.exe", f.absolutePath).start()
        true
    }.getOrDefault(false)
}
