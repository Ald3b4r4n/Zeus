package zeus.android

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import zeus.core.FileSink
import zeus.core.FileSource
import zeus.core.LocalFileSource
import zeus.core.PathSanitizer
import zeus.core.SinkProvider
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.util.UUID

/** Grava os arquivos recebidos em Download/Zeus via MediaStore (sem permissão de armazenamento). */
class MediaStoreSinkProvider(private val context: Context) : SinkProvider {
    override fun create(relativePath: String, size: Long): FileSink {
        val segments = PathSanitizer.segments(relativePath)
        val name = segments.last()
        val dir = (listOf(Environment.DIRECTORY_DOWNLOADS, "Zeus") + segments.dropLast(1)).joinToString("/") + "/"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Não foi possível criar $name em Download/Zeus")
        val pfd = try {
            resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Não foi possível abrir $name")
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e as? IOException ?: IOException(e.message, e)
        }
        val channel = ParcelFileDescriptor.AutoCloseOutputStream(pfd).channel
        return object : FileSink {
            override val channel: FileChannel = channel

            override fun commit(): String {
                channel.close()
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                val finalName = runCatching {
                    resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull() ?: name
                return dir + finalName
            }

            override fun abort() {
                runCatching { channel.close() }
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

/**
 * Arquivo vindo de um content:// (seletor do Android, compartilhamento de outro app ou pasta).
 * Mantém um descritor base aberto e entrega duplicatas dele, para a permissão de leitura
 * continuar valendo mesmo se a tela que recebeu o compartilhamento for fechada.
 */
class UriSource(
    private val base: ParcelFileDescriptor,
    override val relativePath: String,
    override val size: Long,
) : FileSource {
    override fun open(): FileChannel = ParcelFileDescriptor.AutoCloseInputStream(base.dup()).channel
    fun close() = runCatching { base.close() }
}

/** Arquivo de uma pasta escolhida: abre o content:// só quando for enviado. */
class LazyUriSource(
    private val resolver: ContentResolver,
    private val uri: Uri,
    override val relativePath: String,
    override val size: Long,
) : FileSource {
    override fun open(): FileChannel {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Não foi possível abrir $relativePath")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).channel
    }
}

/** Lista pronta para envio + limpeza ao final (fecha descritores, apaga cópias temporárias). */
class PreparedSend(val sources: List<FileSource>, private val onCleanup: () -> Unit) {
    fun cleanup() = runCatching { onCleanup() }
}

object SendPreparer {
    private fun outbox(context: Context) = File(context.cacheDir, "outgoing").apply { mkdirs() }

    fun clearCache(context: Context) {
        runCatching { outbox(context).deleteRecursively() }
    }

    /** Arquivos avulsos (seletor ou compartilhamento). */
    fun fromUris(context: Context, uris: List<Uri>): PreparedSend {
        val resolver = context.contentResolver
        val sources = ArrayList<FileSource>()
        val temps = ArrayList<File>()
        val usedNames = HashSet<String>()
        for (uri in uris) {
            val meta = queryMeta(resolver, uri)
            var name = PathSanitizer.clean(meta.first ?: uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo")
            name = uniqueName(name, usedNames)
            val pfd = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Não foi possível abrir $name")
            if (pfd.statSize >= 0) {
                sources += UriSource(pfd, name, pfd.statSize)
            } else {
                // Não é arquivo comum (ex.: nuvem): copia para o cache antes de enviar.
                pfd.close()
                val tmp = File(outbox(context), UUID.randomUUID().toString())
                resolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 20) } }
                    ?: throw IOException("Não foi possível ler $name")
                temps += tmp
                sources += LocalFileSource(tmp.toPath(), name)
            }
        }
        return PreparedSend(sources) {
            sources.forEach { (it as? UriSource)?.close() }
            temps.forEach { it.delete() }
        }
    }

    /** Pasta escolhida pelo seletor de pastas, mantendo subpastas. */
    fun fromTree(context: Context, treeUri: Uri): PreparedSend {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val rootName = PathSanitizer.clean(queryMeta(resolver, rootDoc).first ?: "Pasta")
        val sources = ArrayList<FileSource>()
        walk(resolver, treeUri, rootId, rootName, sources)
        return PreparedSend(sources) {}
    }

    private fun walk(resolver: ContentResolver, tree: Uri, docId: String, prefix: String, out: MutableList<FileSource>) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        data class Entry(val id: String, val name: String, val mime: String, val size: Long)
        val entries = ArrayList<Entry>()
        resolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                entries += Entry(c.getString(0), c.getString(1) ?: "arquivo", c.getString(2) ?: "", if (c.isNull(3)) -1 else c.getLong(3))
            }
        }
        for (e in entries.sortedBy { it.name.lowercase() }) {
            val rel = "$prefix/${PathSanitizer.clean(e.name)}"
            if (e.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walk(resolver, tree, e.id, rel, out)
            } else {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, e.id)
                var size = e.size
                if (size < 0) {
                    // Tamanho desconhecido: pergunta ao próprio arquivo.
                    size = runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: -1
                }
                if (size >= 0) out += LazyUriSource(resolver, uri, rel, size)
            }
        }
    }

    private fun queryMeta(resolver: ContentResolver, uri: Uri): Pair<String?, Long?> = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null to null
            val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) }
            val s = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
            n to s
        }
    }.getOrNull() ?: (null to null)

    private fun uniqueName(name: String, used: MutableSet<String>): String {
        if (used.add(name.lowercase())) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$stem ($i)$ext"
            if (used.add(candidate.lowercase())) return candidate
            i++
        }
    }
}
