package zeus.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import zeus.core.CHANGELOG
import zeus.core.Format
import java.awt.Desktop
import java.net.URI

private const val PORTFOLIO_URL = "https://www.antoniorafael.com.br/"
private const val COMPANY_URL = "https://www.arsoftwaredevelopment.com.br/"
private const val REPO_URL = "https://github.com/" + DesktopUpdater.REPO
private const val RELEASES_URL = "$REPO_URL/releases"

internal fun openUrl(url: String) {
    runCatching { Desktop.getDesktop().browse(URI(url)) }
        .onFailure { runCatching { ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start() } }
}

/** Faixa no topo quando há versão nova (ou quando a última atualização falhou). */
@Composable
internal fun UpdateBanner(updater: DesktopUpdater, onUpdate: (DesktopRelease) -> Unit, onDetails: () -> Unit) {
    val state by updater.state.collectAsState()
    var installError by remember { mutableStateOf(updater.lastInstallError) }
    val text: String
    var action: (@Composable () -> Unit)? = null
    var progress: Float? = null
    when (val s = state) {
        is DesktopUpdateState.Available -> {
            text = "Zeus ${s.release.version} disponível. O Zeus fecha, instala por cima e abre de novo; transferências em andamento continuam depois."
            action = {
                TextButton(onClick = onDetails) { Text("Novidades", color = Muted) }
                Button(onClick = { onUpdate(s.release) }, enabled = updater.canInstall) { Text("Atualizar") }
            }
        }
        is DesktopUpdateState.Downloading -> {
            text = "Baixando Zeus ${s.release.version}… ${Format.bytes(s.done)}" + if (s.total > 0) " de ${Format.bytes(s.total)}" else ""
            progress = if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else null
        }
        is DesktopUpdateState.Installing -> text = "Instalando Zeus ${s.release.version}… o Zeus vai fechar e abrir de novo."
        is DesktopUpdateState.Failed -> {
            if (s.release == null) return
            text = "Não foi possível atualizar: ${s.message}"
            action = {
                TextButton(onClick = { openUrl(s.release.pageUrl) }) { Text("Baixar no GitHub", color = Muted) }
                Button(onClick = { onUpdate(s.release) }) { Text("Tentar de novo") }
            }
        }
        else -> {
            val err = installError ?: return
            text = err
            action = {
                TextButton(onClick = { updater.dismissError(); installError = null }) { Text("Ok", color = Muted) }
            }
        }
    }
    Column(Modifier.fillMaxWidth().background(Indigo.copy(alpha = 0.12f)).padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.SystemUpdateAlt, null, tint = Indigo)
            Spacer(Modifier.width(12.dp))
            Text(text, modifier = Modifier.weight(1f), fontSize = 13.sp)
            action?.let { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { it() } }
        }
        if (state is DesktopUpdateState.Downloading) {
            Spacer(Modifier.height(8.dp))
            val p = progress
            if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = Indigo, trackColor = Bg)
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Indigo, trackColor = Bg)
        }
    }
}

@Composable
internal fun AboutDialog(updater: DesktopUpdater, onUpdate: (DesktopRelease) -> Unit, onClose: () -> Unit) {
    val state by updater.state.collectAsState()
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } },
        text = {
            Column(
                Modifier.width(560.dp).heightIn(max = 620.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Cartão do app
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF1E3A8A), Color(0xFF3DB4F2))))
                        .padding(20.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val logo = remember { appLogo() }
                        if (logo != null) Image(logo, null, Modifier.size(56.dp)) else Icon(Icons.Filled.Bolt, null, tint = Gold, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Zeus", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("versão ${BuildInfo.VERSION} · Windows", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Transferência de arquivos entre celular e PC na velocidade máxima e sem limite de tamanho, e acesso remoto para ver e controlar o PC. " +
                            "Livre e de código aberto: tudo vai direto de um aparelho para o outro, sem nuvem, sem conta e sem coleta de dados.",
                        color = Color.White, fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    UpdateSection(state, updater, onUpdate)
                }

                // Desenvolvedor
                Section("Desenvolvedor") {
                    Text("Antônio Rafael", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Desenvolvedor Full Stack", fontSize = 13.sp, color = Muted)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Desenvolvedor Full Stack com foco em React, Node, Kotlin e bancos SQL/NoSQL. Fundador da AR Software Development, " +
                            "software house que cria sistemas web, aplicativos, automações e MVPs com acabamento profissional.",
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinkRow("Portfólio", "antoniorafael.com.br") { openUrl(PORTFOLIO_URL) }
                    HorizontalDivider(color = PanelHi)
                    LinkRow("AR Software Development", "arsoftwaredevelopment.com.br") { openUrl(COMPANY_URL) }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { openUrl(COMPANY_URL) },
                            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF1A1300)),
                        ) { Text("Quero um app como este", fontWeight = FontWeight.SemiBold) }
                        OutlinedButton(onClick = { openUrl(REPO_URL) }) { Text("Código-fonte") }
                    }
                }

                // Novidades
                Section("Novidades") {
                    var all by remember { mutableStateOf(false) }
                    val entries = if (all) CHANGELOG else CHANGELOG.take(3)
                    entries.forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("v${e.version}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(e.date, color = Muted, fontSize = 12.sp)
                            if (e.version == BuildInfo.VERSION) {
                                Spacer(Modifier.width(8.dp))
                                Text("atual", color = Gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        e.notes.forEach { n ->
                            Row {
                                Text("•", color = Gold, modifier = Modifier.width(16.dp))
                                Text(n, fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Row {
                        if (CHANGELOG.size > 3) TextButton(onClick = { all = !all }) { Text(if (all) "Mostrar menos" else "Mostrar tudo") }
                        TextButton(onClick = { openUrl(RELEASES_URL) }) { Text("Ver todas as versões") }
                    }
                }

                Section("Privacidade") {
                    Text(
                        "Arquivos e acesso remoto vão direto entre os seus aparelhos: pela rede local ou, fora de casa, pelo Tailscale (sempre criptografado de ponta a ponta). O Zeus não tem servidor nem nuvem. " +
                            "O próprio Zeus só usa a internet para verificar e baixar atualizações no GitHub. " +
                            "Só aceite envios de aparelhos que você conhece e use uma senha forte no acesso remoto.",
                        fontSize = 13.sp, color = Muted,
                    )
                }

                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Feito com ♥ no Brasil", fontSize = 12.sp, color = Muted)
                    Text("MIT License · © 2026 Antônio Rafael", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color(0xFF5A6488))
                }
            }
        },
    )
}

@Composable
private fun UpdateSection(state: DesktopUpdateState, updater: DesktopUpdater, onUpdate: (DesktopRelease) -> Unit) {
    val white = Color.White
    when (state) {
        is DesktopUpdateState.Available -> {
            Text("Versão ${state.release.version} disponível", fontWeight = FontWeight.SemiBold, color = white)
            Spacer(Modifier.height(8.dp))
            if (updater.canInstall) {
                Button(
                    onClick = { onUpdate(state.release) },
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF1A1300)),
                ) { Text("Atualizar agora") }
            } else {
                Button(onClick = { openUrl(state.release.pageUrl) }) { Text("Baixar no GitHub") }
            }
        }
        is DesktopUpdateState.Downloading -> {
            Text("Baixando ${Format.bytes(state.done)}" + if (state.total > 0) " de ${Format.bytes(state.total)}" else "", color = white, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            if (state.total > 0) LinearProgressIndicator(progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = Gold)
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Gold)
        }
        is DesktopUpdateState.Installing -> Text("Instalando… o Zeus vai fechar e abrir de novo.", color = white)
        is DesktopUpdateState.Checking -> Text("Procurando atualizações…", color = white)
        is DesktopUpdateState.UpToDate -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, tint = Ok, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Você está na versão mais recente", color = white, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { updater.check() }) { Text("Verificar de novo", color = white) }
        }
        is DesktopUpdateState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Não foi possível verificar: ${state.message}", color = white, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { state.release?.let(onUpdate) ?: updater.check() }) { Text("Tentar de novo", color = white) }
        }
        DesktopUpdateState.Idle -> OutlinedButton(onClick = { updater.check() }) { Text("Procurar atualizações", color = white) }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(18.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Indigo)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun LinkRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(subtitle, color = Muted, fontSize = 12.sp)
        }
        Text("↗", color = Muted)
    }
}
