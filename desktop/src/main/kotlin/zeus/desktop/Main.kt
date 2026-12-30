package zeus.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import zeus.core.DeviceIdentity
import zeus.core.Direction
import zeus.core.Format
import zeus.core.LocalDirSinkProvider
import zeus.core.NodeEvent
import zeus.core.Platforms
import zeus.core.TransferStatus
import zeus.core.ZeusNode
import zeus.desktop.service.AgentLink
import zeus.desktop.service.LoginService
import zeus.desktop.service.LoginServiceSetup
import javax.imageio.ImageIO
import javax.swing.UIManager

fun main(args: Array<String>) {
    // Aberto como administrador pelo próprio Zeus só para instalar ou remover o serviço.
    LoginServiceSetup.run(args)?.let { kotlin.system.exitProcess(it) }
    // --tray: aberto junto com o Windows, começa só na bandeja.
    val startHidden = "--tray" in args
    // "Enviar com Zeus" no Explorador: os arquivos escolhidos.
    val selection = SendList.take(args)
    // Já existe um Zeus aberto? Só traz a janela dele para frente, com os arquivos, e sai.
    val instance = SingleInstance()
    if (instance.notifyRunningInstance(selection)) return
    instance.listen()
    if (selection.isNotEmpty()) instance.request(selection)
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }

    val settings = DesktopSettings()
    val sinks = LocalDirSinkProvider { settings.downloadDir }
    val node = ZeusNode(
        identity = DeviceIdentity(settings.deviceId, settings.deviceName, Platforms.currentDesktop()),
        sinks = sinks,
        settings = settings,
        stateDir = settings.resumeDir,
    )
    // Com o "Acesso antes do login", quem estava atendendo até agora era o serviço: ele solta as portas.
    val link = AgentLink(installed = { LoginService.installed() != null }) { lines -> lines.forEach(settings::logRemote) }
    val startError = startNode(node, link)?.message
    link.keep()
    settings.manualPeers.forEach { node.addManualPeer(it) }

    val explorerMenu = ExplorerMenu(settings)
    kotlin.concurrent.thread(name = "zeus-explorer-menu", isDaemon = true) { explorerMenu.sync() }

    // Procura versão nova no GitHub ao abrir e a cada 6 horas.
    val updater = DesktopUpdater(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
    updater.startPeriodicCheck()

    // Acesso remoto: atende quem acessa este PC e acompanha o Tailscale.
    val hub = zeus.desktop.remote.RemoteHub(node, settings, sinks, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO), link)

    /** Fecha a rede; se houver o serviço, ele passa a atender. */
    fun shutdown() {
        hub.server.disconnectAll()
        // Pausa o que estiver em andamento: continua de onde parou ao abrir o Zeus de novo.
        node.pauseAll()
        node.stop()
        link.close()
        node.dropConnections()
    }

    val iconImage = Thread.currentThread().contextClassLoader.getResourceAsStream("zeus.png")?.use { ImageIO.read(it) }
    val icon = iconImage?.let { BitmapPainter(it.toComposeImageBitmap()) }

    application {
        var visible by remember { mutableStateOf(!startHidden) }
        var toSend by remember { mutableStateOf(emptyList<java.io.File>()) }
        val remoteWindows = remember { androidx.compose.runtime.mutableStateListOf<zeus.desktop.remote.ViewerRequest>() }
        val trayState = rememberTrayState()
        val windowState = rememberWindowState(size = DpSize(1040.dp, 720.dp))
        val scope = rememberCoroutineScope()

        fun quit() {
            shutdown()
            exitApplication()
        }

        if (icon != null) {
            Tray(
                icon = icon,
                state = trayState,
                tooltip = "Zeus — ${settings.deviceName}",
                onAction = { visible = true },
                menu = {
                    Item("Abrir Zeus", onClick = { visible = true })
                    Item("Abrir pasta de recebidos", onClick = { openFolder(settings.downloadDir.toString()) })
                    Item("Encerrar acessos remotos", onClick = { hub.server.endAll() })
                    Separator()
                    Item("Sair", onClick = { quit() })
                },
            )
        }

        for (req in remoteWindows) {
            androidx.compose.runtime.key(req.id) {
                zeus.desktop.remote.RemoteViewerWindow(req, node.identity, node, settings, onClose = { remoteWindows.remove(req) })
            }
        }

        // Avisa na bandeja quando alguém entra ou sai deste PC.
        LaunchedEffect(Unit) {
            hub.events.collect { e ->
                when (e) {
                    is zeus.core.remote.RemoteAccessEvent.Connected -> trayState.sendNotification(Notification("${e.viewer.name} está acessando este PC", "Para encerrar, use \"Encerrar acesso\" no Zeus ou na bandeja."))
                    is zeus.core.remote.RemoteAccessEvent.Disconnected -> trayState.sendNotification(Notification("Acesso remoto encerrado", "${e.viewer.name} saiu."))
                    is zeus.core.remote.RemoteAccessEvent.Refused -> if (e.reason == "Senha incorreta") trayState.sendNotification(Notification("Tentativa de acesso recusada", "${e.name} (${e.address}) errou a senha.", Notification.Type.Warning))
                }
            }
        }

        Window(
            onCloseRequest = {
                if (icon == null) {
                    quit()
                } else {
                    visible = false
                    toSend = emptyList()
                    if (!settings.trayHintShown) {
                        settings.trayHintShown = true
                        trayState.sendNotification(Notification("Zeus continua aberto", "O Zeus segue recebendo arquivos na bandeja. Para fechar de vez, use \"Sair\" no ícone da bandeja."))
                    }
                }
            },
            visible = visible,
            state = windowState,
            title = "Zeus",
            icon = icon,
        ) {
            window.minimumSize = java.awt.Dimension(820, 560)

            LaunchedEffect(Unit) {
                instance.requests.collect { files ->
                    if (files.isNotEmpty()) toSend = files
                    visible = true
                    kotlinx.coroutines.delay(150) // espera a janela ficar visível
                    if (window.extendedState and java.awt.Frame.ICONIFIED != 0) window.extendedState = java.awt.Frame.NORMAL
                    // O Windows bloqueia toFront() de apps em segundo plano; "sempre visível" por um instante contorna.
                    window.isAlwaysOnTop = true
                    window.toFront()
                    window.requestFocus()
                    window.isAlwaysOnTop = false
                }
            }

            LaunchedEffect(Unit) {
                node.events.collect { e ->
                    when (e) {
                        is NodeEvent.OfferReceived -> {
                            visible = true
                            window.toFront()
                            if (!window.isFocused) {
                                trayState.sendNotification(Notification("${e.offer.senderName} quer enviar arquivos", "${e.offer.title} · ${Format.bytes(e.offer.totalBytes)}"))
                            }
                        }
                        is NodeEvent.TransferFinished -> {
                            val t = e.transfer
                            if (!window.isFocused || !visible) {
                                val verb = if (t.direction == Direction.SEND) "Enviado para" else "Recebido de"
                                when (t.status) {
                                    TransferStatus.DONE -> trayState.sendNotification(Notification("$verb ${t.peerName}", "${t.title} · ${Format.bytes(t.totalBytes)} · média ${Format.speed(t.averageSpeed)}"))
                                    TransferStatus.FAILED -> trayState.sendNotification(Notification("Falha na transferência", t.error ?: t.title, Notification.Type.Error))
                                    else -> Unit
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }

            ZeusApp(
                node = node, settings = settings, window = window, startError = startError, scope = scope,
                updater = updater,
                hub = hub,
                explorerMenu = explorerMenu,
                toSend = toSend,
                onSendClosed = { toSend = emptyList() },
                onOpenRemote = { remoteWindows.add(it) },
                onUpdate = { release ->
                    updater.download(release) { msi ->
                        // Entrega para o script e fecha: o instalador não troca arquivos em uso.
                        updater.launchInstaller(msi)
                        shutdown()
                        kotlin.system.exitProcess(0)
                    }
                },
            )
        }
    }
}

/** Abre as portas do Zeus. Com o serviço instalado, insiste enquanto ele as solta. Null = deu certo. */
private fun startNode(node: ZeusNode, link: AgentLink): Throwable? {
    val end = System.nanoTime() + 10_000_000_000
    while (true) {
        link.claim()
        val error = runCatching { node.start() }.exceptionOrNull() ?: return null
        if (LoginService.installed() == null || System.nanoTime() > end) return error
        Thread.sleep(500)
    }
}

fun openFolder(path: String) {
    runCatching {
        val f = java.io.File(path)
        if (!f.exists()) f.mkdirs()
        java.awt.Desktop.getDesktop().open(f)
    }
}

/** Abre o Explorer com o arquivo selecionado (ou a pasta). */
fun revealInExplorer(path: String) {
    val f = java.io.File(path)
    if (Firewall.isWindows && f.isFile) {
        runCatching { ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start() }
    } else {
        openFolder(if (f.isDirectory) f.path else f.parent ?: f.path)
    }
}
