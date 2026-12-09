package zeus.android.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
import zeus.android.R
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zeus.android.DownloadFolder
import zeus.android.MainActivity
import zeus.android.PreparedSend
import zeus.android.SendPreparer
import zeus.android.ZeusService
import zeus.android.zeus
import zeus.core.Direction
import zeus.core.Format
import zeus.core.IncomingOffer
import zeus.core.NetworkInfo
import zeus.core.Peer
import zeus.core.Platforms
import zeus.core.TransferSnapshot
import zeus.core.TransferStatus

internal val Gold = Color(0xFFFFC531)
internal val Indigo = Color(0xFF3DB4F2)
internal val Bg = Color(0xFF0D1120)
internal val Panel = Color(0xFF151B2E)
internal val PanelHi = Color(0xFF1D2540)
internal val Muted = Color(0xFF8D96B5)
internal val Ok = Color(0xFF4ADE80)
internal val Bad = Color(0xFFF87171)

internal val scheme = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1300),
    secondary = Indigo,
    background = Bg,
    surface = Panel,
    surfaceVariant = PanelHi,
    surfaceContainerHigh = PanelHi,
    onSurface = Color(0xFFE8EBF7),
    onSurfaceVariant = Muted,
    outline = Color(0xFF2E3758),
)

/** Ícones desenhados aqui para não depender do pacote grande de ícones. */
internal object ZIcons {
    val Bolt: ImageVector = ImageVector.Builder("bolt", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(13.5f, 1.5f); lineTo(4.5f, 13.5f); lineTo(10.5f, 13.5f); lineTo(9f, 22.5f)
            lineTo(18f, 10.5f); lineTo(12f, 10.5f); close()
        }
    }.build()
    val Pause: ImageVector = ImageVector.Builder("pause", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
            moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
        }
    }.build()
    val Up: ImageVector = arrow(up = true)
    val Down: ImageVector = arrow(up = false)
    val Phone: ImageVector = ImageVector.Builder("phone", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(7f, 2f); lineTo(17f, 2f); quadTo(19f, 2f, 19f, 4f); lineTo(19f, 20f); quadTo(19f, 22f, 17f, 22f)
            lineTo(7f, 22f); quadTo(5f, 22f, 5f, 20f); lineTo(5f, 4f); quadTo(5f, 2f, 7f, 2f); close()
            moveTo(7f, 5f); lineTo(7f, 18f); lineTo(17f, 18f); lineTo(17f, 5f); close()
        }
    }.build()
    val Computer: ImageVector = ImageVector.Builder("pc", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 16f); lineTo(3f, 16f); close()
            moveTo(5f, 6f); lineTo(5f, 14f); lineTo(19f, 14f); lineTo(19f, 6f); close()
            moveTo(8f, 18f); lineTo(16f, 18f); lineTo(16f, 20f); lineTo(8f, 20f); close()
        }
    }.build()
    val Folder: ImageVector = ImageVector.Builder("folder", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(3f, 5f); lineTo(10f, 5f); lineTo(12f, 7f); lineTo(21f, 7f); lineTo(21f, 19f); lineTo(3f, 19f); close()
        }
    }.build()
    val Gallery: ImageVector = ImageVector.Builder("gallery", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White), pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd) {
            moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 20f); lineTo(3f, 20f); close()
            moveTo(5f, 6f); lineTo(5f, 18f); lineTo(19f, 18f); lineTo(19f, 6f); close()
        }
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(6f, 17f); lineTo(10f, 11f); lineTo(13f, 15f); lineTo(15f, 12.5f); lineTo(18f, 17f); close()
            moveTo(15f, 7.5f); lineTo(17.5f, 7.5f); lineTo(17.5f, 10f); lineTo(15f, 10f); close()
        }
    }.build()
    val File: ImageVector = ImageVector.Builder("file", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            moveTo(6f, 2f); lineTo(14f, 2f); lineTo(20f, 8f); lineTo(20f, 22f); lineTo(6f, 22f); close()
            moveTo(13f, 3.5f); lineTo(13f, 9f); lineTo(18.5f, 9f); close()
        }
    }.build()

    private fun arrow(up: Boolean) = ImageVector.Builder(if (up) "up" else "down", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = androidx.compose.ui.graphics.SolidColor(Color.White)) {
            if (up) {
                moveTo(12f, 4f); lineTo(19f, 11f); lineTo(14f, 11f); lineTo(14f, 20f); lineTo(10f, 20f); lineTo(10f, 11f); lineTo(5f, 11f); close()
            } else {
                moveTo(12f, 20f); lineTo(19f, 13f); lineTo(14f, 13f); lineTo(14f, 4f); lineTo(10f, 4f); lineTo(10f, 13f); lineTo(5f, 13f); close()
            }
        }
    }.build()
}

@Composable
fun ZeusScreen(activity: MainActivity) {
    val app = activity.zeus
    val node = app.node
    val settings = app.settings
    val peers by node.peers.collectAsState()
    val transfers by node.transfers.collectAsState()
    val offers by node.offers.collectAsState()
    val serviceState by ZeusService.state.collectAsState()
    val serviceError by ZeusService.error.collectAsState()
    val settingsVersion by settings.version.collectAsState()
    val pendingShare by activity.pendingShare
    val localNetworkBlocked by activity.localNetworkBlocked
    val scope = rememberCoroutineScope()

    var target by remember { mutableStateOf<Peer?>(null) }
    var remotePasswordFor by remember { mutableStateOf<Peer?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    val update by app.update.collectAsState()
    var preparing by remember { mutableStateOf(false) }
    val ip = remember(peers.size, serviceState) { NetworkInfo.localAddresses().firstOrNull()?.address }

    fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()

    fun send(peer: Peer, prepare: () -> PreparedSend) {
        preparing = true
        scope.launch {
            val prepared = withContext(Dispatchers.IO) { runCatching { prepare() } }
            preparing = false
            prepared.onSuccess { p ->
                if (p.sources.isEmpty()) { p.cleanup(); toast("Nada para enviar") }
                else node.send(peer, p.sources) { p.cleanup() }
            }.onFailure { toast("Erro ao ler os arquivos: ${it.message}") }
        }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val peer = target
        if (peer != null && uris.isNotEmpty()) send(peer) { SendPreparer.fromUris(activity, uris) }
        target = null
    }
    // Seletor de fotos do sistema: mostra a galeria (álbuns, câmera) em vez da raiz do armazenamento.
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        val peer = target
        if (peer != null && uris.isNotEmpty()) send(peer) { SendPreparer.fromUris(activity, uris) }
        target = null
    }
    // Pasta onde salvar os recebidos (vale para os próximos arquivos, inclusive o pedido aberto).
    val pickDownloadDir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { DownloadFolder.choose(activity, uri) }
            .onFailure { toast("Não foi possível usar essa pasta: ${it.message}") }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val peer = target
        if (peer != null && uri != null) send(peer) { SendPreparer.fromTree(activity, uri) }
        target = null
    }

    MaterialTheme(colorScheme = scheme) {
        if (showAbout) {
            Surface(color = Bg, modifier = Modifier.fillMaxSize()) { AboutScreen(activity, onBack = { showAbout = false }) }
            return@MaterialTheme
        }
        remotePasswordFor?.let { p ->
            zeus.android.remote.RemotePasswordDialog(
                p.name,
                onConnect = { pw -> remotePasswordFor = null; zeus.android.remote.RemoteActivity.open(activity, p, pw) },
                onCancel = { remotePasswordFor = null },
            )
        }
        Surface(color = Bg, modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Header(
                        name = remember(settingsVersion) { settings.deviceName },
                        ip = ip,
                        state = serviceState,
                        error = serviceError,
                        onSettings = { showSettings = true },
                        onAbout = { showAbout = true },
                        onStart = { ZeusService.start(activity) },
                    )
                }
                (update as? zeus.android.UpdateUiState.Available)?.let { u ->
                    item { Banner("Zeus ${u.release.version} disponível. Atualize sem sair do app.", "Ver") { showAbout = true } }
                }
                if (localNetworkBlocked) {
                    item {
                        Banner("O Android está bloqueando o acesso à rede local. Sem ele o Zeus não encontra o PC.", "Permitir") { activity.askLocalNetwork() }
                    }
                }
                if (pendingShare.isNotEmpty()) {
                    item {
                        Banner("${Format.count(pendingShare.size, "item", "itens")} para enviar. Toque no aparelho de destino.", "Cancelar") { activity.pendingShare.value = emptyList() }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Aparelhos na rede", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { node.refreshDiscovery() }) { Icon(Icons.Filled.Refresh, "Procurar", tint = Muted) }
                    }
                }
                if (peers.isEmpty()) {
                    item {
                        Text(
                            "Procurando… Abra o Zeus no PC. O PC pode estar no cabo, desde que seja o mesmo roteador deste Wi-Fi.",
                            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
                items(peers, key = { it.id }) { p ->
                    PeerCard(
                        peer = p,
                        onClick = {
                            if (pendingShare.isNotEmpty()) {
                                val uris = pendingShare
                                activity.pendingShare.value = emptyList()
                                send(p) { SendPreparer.fromUris(activity, uris) }
                            } else {
                                target = p
                            }
                        },
                        onRemove = if (p.manual) ({
                            node.removeManualPeer(p.host)
                            settings.manualPeers = settings.manualPeers - p.host
                        }) else null,
                        // Acesso remoto: só PCs (o celular ainda não transmite a tela).
                        onRemote = if (p.platform != Platforms.ANDROID) ({
                            if (settings.remoteKey(p.id) != null) zeus.android.remote.RemoteActivity.open(activity, p, null)
                            else remotePasswordFor = p
                        }) else null,
                    )
                }
                item {
                    AddByIp { host ->
                        node.addManualPeer(host)
                        settings.manualPeers = settings.manualPeers + host.trim()
                    }
                }
                if (preparing) {
                    item { Text("Preparando arquivos…", color = Gold, fontSize = 13.sp) }
                }
                if (transfers.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Transferências", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (transfers.any { it.status.finished }) TextButton(onClick = { node.clearFinished() }) { Text("Limpar", color = Muted) }
                        }
                    }
                    items(transfers, key = { it.id }) { t ->
                        TransferCard(
                            t,
                            onCancel = { node.cancel(t.id) },
                            onPause = { node.pause(t.id) },
                            onResume = { node.resume(t.id) },
                            onOpen = { openDownloads(activity) },
                        )
                    }
                }
            }
        }

        target?.let { peer ->
            AlertDialog(
                onDismissRequest = { target = null },
                title = { Text("Enviar para ${peer.name}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Sem limite de tamanho. Pastas mantêm as subpastas.", color = Muted)
                        Spacer(Modifier.height(2.dp))
                        Button(
                            onClick = { pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(ZIcons.Gallery, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Galeria (fotos e vídeos)")
                        }
                        OutlinedButton(onClick = { pickFiles.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(ZIcons.File, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Arquivos")
                        }
                        OutlinedButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(ZIcons.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Pasta")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { target = null }) { Text("Cancelar", color = Muted) }
                },
            )
        }

        offers.firstOrNull()?.let { offer ->
            OfferDialog(offer, onChangeFolder = { pickDownloadDir.launch(DownloadFolder.current(activity)) }) { accept, trust ->
                if (accept && trust) settings.trust(offer.senderId, offer.senderName)
                node.respond(offer.id, accept)
            }
        }

        if (showSettings) {
            SettingsDialog(
                activity = activity,
                onChangeFolder = { pickDownloadDir.launch(DownloadFolder.current(activity)) },
                onClose = { showSettings = false },
            )
        }
    }
}

@Composable
private fun Header(name: String, ip: String?, state: ZeusService.State, error: String?, onSettings: () -> Unit, onAbout: () -> Unit, onStart: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.zeus_logo), contentDescription = null, modifier = Modifier.size(48.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Zeus", fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text(name, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val (txt, color) = when (state) {
                ZeusService.State.RUNNING -> (if (ip != null) "Pronto para receber · $ip" else "Sem Wi-Fi") to (if (ip != null) Ok else Bad)
                ZeusService.State.STARTING -> "Iniciando…" to Muted
                ZeusService.State.ERROR -> (error ?: "Erro ao iniciar") to Bad
                ZeusService.State.STOPPED -> "Parado" to Muted
            }
            Text(txt, color = color, fontSize = 12.sp)
        }
        if (state == ZeusService.State.STOPPED || state == ZeusService.State.ERROR) {
            TextButton(onClick = onStart) { Text("Iniciar") }
        }
        IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, "Sobre", tint = Muted) }
        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Configurações", tint = Muted) }
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Gold.copy(alpha = 0.12f)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Info, null, tint = Gold, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun PeerCard(peer: Peer, onClick: () -> Unit, onRemove: (() -> Unit)?, onRemote: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Indigo.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(if (peer.platform == Platforms.ANDROID) ZIcons.Phone else ZIcons.Computer, null, tint = Indigo, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(peer.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    peer.manual -> "${peer.host} · adicionado pelo IP"
                    zeus.core.NetworkInfo.isTailscale(peer.host) -> "${peer.host} · via Tailscale"
                    else -> peer.host
                },
                color = Muted, fontSize = 12.sp,
            )
        }
        if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Remover", tint = Muted) }
        if (onRemote != null) {
            TextButton(onClick = onRemote) { Text("Acessar", color = Gold, fontWeight = FontWeight.SemiBold) }
        }
        Icon(ZIcons.Up, null, tint = Gold, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AddByIp(onAdd: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }
    if (!open) {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Adicionar pelo IP", color = Muted)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = host, onValueChange = { host = it }, singleLine = true,
                placeholder = { Text("IP do PC (ex.: 192.168.0.10)") },
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { if (host.isNotBlank()) { onAdd(host); host = ""; open = false } }) { Icon(Icons.Filled.Check, "Adicionar", tint = Gold) }
        }
    }
}

@Composable
private fun TransferCard(t: TransferSnapshot, onCancel: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onOpen: () -> Unit) {
    val send = t.direction == Direction.SEND
    val accent = if (send) Indigo else Gold
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Icon(if (send) ZIcons.Up else ZIcons.Down, null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text((if (send) "Para " else "De ") + t.peerName + " · " + Format.bytes(t.totalBytes), color = Muted, fontSize = 12.sp, maxLines = 1)
            }
            if (t.status == TransferStatus.PAUSED) {
                IconButton(onClick = onResume) { Icon(Icons.Filled.PlayArrow, "Continuar", tint = Gold) }
            } else if (t.status.active && t.resumable) {
                IconButton(onClick = onPause) { Icon(ZIcons.Pause, "Pausar", tint = Muted, modifier = Modifier.size(20.dp)) }
            }
            when {
                !t.status.finished -> IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, "Cancelar", tint = Muted) }
                t.status == TransferStatus.DONE && !send -> TextButton(onClick = onOpen) { Text("Abrir") }
                t.status == TransferStatus.DONE -> Icon(Icons.Filled.Check, null, tint = Ok)
                else -> Icon(Icons.Filled.Warning, null, tint = Bad)
            }
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { t.progress },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = when (t.status) {
                TransferStatus.FAILED -> Bad
                TransferStatus.PAUSED -> Muted
                else -> accent
            },
            trackColor = Bg,
        )
        Spacer(Modifier.height(6.dp))
        val (text, color) = when (t.status) {
            TransferStatus.WAITING -> "Aguardando ${t.peerName} aceitar…" to Muted
            TransferStatus.RUNNING -> {
                val eta = t.etaSeconds?.let { " · faltam ${Format.duration(it)}" } ?: ""
                "${Format.bytes(t.bytesDone)} de ${Format.bytes(t.totalBytes)} · ${Format.speed(t.speed)}$eta" to Color(0xFFE8EBF7)
            }
            TransferStatus.DONE -> {
                val secs = ((t.finishedAt ?: t.startedAt) - t.startedAt) / 1000
                ("Concluído em ${Format.duration(secs.coerceAtLeast(1))} · média ${Format.speed(t.averageSpeed)}" +
                    (if (!send && t.savedTo != null) "\nSalvo em ${t.savedTo}" else "")) to Ok
            }
            TransferStatus.FAILED -> "Falhou: ${t.error ?: "erro"}" to Bad
            TransferStatus.CANCELLED -> "Cancelado" to Muted
            TransferStatus.REJECTED -> (t.error ?: "Recusado") to Bad
            TransferStatus.PAUSED -> "${Format.bytes(t.bytesDone)} de ${Format.bytes(t.totalBytes)} · ${t.note ?: "Pausado"}" to Gold
        }
        Text(text, color = color, fontSize = 12.sp)
    }
}

@Composable
private fun OfferDialog(offer: IncomingOffer, onChangeFolder: () -> Unit, onAnswer: (Boolean, Boolean) -> Unit) {
    var trust by remember(offer.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val version by context.zeus.settings.version.collectAsState()
    val dest = remember(version) { DownloadFolder.label(context) }
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(ZIcons.Down, null, tint = Gold) },
        title = { Text("${offer.senderName} quer enviar") },
        text = {
            Column {
                Text(offer.title, fontWeight = FontWeight.Medium)
                Text("${Format.count(offer.files.size, "arquivo", "arquivos")} · ${Format.bytes(offer.totalBytes)}", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                offer.files.take(5).forEach { Text("• ${it.path}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (offer.files.size > 5) Text("… e mais ${offer.files.size - 5}", fontSize = 12.sp, color = Muted)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Salvar em $dest", fontSize = 12.sp, color = Muted, modifier = Modifier.weight(1f, fill = false))
                    TextButton(onClick = onChangeFolder) { Text("Alterar", fontSize = 12.sp) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { trust = !trust }) {
                    Checkbox(checked = trust, onCheckedChange = { trust = it })
                    Text("Sempre aceitar deste aparelho", fontSize = 13.sp)
                }
            }
        },
        confirmButton = { Button(onClick = { onAnswer(true, trust) }) { Text("Aceitar") } },
        dismissButton = { TextButton(onClick = { onAnswer(false, false) }) { Text("Recusar") } },
    )
}

@Composable
private fun SettingsDialog(activity: MainActivity, onChangeFolder: () -> Unit, onClose: () -> Unit) {
    val app = activity.zeus
    val settings = app.settings
    val version by settings.version.collectAsState()
    var name by remember { mutableStateOf(settings.deviceName) }
    var streams by remember { mutableStateOf(settings.streams.toFloat()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Configurações") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nome na rede") }, singleLine = true)
                Text("Conexões paralelas por envio: ${streams.toInt()}", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Slider(value = streams, onValueChange = { streams = it }, valueRange = 1f..8f, steps = 6)
                Text("Pasta de recebidos", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                val folder = remember(version) { DownloadFolder.label(activity) }
                val custom = remember(version) { DownloadFolder.current(activity) != null }
                Text(folder, color = Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onChangeFolder) { Text("Alterar") }
                    if (custom) TextButton(onClick = { DownloadFolder.reset(activity) }) { Text("Usar ${DownloadFolder.DEFAULT_LABEL}") }
                }
                val trusted = remember(version) { settings.trusted }
                if (trusted.isNotEmpty()) {
                    Text("Aceitos automaticamente", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    trusted.forEach { (id, n) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n, modifier = Modifier.weight(1f), fontSize = 13.sp)
                            IconButton(onClick = { settings.untrust(id) }) { Icon(Icons.Filled.Delete, "Remover", tint = Muted) }
                        }
                    }
                }
                OutlinedButton(onClick = {
                    activity.startService(Intent(activity, ZeusService::class.java).setAction(ZeusService.ACTION_STOP))
                    onClose()
                }) { Text("Parar Zeus (deixa de receber)") }
                Text("Zeus ${zeus.android.BuildConfig.VERSION_NAME}", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (name.isNotBlank() && name.trim() != settings.deviceName) {
                    settings.deviceName = name
                    app.node.identity = app.node.identity.copy(name = settings.deviceName)
                    app.node.refreshDiscovery()
                }
                settings.streams = streams.toInt()
                onClose()
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Fechar") } },
    )
}

private fun openDownloads(activity: MainActivity) {
    // Pasta escolhida pelo usuário: abre direto nela.
    DownloadFolder.current(activity)?.let { tree ->
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(DownloadFolder.documentUri(tree), DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { activity.startActivity(i) }.isSuccess) return
        Toast.makeText(activity, "Os arquivos estão em ${DownloadFolder.label(activity)}", Toast.LENGTH_LONG).show()
        return
    }
    // Abre o app de arquivos na pasta Downloads (o Android não permite apontar direto para a subpasta).
    val intents = listOf(
        Intent(Intent.ACTION_VIEW).setDataAndType(
            DocumentsContract.buildRootUri("com.android.providers.downloads.documents", "downloads"),
            DocumentsContract.Root.MIME_TYPE_ITEM,
        ),
        Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS),
    )
    for (i in intents) {
        try {
            activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    Toast.makeText(activity, "Os arquivos estão em Download/Zeus", Toast.LENGTH_LONG).show()
}
