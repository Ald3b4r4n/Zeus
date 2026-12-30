package zeus.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import javax.imageio.ImageIO
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.awt.ComposeWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zeus.core.Direction
import zeus.core.Format
import zeus.core.IncomingOffer
import zeus.core.NetworkInfo
import zeus.core.Peer
import zeus.core.Platforms
import zeus.core.Protocol
import zeus.core.TransferSnapshot
import zeus.core.TransferStatus
import zeus.core.ZeusNode
import zeus.core.collectLocalSources
import zeus.desktop.remote.RemoteHostDialog
import zeus.desktop.remote.RemoteHub
import zeus.desktop.remote.RemotePasswordDialog
import zeus.desktop.remote.RemoteSessionBanner
import zeus.desktop.remote.ViewerRequest
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import javax.swing.JFileChooser

internal val Gold = Color(0xFFFFC531)
internal val Indigo = Color(0xFF3DB4F2)
internal val Bg = Color(0xFF0D1120)
internal val Panel = Color(0xFF151B2E)
internal val PanelHi = Color(0xFF1D2540)
internal val Muted = Color(0xFF8D96B5)
internal val Ok = Color(0xFF4ADE80)
internal val Bad = Color(0xFFF87171)

private val scheme = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1300),
    secondary = Indigo,
    background = Bg,
    surface = Panel,
    surfaceVariant = PanelHi,
    onSurface = Color(0xFFE8EBF7),
    onSurfaceVariant = Muted,
    outline = Color(0xFF2E3758),
)

@Composable
fun ZeusApp(
    node: ZeusNode,
    settings: DesktopSettings,
    window: ComposeWindow,
    startError: String?,
    scope: CoroutineScope,
    updater: DesktopUpdater,
    onUpdate: (DesktopRelease) -> Unit,
    hub: RemoteHub,
    explorerMenu: ExplorerMenu,
    toSend: List<File>,
    onSendClosed: () -> Unit,
    onOpenRemote: (ViewerRequest) -> Unit,
) {
    MaterialTheme(colorScheme = scheme) {
        Surface(color = Bg, modifier = Modifier.fillMaxSize()) {
            if (startError != null) {
                StartErrorScreen(startError)
                return@Surface
            }
            MainScreen(node, settings, window, scope, updater, onUpdate, hub, explorerMenu, toSend, onSendClosed, onOpenRemote)
        }
    }
}

@Composable
private fun StartErrorScreen(message: String) {
    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Error, null, tint = Bad, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("Não foi possível iniciar o Zeus", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(message, color = Muted)
    }
}

@Composable
private fun MainScreen(
    node: ZeusNode,
    settings: DesktopSettings,
    window: ComposeWindow,
    scope: CoroutineScope,
    updater: DesktopUpdater,
    onUpdate: (DesktopRelease) -> Unit,
    hub: RemoteHub,
    explorerMenu: ExplorerMenu,
    toSend: List<File>,
    onSendClosed: () -> Unit,
    onOpenRemote: (ViewerRequest) -> Unit,
) {
    var showAbout by remember { mutableStateOf(false) }
    var showRemote by remember { mutableStateOf(false) }
    var askPasswordFor by remember { mutableStateOf<Peer?>(null) }
    val remoteSessions by hub.server.sessions.collectAsState()

    fun openRemote(p: Peer, password: String?) {
        onOpenRemote(ViewerRequest(System.nanoTime(), p.id, p.name, p.host, p.port, password))
    }
    val peers by node.peers.collectAsState()
    val transfers by node.transfers.collectAsState()
    val offers by node.offers.collectAsState()
    val settingsVersion by settings.version.collectAsState()
    var selectedId by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var firewallOk by remember { mutableStateOf(true) }
    val menuPlace by explorerMenu.place.collectAsState()
    var menuBusy by remember { mutableStateOf(false) }
    var lastDir by remember { mutableStateOf<File?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val addresses = remember(peers.size) { NetworkInfo.localAddresses() }

    val selected = peers.firstOrNull { it.id == selectedId } ?: peers.singleOrNull()

    LaunchedEffect(Unit) {
        firewallOk = withContext(Dispatchers.IO) { Firewall.rulesPresent() }
    }

    fun sendFiles(files: List<File>) {
        val target = selected
        if (target == null) {
            scope.launch { snackbar.showSnackbar("Escolha um aparelho na lista à esquerda primeiro") }
            return
        }
        scope.launch {
            val sources = withContext(Dispatchers.IO) { runCatching { collectLocalSources(files) } }
            sources.onSuccess {
                if (it.isEmpty()) snackbar.showSnackbar("Nenhum arquivo legível na seleção")
                else node.send(target, it)
            }.onFailure { e -> snackbar.showSnackbar("Erro ao ler os arquivos: ${e.message}") }
        }
    }

    fun setExplorerMenu(on: Boolean) {
        menuBusy = true
        scope.launch {
            val error = withContext(Dispatchers.IO) { if (on) explorerMenu.turnOn() else explorerMenu.turnOff() }
            menuBusy = false
            snackbar.showSnackbar(error ?: if (on) "\"Enviar com Zeus\" está no botão direito do Windows" else "\"Enviar com Zeus\" saiu do botão direito do Windows")
        }
    }

    // Arrastar e soltar em qualquer ponto da janela.
    DisposableEffect(window) {
        val listener = object : DropTargetAdapter() {
            override fun dragEnter(dtde: DropTargetDragEvent) { dragging = true }
            override fun dragExit(dte: DropTargetEvent) { dragging = false }
            override fun drop(event: DropTargetDropEvent) {
                dragging = false
                event.acceptDrop(DnDConstants.ACTION_COPY)
                @Suppress("UNCHECKED_CAST")
                val files = runCatching { event.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File> }.getOrNull()
                event.dropComplete(files != null)
                if (!files.isNullOrEmpty()) sendFiles(files)
            }
        }
        val target = DropTarget(window.contentPane, DnDConstants.ACTION_COPY, listener, true)
        window.contentPane.dropTarget = target
        onDispose { window.contentPane.dropTarget = null }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(
                settings, addresses.firstOrNull()?.address, settingsVersion,
                onSettings = { showSettings = true },
                onAbout = { showAbout = true },
                onOpenFolder = { openFolder(settings.downloadDir.toString()) },
                onRemote = { showRemote = true },
                remoteActive = remoteSessions.isNotEmpty(),
            )
            UpdateBanner(updater, onUpdate = onUpdate, onDetails = { showAbout = true })
            RemoteSessionBanner(hub)
            if (!firewallOk && Firewall.isWindows && !settings.firewallBannerDismissed) {
                Banner(
                    "O Firewall do Windows pode bloquear o celular de enviar para este PC. Libere o Zeus (pede permissão de administrador).",
                    action = "Liberar",
                    onAction = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { Firewall.install() }
                            firewallOk = ok
                            snackbar.showSnackbar(if (ok) "Firewall liberado para o Zeus" else "Não foi possível criar as regras do firewall")
                        }
                    },
                    onDismiss = { settings.firewallBannerDismissed = true },
                )
            }
            if (menuPlace == ExplorerMenu.Place.MORE_OPTIONS && !settings.explorerBannerDismissed) {
                Banner(
                    "\"Enviar com Zeus\" já está no botão direito dos arquivos, em \"Mostrar mais opções\". Autorize uma vez para ele aparecer direto no menu do Windows 11 (pede permissão de administrador).",
                    action = "Autorizar", enabled = !menuBusy,
                    onAction = { setExplorerMenu(true) },
                    onDismiss = { settings.explorerBannerDismissed = true },
                )
            }
            Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PeersPanel(
                    peers = peers,
                    selected = selected,
                    onSelect = { selectedId = it.id },
                    onRefresh = { node.refreshDiscovery() },
                    onAdd = { host ->
                        node.addManualPeer(host)
                        settings.manualPeers = settings.manualPeers + host.trim()
                    },
                    onRemoveManual = { host ->
                        node.removeManualPeer(host)
                        settings.manualPeers = settings.manualPeers - host
                    },
                    onRemote = { p ->
                        if (settings.remoteKey(p.id) != null) openRemote(p, null) else askPasswordFor = p
                    },
                    modifier = Modifier.width(300.dp).fillMaxHeight(),
                )
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    DropZone(
                        target = selected,
                        streams = remember(settingsVersion) { settings.streams },
                        dragging = dragging,
                        onPickFiles = {
                            // Arquivos e pastas juntos: pasta selecionada vai inteira, com subpastas.
                            val files = pickToSend(window, lastDir, foldersOnly = false)
                            if (files.isNotEmpty()) { lastDir = files.first().parentFile; sendFiles(files) }
                        },
                        onPickFolder = {
                            val files = pickToSend(window, lastDir, foldersOnly = true)
                            if (files.isNotEmpty()) { lastDir = files.first().parentFile; sendFiles(files) }
                        },
                    )
                    TransfersPanel(
                        transfers,
                        onCancel = { node.cancel(it) },
                        onPause = { node.pause(it) },
                        onResume = { node.resume(it) },
                        onClear = { node.clearFinished() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }

    offers.firstOrNull()?.let { offer ->
        OfferDialog(
            offer = offer,
            destination = settings.downloadDir.toString(),
            onChangeFolder = { chooseDownloadDir(window, settings)?.toString() },
            onAnswer = { accept, trust ->
                if (accept && trust) settings.trust(offer.senderId, offer.senderName)
                node.respond(offer.id, accept)
            },
        )
    }

    if (toSend.isNotEmpty()) {
        SendDialog(toSend, peers, onSend = { peer, sources -> node.send(peer, sources); onSendClosed() }, onCancel = onSendClosed)
    }

    if (showAbout) AboutDialog(updater, onUpdate = onUpdate, onClose = { showAbout = false })

    if (showRemote) RemoteHostDialog(hub, settings, onClose = { showRemote = false })

    askPasswordFor?.let { p ->
        RemotePasswordDialog(p.name, onConnect = { pw -> askPasswordFor = null; openRemote(p, pw) }, onCancel = { askPasswordFor = null })
    }

    if (showSettings) {
        SettingsDialog(
            settings = settings,
            window = window,
            menuPlace = menuPlace,
            menuBusy = menuBusy,
            onExplorerMenu = ::setExplorerMenu,
            onClose = { showSettings = false },
            onRename = { name ->
                settings.deviceName = name
                node.identity = node.identity.copy(name = settings.deviceName)
                node.refreshDiscovery()
            },
            onFirewall = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { Firewall.install() }
                    firewallOk = ok
                    snackbar.showSnackbar(if (ok) "Firewall liberado para o Zeus" else "Não foi possível criar as regras do firewall")
                }
            },
        )
    }
}

@Composable
private fun TopBar(settings: DesktopSettings, ip: String?, version: Int, onSettings: () -> Unit, onAbout: () -> Unit, onOpenFolder: () -> Unit, onRemote: () -> Unit, remoteActive: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val logo = remember { appLogo() }
        if (logo != null) {
            Image(logo, contentDescription = null, modifier = Modifier.size(40.dp))
        } else {
            Icon(Icons.Filled.Bolt, null, tint = Gold, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Zeus", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            key(version) {
                Text(
                    "${settings.deviceName}  ·  ${ip ?: "sem rede"}  ·  porta ${Protocol.TCP_PORT}",
                    color = Muted, fontSize = 13.sp,
                )
            }
        }
        OutlinedButton(onClick = onOpenFolder) {
            Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Recebidos")
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onRemote) {
            Icon(Icons.Filled.ScreenShare, null, modifier = Modifier.size(18.dp), tint = if (remoteActive) Bad else LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
            Text(if (remoteActive) "Em acesso" else "Acesso remoto")
        }
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, "Sobre") }
        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Configurações") }
    }
}

/**
 * Seletor do Windows para envio. Com [foldersOnly] = false aceita arquivos e pastas misturados
 * (Ctrl/Shift para vários); uma pasta selecionada é enviada inteira.
 */
/** Escolhe a pasta de recebidos e salva nas configurações; devolve a nova pasta ou null se cancelado. */
private fun chooseDownloadDir(window: ComposeWindow, settings: DesktopSettings): java.nio.file.Path? {
    val chooser = JFileChooser(settings.downloadDir.toFile()).apply {
        dialogTitle = "Pasta onde salvar os arquivos recebidos"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    }
    if (chooser.showDialog(window, "Usar esta pasta") != JFileChooser.APPROVE_OPTION) return null
    val dir = (chooser.selectedFile ?: chooser.currentDirectory ?: return null).toPath()
    settings.downloadDir = dir
    return dir
}

private fun pickToSend(window: ComposeWindow, startDir: File?, foldersOnly: Boolean): List<File> {
    val chooser = JFileChooser(startDir).apply {
        dialogTitle = if (foldersOnly) "Escolha a pasta para enviar (vai inteira, com subpastas)" else "Escolha arquivos e/ou pastas para enviar"
        fileSelectionMode = if (foldersOnly) JFileChooser.DIRECTORIES_ONLY else JFileChooser.FILES_AND_DIRECTORIES
        isMultiSelectionEnabled = true
        approveButtonText = "Enviar"
        approveButtonToolTipText = "Enviar os itens selecionados. Pastas vão inteiras."
    }
    if (chooser.showDialog(window, "Enviar") != JFileChooser.APPROVE_OPTION) return emptyList()
    val picked = chooser.selectedFiles?.toList()?.ifEmpty { null } ?: listOfNotNull(chooser.selectedFile)
    // Modo pasta sem nada selecionado: envia a pasta que está aberta no seletor.
    if (picked.isEmpty() && foldersOnly) return listOfNotNull(chooser.currentDirectory)
    return picked.filter { it.exists() }
}

internal fun appLogo(): BitmapPainter? = runCatching {
    Thread.currentThread().contextClassLoader.getResourceAsStream("zeus.png")?.use { BitmapPainter(ImageIO.read(it).toComposeImageBitmap()) }
}.getOrNull()

@Composable
private fun <T> key(k: T, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun Banner(text: String, action: String, enabled: Boolean = true, onAction: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Gold.copy(alpha = 0.12f)).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Security, null, tint = Gold)
        Spacer(Modifier.width(12.dp))
        Text(text, modifier = Modifier.weight(1f), fontSize = 13.sp)
        TextButton(onClick = onDismiss) { Text("Agora não", color = Muted) }
        Button(onClick = onAction, enabled = enabled) { Text(action) }
    }
}

@Composable
private fun PeersPanel(
    peers: List<Peer>,
    selected: Peer?,
    onSelect: (Peer) -> Unit,
    onRefresh: () -> Unit,
    onAdd: (String) -> Unit,
    onRemoveManual: (String) -> Unit,
    onRemote: (Peer) -> Unit,
    modifier: Modifier,
) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Aparelhos na rede", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "Procurar", tint = Muted) }
            }
            Spacer(Modifier.height(8.dp))
            if (peers.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.WifiFind, null, tint = Muted, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Procurando…", color = Muted)
                    Spacer(Modifier.height(4.dp))
                    Text("Abra o Zeus no celular, conectado ao mesmo Wi-Fi/roteador deste PC.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(peers, key = { it.id }) { p ->
                        PeerRow(
                            p, p.id == selected?.id, onClick = { onSelect(p) },
                            onRemove = if (p.manual) ({ onRemoveManual(p.host) }) else null,
                            // Só PCs podem ser acessados (o celular ainda não transmite a tela).
                            onRemote = if (p.platform != Platforms.ANDROID) ({ onRemote(p) }) else null,
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = scheme.outline)
            var host by remember { mutableStateOf("") }
            Text("Não aparece? Adicione pelo IP mostrado no celular:", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    singleLine = true,
                    placeholder = { Text("192.168.0.20") },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { if (host.isNotBlank()) { onAdd(host); host = "" } }) { Icon(Icons.Filled.Add, "Adicionar", tint = Gold) }
            }
        }
    }
}

@Composable
internal fun PeerRow(p: Peer, isSelected: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)? = null, onRemote: (() -> Unit)? = null) {
    val border by animateColorAsState(if (isSelected) Gold else Color.Transparent)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PanelHi)
            .border(BorderStroke(1.5.dp, border), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (p.platform == Platforms.ANDROID) Icons.Filled.PhoneAndroid else Icons.Filled.Computer, null, tint = if (isSelected) Gold else Indigo)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    p.manual -> "${p.host} · adicionado pelo IP"
                    NetworkInfo.isTailscale(p.host) -> "${p.host} · via Tailscale"
                    else -> p.host
                },
                color = Muted, fontSize = 12.sp,
            )
        }
        if (onRemote != null) {
            IconButton(onClick = onRemote, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.ScreenShare, "Acessar este PC", tint = Gold, modifier = Modifier.size(18.dp)) }
        }
        if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, "Remover", tint = Muted, modifier = Modifier.size(16.dp)) }
    }
}

@Composable
private fun DropZone(target: Peer?, streams: Int, dragging: Boolean, onPickFiles: () -> Unit, onPickFolder: () -> Unit) {
    val borderColor by animateColorAsState(if (dragging) Gold else scheme.outline)
    val bg by animateColorAsState(if (dragging) Gold.copy(alpha = 0.08f) else Panel)
    Column(
        Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)).background(bg)
            .border(BorderStroke(2.dp, borderColor), RoundedCornerShape(16.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.UploadFile, null, tint = if (dragging) Gold else Indigo, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            if (target != null) "Arraste arquivos ou pastas aqui para enviar para ${target.name}" else "Escolha um aparelho e arraste arquivos ou pastas aqui",
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(4.dp))
        Text("Sem limite de tamanho · ${Format.count(streams, "conexão", "conexões em paralelo")}", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onPickFiles, enabled = target != null) {
                Icon(Icons.Filled.UploadFile, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Arquivos ou pastas")
            }
            OutlinedButton(onClick = onPickFolder, enabled = target != null) {
                Icon(Icons.Filled.CreateNewFolder, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Escolher pasta")
            }
        }
    }
}

@Composable
private fun TransfersPanel(
    transfers: List<TransferSnapshot>,
    onCancel: (Long) -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier,
) {
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Transferências", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (transfers.any { it.status.finished }) TextButton(onClick = onClear) { Text("Limpar concluídas", color = Muted) }
            }
            if (transfers.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Nenhuma transferência ainda", color = Muted)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    items(transfers, key = { it.id }) { TransferRow(it, onCancel, onPause, onResume) }
                }
            }
        }
    }
}

@Composable
private fun TransferRow(t: TransferSnapshot, onCancel: (Long) -> Unit, onPause: (Long) -> Unit, onResume: (Long) -> Unit) {
    val (statusText, statusColor, statusIcon) = statusOf(t)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PanelHi).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background((if (t.direction == Direction.SEND) Indigo else Gold).copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Icon(if (t.direction == Direction.SEND) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward, null, tint = if (t.direction == Direction.SEND) Indigo else Gold, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (t.direction == Direction.SEND) "Para " else "De ") + t.peerName + " · " + Format.bytes(t.totalBytes) + (if (t.fileCount > 1) " · ${Format.count(t.fileCount, "arquivo", "arquivos")}" else ""),
                    color = Muted, fontSize = 12.sp,
                )
            }
            if (statusIcon != null) Icon(statusIcon, null, tint = statusColor, modifier = Modifier.size(20.dp))
            if (t.status == TransferStatus.PAUSED) {
                IconButton(onClick = { onResume(t.id) }) { Icon(Icons.Filled.PlayArrow, "Continuar", tint = Gold) }
            } else if (t.status.active && t.resumable) {
                IconButton(onClick = { onPause(t.id) }) { Icon(Icons.Filled.Pause, "Pausar", tint = Muted) }
            }
            if (!t.status.finished) {
                IconButton(onClick = { onCancel(t.id) }) { Icon(Icons.Filled.Close, "Cancelar", tint = Muted) }
            } else if (t.status == TransferStatus.DONE && t.savedTo != null) {
                IconButton(onClick = { revealInExplorer(t.savedTo!!) }) { Icon(Icons.Filled.FolderOpen, "Mostrar na pasta", tint = Muted) }
            }
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { t.progress },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = when {
                t.status == TransferStatus.FAILED -> Bad
                t.status == TransferStatus.PAUSED -> Muted
                t.direction == Direction.SEND -> Indigo
                else -> Gold
            },
            trackColor = Bg,
        )
        Spacer(Modifier.height(6.dp))
        Text(statusText, color = statusColor, fontSize = 12.sp)
    }
}

private data class StatusView(val text: String, val color: Color, val icon: ImageVector?)

private fun statusOf(t: TransferSnapshot): StatusView = when (t.status) {
    TransferStatus.WAITING -> StatusView("Aguardando ${t.peerName} aceitar…", Muted, null)
    TransferStatus.RUNNING -> {
        val eta = t.etaSeconds?.let { " · faltam ${Format.duration(it)}" } ?: ""
        StatusView("${Format.bytes(t.bytesDone)} de ${Format.bytes(t.totalBytes)} · ${Format.speed(t.speed)}$eta · ${Format.count(t.streams, "conexão", "conexões")}", Color(0xFFE8EBF7), null)
    }
    TransferStatus.DONE -> {
        val secs = ((t.finishedAt ?: t.startedAt) - t.startedAt) / 1000
        StatusView("Concluído em ${Format.duration(secs.coerceAtLeast(1))} · média ${Format.speed(t.averageSpeed)}", Ok, Icons.Filled.CheckCircle)
    }
    TransferStatus.FAILED -> StatusView("Falhou: ${t.error ?: "erro desconhecido"}", Bad, Icons.Filled.Error)
    TransferStatus.CANCELLED -> StatusView("Cancelado", Muted, Icons.Filled.Close)
    TransferStatus.REJECTED -> StatusView(t.error ?: "Recusado", Bad, Icons.Filled.Close)
    TransferStatus.PAUSED -> StatusView(
        "${Format.bytes(t.bytesDone)} de ${Format.bytes(t.totalBytes)} · ${t.note ?: "Pausado"}",
        Gold, Icons.Filled.PauseCircle,
    )
}

@Composable
private fun OfferDialog(
    offer: IncomingOffer,
    destination: String,
    onChangeFolder: () -> String?,
    onAnswer: (accept: Boolean, trust: Boolean) -> Unit,
) {
    var trust by remember(offer.id) { mutableStateOf(false) }
    var dest by remember(offer.id) { mutableStateOf(destination) }
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Filled.ArrowDownward, null, tint = Gold) },
        title = { Text("${offer.senderName} quer enviar") },
        text = {
            Column {
                Text(offer.title, fontWeight = FontWeight.Medium)
                Text("${Format.count(offer.files.size, "arquivo", "arquivos")} · ${Format.bytes(offer.totalBytes)} · ${offer.senderHost}", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                offer.files.take(6).forEach { Text("• ${it.path}  (${Format.bytes(it.size)})", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (offer.files.size > 6) Text("… e mais ${offer.files.size - 6}", fontSize = 12.sp, color = Muted)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Salvar em: $dest", fontSize = 12.sp, color = Muted, modifier = Modifier.weight(1f, fill = false))
                    TextButton(onClick = { onChangeFolder()?.let { dest = it } }) { Text("Alterar", fontSize = 12.sp) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { trust = !trust }) {
                    Checkbox(checked = trust, onCheckedChange = { trust = it })
                    Text("Sempre aceitar de ${offer.senderName}", fontSize = 13.sp)
                }
            }
        },
        confirmButton = { Button(onClick = { onAnswer(true, trust) }) { Text("Aceitar") } },
        dismissButton = { TextButton(onClick = { onAnswer(false, false) }) { Text("Recusar") } },
    )
}

@Composable
private fun SettingsDialog(
    settings: DesktopSettings,
    window: ComposeWindow,
    menuPlace: ExplorerMenu.Place?,
    menuBusy: Boolean,
    onExplorerMenu: (Boolean) -> Unit,
    onClose: () -> Unit,
    onRename: (String) -> Unit,
    onFirewall: () -> Unit,
) {
    val version by settings.version.collectAsState()
    var name by remember { mutableStateOf(settings.deviceName) }
    var streams by remember { mutableStateOf(settings.streams.toFloat()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Configurações") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nome deste PC na rede") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Pasta de recebidos", fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    key(version) { Text(settings.downloadDir.toString(), color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f)) }
                    TextButton(onClick = { chooseDownloadDir(window, settings) }) { Text("Alterar") }
                }
                Text("Conexões paralelas por envio: ${streams.toInt()}", fontWeight = FontWeight.Medium)
                Slider(value = streams, onValueChange = { streams = it }, valueRange = 1f..8f, steps = 6)
                Text("Mais conexões costumam render mais no Wi-Fi. 4 é um bom padrão; teste 6–8 em Wi-Fi 6.", color = Muted, fontSize = 12.sp)
                val trusted = settings.trusted
                if (trusted.isNotEmpty()) {
                    Text("Aceitos automaticamente", fontWeight = FontWeight.Medium)
                    trusted.forEach { (id, n) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n, modifier = Modifier.weight(1f), fontSize = 13.sp)
                            IconButton(onClick = { settings.untrust(id) }) { Icon(Icons.Filled.Delete, "Remover", tint = Muted) }
                        }
                    }
                }
                if (menuPlace != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("\"Enviar com Zeus\" no botão direito", fontWeight = FontWeight.Medium)
                            Text(
                                if (menuPlace == ExplorerMenu.Place.MORE_OPTIONS) "Está em \"Mostrar mais opções\"." else "No Explorador de Arquivos, para arquivos e pastas.",
                                color = Muted, fontSize = 12.sp,
                            )
                        }
                        if (menuPlace == ExplorerMenu.Place.MORE_OPTIONS) {
                            TextButton(onClick = { onExplorerMenu(true) }, enabled = !menuBusy) { Text("Pôr no menu principal") }
                        }
                        Switch(checked = menuPlace != ExplorerMenu.Place.OFF, onCheckedChange = onExplorerMenu, enabled = !menuBusy)
                    }
                }
                if (Firewall.isWindows) {
                    OutlinedButton(onClick = onFirewall) {
                        Icon(Icons.Filled.Security, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Liberar Zeus no Firewall do Windows")
                    }
                }
                Text("Zeus ${BuildInfo.VERSION}", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (name.isNotBlank() && name != settings.deviceName) onRename(name)
                settings.streams = streams.toInt()
                onClose()
            }, colors = ButtonDefaults.buttonColors()) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Fechar") } },
    )
}
