package zeus.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import zeus.android.BuildConfig
import zeus.android.MainActivity
import zeus.android.R
import zeus.android.UpdateUiState
import zeus.android.update.ReleaseInfo
import zeus.android.update.UpdateChecker
import zeus.android.update.UpdateDownloads
import zeus.android.update.UpdateInstaller
import zeus.android.zeus
import zeus.core.CHANGELOG
import zeus.core.ChangelogEntry
import java.util.Locale

private const val SITE_URL = "https://antoniorafael.com.br"
private const val GITHUB_URL = "https://github.com/Ald3b4r4n"
private const val LINKEDIN_URL = "https://www.linkedin.com/in/antonio-rafael-souza-cruz-de-noronha-249539111/"
private const val REPO_URL = "https://github.com/" + UpdateChecker.REPO
private const val RELEASES_URL = "$REPO_URL/releases"
private const val RECENT_VERSIONS = 5

private val BrandGradient = Brush.linearGradient(listOf(Color(0xFF0B3D91), Color(0xFF1E6FD9), Color(0xFF3DB4F2)))
private val HeroGradient = Brush.verticalGradient(listOf(Color(0xFF1E6FD9), Color(0xFF0B3D91), Color(0xFF0B2350)))
private val PhotoGold = Color(0xFFF5C76B)
private val CardShape = RoundedCornerShape(24.dp)
private val Ink = Color(0xFF0D1120)
private val Mono = FontFamily.Monospace

/** Tela "Sobre", no mesmo padrão dos outros apps do desenvolvedor; no fim, novidades e privacidade. */
@Composable
fun AboutScreen(activity: MainActivity, onBack: () -> Unit) {
    val app = activity.zeus
    val update by app.update.collectAsState()
    val uri = LocalUriHandler.current
    fun open(url: String) { runCatching { uri.openUri(url) } }
    BackHandler(onBack = onBack)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            ProfileHeader(onBack)
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                UpdateCard(update, onCheck = { app.checkForUpdates() })
                Bio()
                AndroidStack()
                DesktopStack()
                Text("Links", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                LinkCard(AboutIcons.Web, "Site e portfólio", "antoniorafael.com.br") { open(SITE_URL) }
                LinkCard(AboutIcons.Code, "Repositório do Zeus", REPO_URL.removePrefix("https://")) { open(REPO_URL) }
                LinkCard(AboutIcons.Code, "GitHub", "github.com/Ald3b4r4n") { open(GITHUB_URL) }
                LinkCard(AboutIcons.Work, "LinkedIn", "Antônio Rafael Souza Cruz de Noronha") { open(LINKEDIN_URL) }
                Text("Sobre o Zeus", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                Text(
                    "Transferência de arquivos entre celular e PC na velocidade máxima e sem limite de tamanho, e acesso remoto para ver e controlar o PC. " +
                        "Livre e de código aberto: tudo vai direto de um aparelho para o outro, sem nuvem, sem conta e sem coleta de dados.",
                    fontSize = 14.sp, lineHeight = 20.sp, color = Muted,
                )
                ChangelogCard()
                PrivacyCard()
                AboutFooter(BuildConfig.VERSION_NAME)
            }
        }
    }
}

/** Cabeçalho com a foto, igual ao do Nephalem, Vortex e Zipt. */
@Composable
private fun ProfileHeader(onBack: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
            .background(HeroGradient).statusBarsPadding(),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.padding(4.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White)
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 28.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painterResource(R.drawable.about_photo), contentDescription = "Antônio Rafael", contentScale = ContentScale.Crop,
                modifier = Modifier.size(112.dp).clip(CircleShape).border(3.dp, PhotoGold, CircleShape),
            )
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
    AboutIcons.Phone, "Android", "Apps nativos e multiplataforma, offline-first.",
    listOf("Kotlin", "Jetpack Compose", "Flutter", "Dart", "Room"), Color(0xFFB794FF),
)

@Composable
private fun DesktopStack() = StackCard(
    AboutIcons.Computer, "Desktop", "Software para Windows, do utilitário ao runtime nativo.",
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
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted, modifier = Modifier.size(18.dp))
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
            Image(painterResource(R.drawable.zeus_logo), contentDescription = null, modifier = Modifier.size(36.dp))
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

// ---------------------------------------------------------------------------- versão

@Composable
private fun UpdateCard(update: UpdateUiState, onCheck: () -> Unit) {
    if (update is UpdateUiState.Available) { UpdatePanel(update.release); return }
    AboutCard {
        val version = "Versão ${BuildConfig.VERSION_NAME}"
        when (update) {
            UpdateUiState.UpToDate -> CardHeader(Icons.Filled.CheckCircle, "Você está na versão mais recente", "Instalada: ${BuildConfig.VERSION_NAME}", Ok)
            UpdateUiState.Failed -> CardHeader(Icons.Filled.Warning, version, "Não foi possível verificar. Confira a conexão.", Gold)
            else -> CardHeader(ZIcons.Down, version, "Atualizações pelo GitHub Releases")
        }
        Spacer(Modifier.height(10.dp))
        when (update) {
            UpdateUiState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(14.dp))
                Text("Consultando o GitHub…", fontSize = 14.sp)
            }
            UpdateUiState.UpToDate -> OutlinedButton(onClick = onCheck) { Text("Verificar de novo") }
            UpdateUiState.Failed -> Button(onClick = onCheck) { Text("Tentar de novo") }
            else -> Button(onClick = onCheck) { Text("Verificar atualização") }
        }
    }
}

/** Ícones do Material que não vêm no pacote básico. */
private object AboutIcons {
    private fun icon(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

    val Phone by lazy { icon("Phone", "M17,1.01L7,1C5.9,1 5,1.9 5,3v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3C19,1.9 18.1,1.01 17,1.01zM17,19H7V5h10V19z") }
    val Computer by lazy { icon("Computer", "M20,18c1.1,0 1.99,-0.9 1.99,-2L22,6c0,-1.1 -0.9,-2 -2,-2H4C2.9,4 2,4.9 2,6v10c0,1.1 0.9,2 2,2H0v2h24v-2H20zM4,6h16v10H4V6z") }
    val Code by lazy { icon("Code", "M9.4,16.6L4.8,12l4.6,-4.6L8,6l-6,6l6,6L9.4,16.6zM14.6,16.6l4.6,-4.6l-4.6,-4.6L16,6l6,6l-6,6L14.6,16.6z") }
    val Work by lazy { icon("Work", "M20,6h-4V4c0,-1.11 -0.89,-2 -2,-2h-4C8.89,2 8,2.89 8,4v2H4C2.89,6 2.01,6.89 2.01,8L2,19c0,1.11 0.89,2 2,2h16c1.11,0 2,-0.89 2,-2V8C22,6.89 21.11,6 20,6zM14,6h-4V4h4V6z") }
    val Web by lazy { icon("Web", "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM18.92,8h-2.95c-0.32,-1.25 -0.78,-2.45 -1.38,-3.56C16.43,5.07 17.96,6.35 18.92,8zM12,4.04c0.83,1.2 1.48,2.53 1.91,3.96h-3.82C10.52,6.57 11.17,5.24 12,4.04zM4.26,14C4.1,13.36 4,12.69 4,12s0.1,-1.36 0.26,-2h3.38C7.56,10.66 7.5,11.32 7.5,12s0.06,1.34 0.14,2H4.26zM5.08,16h2.95c0.32,1.25 0.78,2.45 1.38,3.56C7.57,18.93 6.04,17.66 5.08,16zM8.03,8H5.08c0.96,-1.66 2.49,-2.93 4.33,-3.56C8.81,5.55 8.35,6.75 8.03,8zM12,19.96c-0.83,-1.2 -1.48,-2.53 -1.91,-3.96h3.82C13.48,17.43 12.83,18.76 12,19.96zM14.34,14H9.66C9.57,13.34 9.5,12.68 9.5,12s0.07,-1.35 0.16,-2h4.68c0.09,0.65 0.16,1.32 0.16,2S14.43,13.34 14.34,14zM14.59,19.56c0.6,-1.11 1.06,-2.31 1.38,-3.56h2.95C17.96,17.65 16.43,18.93 14.59,19.56zM16.36,14c0.08,-0.66 0.14,-1.32 0.14,-2s-0.06,-1.34 -0.14,-2h3.38C19.9,10.64 20,11.31 20,12s-0.1,1.36 -0.26,2H16.36z") }
}

/** Baixa, confere e instala a nova versão sem sair do app. O download continua fora desta tela. */
@Composable
private fun UpdatePanel(release: ReleaseInfo) {
    val app = LocalContext.current.zeus
    val uri = LocalUriHandler.current
    val installer = app.updateInstaller
    val downloads = app.updateDownloads
    val version = release.version.toString()
    val current by downloads.state.collectAsState()
    // Estado de outra versão (ex.: download antigo) não vale para esta release.
    val state = current.takeIf {
        when (it) {
            UpdateDownloads.State.Idle -> true
            is UpdateDownloads.State.Downloading -> it.version == version
            is UpdateDownloads.State.Verifying -> it.version == version
            is UpdateDownloads.State.Ready -> it.version == version
            is UpdateDownloads.State.Failed -> it.version == version
        }
    } ?: UpdateDownloads.State.Idle
    var canInstall by remember { mutableStateOf(installer.canInstall()) }
    val scope = rememberCoroutineScope()

    // Volta das configurações (ou do segundo plano): confere a permissão de novo.
    LifecycleResumeEffect(Unit) {
        canInstall = installer.canInstall()
        onPauseOrDispose { }
    }

    // Download concluído e conferido: abre o instalador uma vez.
    LaunchedEffect(state, canInstall) {
        val ready = state as? UpdateDownloads.State.Ready ?: return@LaunchedEffect
        if (canInstall && downloads.autoInstalled != ready.version) {
            downloads.autoInstalled = ready.version
            runCatching { app.installUpdate(ready.apk) }
        }
    }

    val muted = Ink.copy(alpha = 0.7f)
    val goldButton = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF1A1300))
    Surface(shape = RoundedCornerShape(20.dp), color = Color.White, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Star, contentDescription = null, tint = Color(0xFF1E6FD9))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Versão $version disponível", fontWeight = FontWeight.SemiBold, color = Ink)
                    val size = release.apkSize.takeIf { it > 0 }?.let { " · " + String.format(Locale.forLanguageTag("pt-BR"), "%.1f MB", it / 1_048_576f) }.orEmpty()
                    Text("Baixe e instale sem sair do app$size", fontSize = 12.sp, color = muted)
                }
            }

            when (val s = state) {
                UpdateDownloads.State.Idle -> Button(
                    onClick = { downloads.start(release) },
                    enabled = release.apkUrl != null,
                    colors = goldButton,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(ZIcons.Down, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Baixar e instalar")
                }
                is UpdateDownloads.State.Downloading, is UpdateDownloads.State.Verifying -> {
                    val progress = (s as? UpdateDownloads.State.Downloading)?.progress
                    Text(
                        when {
                            s is UpdateDownloads.State.Verifying -> "Conferindo o arquivo…"
                            progress != null -> "Baixando a atualização… ${(progress * 100).toInt()}%"
                            else -> "Baixando a atualização…"
                        },
                        color = Ink, fontSize = 14.sp,
                    )
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF1E6FD9))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF1E6FD9))
                    }
                    Text(
                        "Pode sair desta tela ou usar outro app: o download continua, com o progresso na barra de notificações.",
                        fontSize = 12.sp, color = muted,
                    )
                    if (s is UpdateDownloads.State.Downloading) {
                        TextButton(onClick = downloads::cancel) { Text("Cancelar") }
                    }
                }
                is UpdateDownloads.State.Ready -> if (!canInstall) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.Lock, contentDescription = null, Modifier.size(20.dp), tint = Color(0xFF1E6FD9))
                        Spacer(Modifier.width(10.dp))
                        Text("Para instalar, permita que o Zeus instale apps. Isso só é pedido uma vez.", color = Ink, fontSize = 14.sp)
                    }
                    Button(onClick = installer::openInstallPermission, colors = goldButton, modifier = Modifier.fillMaxWidth()) {
                        Text("Permitir instalação")
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, Modifier.size(18.dp), tint = Color(0xFF16A34A))
                        Spacer(Modifier.width(8.dp))
                        Text("Arquivo conferido (SHA-256 e assinatura)", fontWeight = FontWeight.Medium, color = Ink, fontSize = 13.sp)
                    }
                    Text(
                        "Confirme a instalação na tela do Android. Configurações e aparelhos confiáveis são mantidos; " +
                            "transferências em andamento são pausadas e continuam de onde pararam depois da atualização.",
                        fontSize = 13.sp, color = muted,
                    )
                    Button(onClick = { scope.launch { runCatching { app.installUpdate(s.apk) } } }, colors = goldButton, modifier = Modifier.fillMaxWidth()) {
                        Text("Instalar agora")
                    }
                }
                is UpdateDownloads.State.Failed -> {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.Warning, contentDescription = null, Modifier.size(18.dp), tint = Color(0xFFDC2626))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when (s.reason) {
                                UpdateInstaller.Reason.CHECKSUM -> "O arquivo baixado veio corrompido (o SHA-256 não confere) e foi descartado."
                                UpdateInstaller.Reason.WRONG_PACKAGE -> "O arquivo baixado não é uma atualização válida do Zeus."
                                UpdateInstaller.Reason.SIGNATURE -> "A atualização não tem a mesma assinatura do app instalado e foi descartada."
                                UpdateInstaller.Reason.NOT_NEWER -> "Você já está com esta versão ou uma mais nova."
                                UpdateInstaller.Reason.NETWORK, UpdateInstaller.Reason.NO_APK -> "Não foi possível baixar a atualização. Verifique a conexão e tente de novo."
                            },
                            color = Color(0xFFDC2626), fontSize = 14.sp,
                        )
                    }
                    Button(onClick = { downloads.start(release) }, colors = goldButton, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Tentar de novo")
                    }
                }
            }
            TextButton(onClick = { uri.openUri(release.pageUrl) }) {
                Text("Ver no GitHub", color = muted)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, Modifier.size(16.dp), tint = muted)
            }
        }
    }
}

// ---------------------------------------------------------------------------- novidades

@Composable
private fun ChangelogCard() {
    val uri = LocalUriHandler.current
    val current = BuildConfig.VERSION_NAME.substringBefore('-')
    // Cada versão abre e fecha ao tocar; só a atual começa aberta. As antigas ficam escondidas.
    var expanded by rememberSaveable { mutableStateOf(setOf(current)) }
    var showOlder by rememberSaveable { mutableStateOf(false) }
    val visible = if (showOlder) CHANGELOG else CHANGELOG.take(RECENT_VERSIONS)
    AboutCard {
        CardTitle(Icons.Filled.Star, "Novidades")
        Spacer(Modifier.height(8.dp))
        visible.forEach { entry ->
            val open = entry.version in expanded
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = if (open) expanded - entry.version else expanded + entry.version }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.clip(CircleShape).background(BrandGradient).padding(horizontal = 10.dp, vertical = 3.dp)) {
                    Text("v${entry.version}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
                Text(entry.date, fontFamily = Mono, fontSize = 12.sp, color = Muted)
                if (entry.version == current) {
                    Spacer(Modifier.width(8.dp))
                    Text("atual", color = Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.weight(1f))
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (open) "Ocultar novidades" else "Mostrar novidades",
                    tint = Muted,
                )
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    entry.notes.forEach { note ->
                        Row(Modifier.padding(vertical = 2.dp)) {
                            Text("•", color = Gold, modifier = Modifier.width(16.dp))
                            Text(note, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
        if (CHANGELOG.size > RECENT_VERSIONS) {
            TextButton(onClick = { showOlder = !showOlder }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showOlder) "Ocultar versões anteriores" else "Mostrar versões anteriores (${CHANGELOG.size - RECENT_VERSIONS})")
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { uri.openUri(RELEASES_URL) }, modifier = Modifier.fillMaxWidth()) {
            Text("Ver todas as versões")
        }
    }
}

// ---------------------------------------------------------------------------- privacidade

@Composable
private fun PrivacyCard() {
    AboutCard {
        CardTitle(Icons.Filled.Lock, "Privacidade")
        Spacer(Modifier.height(12.dp))
        Text(
            "Arquivos e acesso remoto vão direto entre os seus aparelhos: pela rede local ou, fora de casa, pelo Tailscale (sempre criptografado de ponta a ponta). O Zeus não tem servidor nem nuvem, e o microfone do celular só é usado enquanto o botão Microfone está ligado no acesso remoto. " +
                "O próprio Zeus só usa a internet para verificar e baixar atualizações no GitHub. " +
                "Só aceite envios de aparelhos que você conhece e use uma senha forte no acesso remoto.",
            fontSize = 14.sp, color = Muted,
        )
    }
}

@Composable
private fun CardTitle(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Indigo)
        Spacer(Modifier.width(10.dp))
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}
