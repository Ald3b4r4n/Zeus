package zeus.android.remote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import zeus.android.ui.Gold
import zeus.android.ui.Muted
import zeus.core.Format
import zeus.core.remote.RemoteFile
import zeus.core.remote.ViewerMsg
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Gerenciador de arquivos do PC: navegar pelas pastas, baixar para o celular (pela transferência
 * do Zeus), abrir no PC e mandar arquivos do celular direto para a pasta aberta.
 * O Voltar do celular sobe uma pasta; no início, fecha o painel.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RemoteFilesPanel(session: AndroidViewerSession, onUpload: (String) -> Unit, onClose: () -> Unit) {
    val listing by session.dirList.collectAsState()
    var path by remember { mutableStateOf(session.lastDir) }
    var req by remember { mutableIntStateOf(0) }
    val selected = remember { mutableStateListOf<String>() }
    var action by remember { mutableStateOf<RemoteFile?>(null) }
    val dateFmt = remember { SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault()) }

    fun open(p: String) {
        selected.clear()
        path = p
        session.lastDir = p
        req = session.nextReq()
        session.viewer.send(ViewerMsg.ListDir(req, p))
    }

    LaunchedEffect(Unit) { open(path) }

    val current = listing?.takeIf { it.req == req }
    BackHandler {
        when {
            selected.isNotEmpty() -> selected.clear()
            current?.parent != null -> open(current.parent!!)
            else -> onClose()
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0D1120)).systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF151B2E)).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("✕", color = Color.White, fontSize = 18.sp) }
            Column(Modifier.weight(1f)) {
                Text("Arquivos do PC", color = Color.White, fontSize = 15.sp)
                Text(
                    current?.path?.ifEmpty { "Início" } ?: path.ifEmpty { "Início" },
                    color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                )
            }
            val parent = current?.parent
            if (parent != null) TextButton(onClick = { open(parent) }) { Text("↑ Acima", color = Gold) }
            TextButton(onClick = { open(current?.path ?: path) }) { Text("↻", color = Color.White, fontSize = 18.sp) }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected.isNotEmpty()) {
                KeyChip("⬇ Baixar ${selected.size} no celular", ModState.LOCKED) {
                    session.viewer.send(ViewerMsg.Fetch(selected.toList()))
                    selected.clear()
                }
                KeyChip("Limpar seleção") { selected.clear() }
            } else {
                val here = current?.path.orEmpty()
                if (here.isNotEmpty()) {
                    KeyChip("⬆ Enviar do celular para esta pasta") { onUpload(here) }
                    KeyChip("Abrir esta pasta no PC") { session.viewer.send(ViewerMsg.OpenPath(here)) }
                }
                Text("Segure um item para selecionar vários", color = Muted, fontSize = 11.sp)
            }
        }
        current?.error?.let { Text(it, color = Gold, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (current == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else if (current.entries.isEmpty() && current.error == null) {
                Text("Pasta vazia", color = Muted, modifier = Modifier.align(Alignment.Center))
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(current.entries, key = { it.path }) { f ->
                        val isSel = f.path in selected
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (isSel) Color(0x33FFC531) else Color.Transparent)
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selected.isNotEmpty() -> if (isSel) selected.remove(f.path) else selected.add(f.path)
                                            f.dir -> open(f.path)
                                            else -> action = f
                                        }
                                    },
                                    onLongClick = { if (isSel) selected.remove(f.path) else selected.add(f.path) },
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (isSel) "☑" else if (f.dir) "📁" else icon(f.name), fontSize = 20.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, color = Color.White, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val info = buildList {
                                    if (!f.dir || current.path.isEmpty()) if (f.size > 0) add(Format.bytes(f.size))
                                    if (f.modified > 0) add(dateFmt.format(Date(f.modified)))
                                }
                                if (info.isNotEmpty()) Text(info.joinToString(" · "), color = Muted, fontSize = 11.sp)
                            }
                            if (f.dir) Text("›", color = Muted, fontSize = 20.sp)
                        }
                    }
                }
            }
        }
    }

    action?.let { f ->
        AlertDialog(
            onDismissRequest = { action = null },
            title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    "${Format.bytes(f.size)} · ${dateFmt.format(Date(f.modified))}\n\n" +
                        "Baixar: vai para a pasta de recebidos do Zeus no celular (Download/Zeus, ou a que você escolheu).",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                Button(onClick = { action = null; session.viewer.send(ViewerMsg.Fetch(listOf(f.path))) }) { Text("⬇ Baixar no celular") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { action = null; session.viewer.send(ViewerMsg.OpenPath(f.path)) }) { Text("Abrir no PC") }
                    TextButton(onClick = { action = null }) { Text("Cancelar") }
                }
            },
        )
    }
}

private fun icon(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "svg" -> "🖼"
    "mp4", "mkv", "avi", "mov", "webm", "wmv" -> "🎬"
    "mp3", "wav", "flac", "ogg", "m4a", "aac" -> "🎵"
    "pdf" -> "📕"
    "zip", "rar", "7z", "tar", "gz" -> "🗜"
    "exe", "msi", "bat", "cmd", "lnk" -> "⚙"
    "txt", "md", "log", "csv", "json", "xml" -> "📝"
    "doc", "docx", "odt" -> "📘"
    "xls", "xlsx", "ods" -> "📗"
    "ppt", "pptx", "odp" -> "📙"
    else -> "📄"
}
