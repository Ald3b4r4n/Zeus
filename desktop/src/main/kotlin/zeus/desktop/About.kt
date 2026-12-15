package zeus.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InstallDesktop
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Work
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import zeus.core.CHANGELOG
import zeus.core.Format
import java.awt.Desktop
import java.net.URI
import javax.imageio.ImageIO

private const val SITE_URL = "https://antoniorafael.com.br"
private const val GITHUB_URL = "https://github.com/Ald3b4r4n"
private const val LINKEDIN_URL = "https://www.linkedin.com/in/antonio-rafael-souza-cruz-de-noronha-249539111/"
private const val REPO_URL = "https://github.com/" + DesktopUpdater.REPO
private const val RELEASES_URL = "$REPO_URL/releases"

private val HeroGradient = Brush.verticalGradient(listOf(Color(0xFF1E6FD9), Color(0xFF0B3D91), Color(0xFF0B2350)))
private val PhotoGold = Color(0xFFF5C76B)
private val CardShape = RoundedCornerShape(24.dp)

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

/** Janela "Sobre", no mesmo padrão dos outros apps do desenvolvedor; no fim, novidades e privacidade. */
@Composable
internal fun AboutDialog(updater: DesktopUpdater, onUpdate: (DesktopRelease) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp), color = Bg,
            modifier = Modifier.padding(16.dp).width(620.dp).heightIn(max = 760.dp).border(1.dp, PanelHi, RoundedCornerShape(28.dp)),
        ) { AboutContent(updater, onUpdate, onClose) }
    }
}

@Composable
internal fun AboutContent(updater: DesktopUpdater, onUpdate: (DesktopRelease) -> Unit, onClose: () -> Unit) {
    val state by updater.state.collectAsState()
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        ProfileHeader(onClose)
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            UpdateCard(state, updater, onUpdate)
            Bio()
            AndroidStack()
            DesktopStack()
            Text("Links", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            LinkCard(Icons.Filled.Language, "Site e portfólio", "antoniorafael.com.br") { openUrl(SITE_URL) }
            LinkCard(Icons.Filled.Code, "Repositório do Zeus", REPO_URL.removePrefix("https://")) { openUrl(REPO_URL) }
            LinkCard(Icons.Filled.Code, "GitHub", "github.com/Ald3b4r4n") { openUrl(GITHUB_URL) }
            LinkCard(Icons.Filled.Work, "LinkedIn", "Antônio Rafael Souza Cruz de Noronha") { openUrl(LINKEDIN_URL) }
            Text("Sobre o Zeus", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            Text(
                "Transferência de arquivos entre celular e PC na velocidade máxima e sem limite de tamanho, e acesso remoto para ver e controlar o PC. " +
                    "Livre e de código aberto: tudo vai direto de um aparelho para o outro, sem nuvem, sem conta e sem coleta de dados.",
                fontSize = 14.sp, lineHeight = 20.sp, color = Muted,
            )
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
                        "Arquivos e acesso remoto vão direto entre os seus aparelhos: pela rede local ou, fora de casa, pelo Tailscale (sempre criptografado de ponta a ponta). O Zeus não tem servidor nem nuvem, e o microfone do celular só é usado enquanto o botão Microfone está ligado no acesso remoto. " +
                            "O próprio Zeus só usa a internet para verificar e baixar atualizações no GitHub. " +
                            "Só aceite envios de aparelhos que você conhece e use uma senha forte no acesso remoto.",
                        fontSize = 13.sp, color = Muted,
                    )
            }
            AboutFooter(BuildInfo.VERSION)
        }
    }
}

/** Cabeçalho com a foto, igual ao do Nephalem, Vortex e Zipt. */
@Composable
private fun ProfileHeader(onBack: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
            .background(HeroGradient),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.padding(4.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White)
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 28.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val photo = remember {
                runCatching {
                    Thread.currentThread().contextClassLoader.getResourceAsStream("about_photo.jpg")?.use { BitmapPainter(ImageIO.read(it).toComposeImageBitmap()) }
                }.getOrNull()
            }
            val frame = Modifier.size(112.dp).clip(CircleShape).border(3.dp, PhotoGold, CircleShape)
            if (photo != null) Image(photo, "Antônio Rafael", frame, contentScale = ContentScale.Crop)
            else Box(frame.background(Color.White.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Person, null, Modifier.size(56.dp), tint = Color.White)
            }
            Spacer(Modifier.height(16.dp))
            Text("Antônio Rafael", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Desenvolvedor Android e Desktop", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PhotoGold)
            Spacer(Modifier.height(4.dp))
            Text("CEO — A&R Software Development", fontSize = 14.sp, color = Color.White.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun Bio() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            "Projeto e desenvolvo aplicativos Android, nativos em Kotlin e multiplataforma em Flutter, " +
                "e softwares para desktop em C++, C# e Python. Arquitetura sólida, desempenho e qualidade, " +
                "do protótipo à entrega.",
            fontSize = 16.sp, lineHeight = 24.sp,
        )
        Text(
            "Engenheiro de Software, policial militar, casado e pai. Fundei a A&R Software Development " +
                "para construir produtos digitais que resolvem problemas reais do dia a dia.",
            fontSize = 14.sp, lineHeight = 20.sp, color = Muted,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StackCard(icon: ImageVector, title: String, lead: String, tech: List<String>, accent: Color) {
    AboutCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = accent) }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(lead, fontSize = 12.sp, color = Muted)
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tech.forEach {
                Text(
                    it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accent,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun AndroidStack() = StackCard(
    Icons.Filled.PhoneAndroid, "Android", "Apps nativos e multiplataforma, offline-first.",
    listOf("Kotlin", "Jetpack Compose", "Flutter", "Dart", "Room"), Color(0xFFB794FF),
)

@Composable
private fun DesktopStack() = StackCard(
    Icons.Filled.Computer, "Desktop", "Software para Windows, do utilitário ao runtime nativo.",
    listOf("C++", "C#", "Python", "Kotlin", "Compose Multiplatform", "CMake"), Color(0xFF6EA8FF),
)

@Composable
private fun LinkCard(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(CardShape).background(Panel).border(1.dp, PanelHi, CardShape)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Indigo)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 12.sp, color = Muted)
        }
        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = Muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun AboutCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(CardShape).background(Panel).border(1.dp, PanelHi, CardShape).padding(18.dp), content = content)
}

@Composable
private fun CardHeader(icon: ImageVector, title: String, subtitle: String, tint: Color = Indigo) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 12.sp, color = Muted)
        }
    }
}

@Composable
private fun AboutFooter(version: String) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val logo = remember { appLogo() }
            if (logo != null) Image(logo, null, Modifier.size(36.dp)) else Icon(Icons.Filled.Bolt, null, tint = Gold, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Zeus $version", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("Kotlin + Compose · MIT License", fontSize = 12.sp, color = Muted)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Feito no Brasil por Antônio Rafael", fontSize = 11.sp, color = Color(0xFF5A6488))
    }
}

@Composable
private fun UpdateCard(state: DesktopUpdateState, updater: DesktopUpdater, onUpdate: (DesktopRelease) -> Unit) {
    val version = "Versão ${BuildInfo.VERSION}"
    AboutCard {
        when (state) {
            DesktopUpdateState.Idle -> {
                CardHeader(Icons.Filled.SystemUpdateAlt, version, "Atualizações pelo GitHub Releases")
                Spacer(Modifier.height(10.dp))
                Button(onClick = { updater.check() }) { Text("Verificar atualização") }
            }
            is DesktopUpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(14.dp))
                Text("Consultando o GitHub…", fontSize = 14.sp)
            }
            is DesktopUpdateState.UpToDate -> {
                CardHeader(Icons.Filled.CheckCircle, "Você está na versão mais recente", "Instalada: ${BuildInfo.VERSION}", Ok)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { updater.check() }) { Text("Verificar de novo") }
            }
            is DesktopUpdateState.Available -> {
                CardHeader(Icons.Filled.NewReleases, "Nova versão ${state.release.version}", "Instalada: ${BuildInfo.VERSION}", Gold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (updater.canInstall) {
                        Button(
                            onClick = { onUpdate(state.release) },
                            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF1A1300)),
                        ) { Text("Baixar e instalar") }
                    }
                    TextButton(onClick = { openUrl(state.release.pageUrl) }) { Text(if (updater.canInstall) "Ver no GitHub" else "Baixar no GitHub") }
                }
            }
            is DesktopUpdateState.Downloading -> {
                CardHeader(
                    Icons.Filled.CloudDownload, "Baixando ${state.release.version}…",
                    Format.bytes(state.done) + if (state.total > 0) " de ${Format.bytes(state.total)}" else "",
                )
                Spacer(Modifier.height(10.dp))
                if (state.total > 0) LinearProgressIndicator(progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = Gold)
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Gold)
            }
            is DesktopUpdateState.Installing -> CardHeader(Icons.Filled.InstallDesktop, "Instalando ${state.release.version}…", "O Zeus vai fechar e abrir de novo.")
            is DesktopUpdateState.Failed -> {
                CardHeader(Icons.Filled.ErrorOutline, "Não foi possível atualizar", state.message, Color(0xFFF87171))
                Spacer(Modifier.height(10.dp))
                Button(onClick = { state.release?.let(onUpdate) ?: updater.check() }) { Text("Tentar de novo") }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    AboutCard {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Indigo)
        Spacer(Modifier.height(10.dp))
        content()
    }
}
