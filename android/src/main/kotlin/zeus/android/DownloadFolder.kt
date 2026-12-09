package zeus.android

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import zeus.core.FileSink
import zeus.core.PathSanitizer
import zeus.core.SinkProvider
import java.io.IOException
import java.nio.channels.FileChannel

/**
 * Pasta de recebidos escolhida pelo usuário (seletor de pastas do Android, com permissão guardada).
 * Sem pasta escolhida, ou se a permissão sumiu, grava em Download/Zeus como antes.
 */
object DownloadFolder {
    const val DEFAULT_LABEL = "Download/Zeus"

    /** Pasta escolhida que ainda pode ser usada; null = padrão (Download/Zeus). */
    fun current(context: Context): Uri? {
        val s = context.zeus.settings.downloadTree ?: return null
        val uri = Uri.parse(s)
        val ok = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        return if (ok) uri else null
    }

    fun label(context: Context): String = current(context)?.let { labelOf(context, it) } ?: DEFAULT_LABEL

    /** Guarda a pasta escolhida no seletor (OpenDocumentTree). */
    fun choose(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(tree, flags)
        // A permissão da pasta anterior fica guardada: um recebimento pausado pode continuar nela.
        context.zeus.settings.downloadTree = tree.toString()
    }

    fun reset(context: Context) {
        context.zeus.settings.downloadTree = null
    }

    /** Uri para abrir a pasta escolhida no app de arquivos. */
    fun documentUri(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun labelOf(context: Context, tree: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return tree.toString()
        // Armazenamento interno: "primary:Movies/Zeus" -> "Movies/Zeus"
        if (tree.authority == "com.android.externalstorage.documents") {
            val vol = docId.substringBefore(':')
            val path = docId.substringAfter(':', "")
            val base = if (vol == "primary") "Armazenamento interno" else "Cartão $vol"
            return if (path.isEmpty()) base else path
        }
        return runCatching {
            context.contentResolver.query(documentUri(tree), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: docId
    }
}

/** Escolhe onde gravar a cada arquivo: pasta do usuário ou Download/Zeus. Retomadas voltam para onde começaram. */
class RoutingSinkProvider(private val context: Context) : SinkProvider {
    private val media = MediaStoreSinkProvider(context)
    private var tree: TreeSinkProvider? = null

    @Synchronized
    private fun treeFor(uri: Uri): TreeSinkProvider =
        tree?.takeIf { it.treeUri == uri } ?: TreeSinkProvider(context, uri).also { tree = it }

    override fun create(relativePath: String, size: Long): FileSink {
        val uri = DownloadFolder.current(context) ?: return media.create(relativePath, size)
        return treeFor(uri).create(relativePath, size)
    }

    override fun reopen(locator: String, relativePath: String, size: Long): FileSink? =
        if (locator.startsWith(TreeSinkProvider.PREFIX)) TreeSinkProvider.reopen(context, locator)
        else media.reopen(locator, relativePath, size)

    override fun discard(locator: String) =
        if (locator.startsWith(TreeSinkProvider.PREFIX)) TreeSinkProvider.discard(context, locator)
        else media.discard(locator)
}

/**
 * Grava numa pasta do Storage Access Framework. O arquivo fica como "nome.zeuspart" até chegar
 * inteiro e então é renomeado, como no PC. A gravação é posicional (vários pedaços em paralelo).
 */
class TreeSinkProvider(private val context: Context, val treeUri: Uri) : SinkProvider {
    private val resolver = context.contentResolver
    private val rootId = DocumentsContract.getTreeDocumentId(treeUri)
    private val dirs = HashMap<String, String>()

    override fun create(relativePath: String, size: Long): FileSink {
        val segments = PathSanitizer.segments(relativePath)
        val parent = dirFor(segments.dropLast(1))
        val name = segments.last()
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parent)
        val doc = DocumentsContract.createDocument(resolver, parentUri, "application/octet-stream", "$name$PART")
            ?: throw IOException("Não foi possível criar $name na pasta escolhida")
        val pfd = try {
            resolver.openFileDescriptor(doc, "rw") ?: throw IOException("Não foi possível abrir $name")
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, doc) }
            throw e as? IOException ?: IOException(e.message, e)
        }
        return TreeSink(resolver, doc, name, display(segments), ParcelFileDescriptor.AutoCloseOutputStream(pfd).channel)
    }

    private fun display(segments: List<String>) = DownloadFolder.label(context).trimEnd('/') + "/" + segments.joinToString("/")

    /** Acha ou cria as subpastas (mantém a estrutura da pasta enviada). */
    @Synchronized
    private fun dirFor(path: List<String>): String {
        var current = rootId
        val walked = ArrayList<String>()
        for (seg in path) {
            walked += seg
            val key = walked.joinToString("/")
            current = dirs[key] ?: (findChild(current, seg) ?: createDir(current, seg)).also { dirs[key] = it }
        }
        return current
    }

    private fun findChild(parentId: String, name: String): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name && c.getString(2) == Document.MIME_TYPE_DIR) return c.getString(0)
            }
        }
        return null
    }

    private fun createDir(parentId: String, name: String): String {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val created = DocumentsContract.createDocument(resolver, parentUri, Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Não foi possível criar a pasta $name")
        return DocumentsContract.getDocumentId(created)
    }

    private class TreeSink(
        private val resolver: ContentResolver,
        private val doc: Uri,
        private val finalName: String,
        private val shownPath: String,
        override val channel: FileChannel,
    ) : FileSink {
        override val locator: String = PREFIX + doc + "|" + finalName + "|" + shownPath

        override fun commit(): String {
            channel.close()
            rename(resolver, doc, finalName)
            return shownPath
        }

        override fun abort() {
            runCatching { channel.close() }
            runCatching { DocumentsContract.deleteDocument(resolver, doc) }
        }
    }

    companion object {
        const val PREFIX = "saf:"
        private const val PART = ".zeuspart"

        private fun parse(locator: String): Triple<Uri, String, String>? {
            val parts = locator.removePrefix(PREFIX).split('|')
            if (parts.size < 3) return null
            return Triple(Uri.parse(parts[0]), parts[1], parts.drop(2).joinToString("|"))
        }

        fun reopen(context: Context, locator: String): FileSink? {
            val (doc, name, shown) = parse(locator) ?: return null
            val resolver = context.contentResolver
            val pfd = runCatching { resolver.openFileDescriptor(doc, "rw") }.getOrNull() ?: return null
            return TreeSink(resolver, doc, name, shown, ParcelFileDescriptor.AutoCloseOutputStream(pfd).channel)
        }

        fun discard(context: Context, locator: String) {
            val (doc, _, _) = parse(locator) ?: return
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc) }
        }

        /** Tira o ".zeuspart"; se o nome já existe e o provedor não resolve sozinho, usa "nome (2).ext". */
        private fun rename(resolver: ContentResolver, doc: Uri, name: String) {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            for (n in 1..50) {
                val candidate = if (n == 1) name else "${name.substring(0, dot)} ($n)${name.substring(dot)}"
                val ok = runCatching { DocumentsContract.renameDocument(resolver, doc, candidate) }.isSuccess
                if (ok) return
            }
            throw IOException("Não foi possível finalizar $name")
        }
    }
}
