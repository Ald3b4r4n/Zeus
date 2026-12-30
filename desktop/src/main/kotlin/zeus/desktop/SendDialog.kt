package zeus.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zeus.core.FileSource
import zeus.core.Format
import zeus.core.Peer
import zeus.core.collectLocalSources
import java.io.File

/** "Enviar com Zeus", do botão direito do Explorador: mostra o que vai e espera a escolha do aparelho. */
@Composable
fun SendDialog(files: List<File>, peers: List<Peer>, onSend: (Peer, List<FileSource>) -> Unit, onCancel: () -> Unit) {
    var sources by remember(files) { mutableStateOf<List<FileSource>?>(null) }
    var error by remember(files) { mutableStateOf<String?>(null) }

    LaunchedEffect(files) {
        withContext(Dispatchers.IO) { runCatching { collectLocalSources(files) } }
            .onSuccess { if (it.isEmpty()) error = "Nenhum arquivo legível na seleção" else sources = it }
            .onFailure { error = "Erro ao ler os arquivos: ${it.message}" }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(Icons.Filled.ArrowUpward, null, tint = Gold) },
        title = { Text("Enviar com Zeus") },
        text = {
            Column(Modifier.width(400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (files.size == 1) files.first().name else "${files.size} itens: " + files.take(5).joinToString(", ") { it.name },
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val ready = sources
                when {
                    error != null -> Text(error!!, color = Bad, fontSize = 13.sp)
                    ready == null -> Text("Lendo os arquivos…", color = Muted, fontSize = 13.sp)
                    else -> {
                        Text("${Format.count(ready.size, "arquivo", "arquivos")} · ${Format.bytes(ready.sumOf { it.size })}", color = Muted, fontSize = 13.sp)
                        if (peers.isEmpty()) {
                            Text("Procurando aparelhos… Abra o Zeus no celular, conectado ao mesmo Wi-Fi/roteador deste PC.", color = Gold, fontSize = 13.sp)
                        } else {
                            Text("Para qual aparelho?")
                            LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(peers, key = { it.id }) { p -> PeerRow(p, isSelected = false, onClick = { onSend(p, ready) }) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text(if (error == null) "Cancelar" else "Fechar") } },
    )
}
