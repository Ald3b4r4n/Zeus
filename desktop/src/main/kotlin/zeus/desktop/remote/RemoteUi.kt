package zeus.desktop.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import zeus.core.remote.RemoteCredentials
import zeus.desktop.Bad
import zeus.desktop.DesktopSettings
import zeus.desktop.Gold
import zeus.desktop.Muted
import zeus.desktop.Ok
import zeus.desktop.openUrl
import zeus.desktop.service.AgentState
import zeus.desktop.service.LoginService
import zeus.desktop.service.LoginServiceSetup

/** Faixa vermelha enquanto alguém acessa este PC, com botão para encerrar. */
@Composable
fun RemoteSessionBanner(hub: RemoteHub) {
    val sessions by hub.server.sessions.collectAsState()
    if (sessions.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().background(Bad.copy(alpha = 0.18f)).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(10.dp).clip(CircleShape).background(Bad))
        Spacer(Modifier.width(12.dp))
        Text(
            sessions.joinToString(" e ") { it.name } + if (sessions.size == 1) " está acessando este PC" else " estão acessando este PC",
            modifier = Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Medium,
        )
        Button(onClick = { hub.server.endAll() }) { Text("Encerrar acesso") }
    }
}

/** Configuração do acesso a este PC: ligar, senha, iniciar com o Windows, Tailscale e registro. */
@Composable
fun RemoteHostDialog(hub: RemoteHub, settings: DesktopSettings, onClose: () -> Unit) {
    val version by settings.version.collectAsState()
    val sessions by hub.server.sessions.collectAsState()
    val ts by hub.tailscale.collectAsState()
    var editingPassword by remember { mutableStateOf(false) }
    var pw1 by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var startup by remember { mutableStateOf(Startup.isEnabled()) }
    val hasPassword = remember(version) { settings.remoteCredentials != null }
    val enabled = remember(version) { settings.remoteEnabled }

    var micReady by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(Unit) { hub.refreshTailscale() }
    LaunchedEffect(Unit) { micReady = withContext(Dispatchers.IO) { MicBridge.installed } }
    var padReady by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { padReady = withContext(Dispatchers.IO) { GamepadBridge.installed } }

    LaunchedEffect(saving) {
        if (!saving) return@LaunchedEffect
        withContext(Dispatchers.Default) { hub.setPassword(pw1) }
        settings.remoteEnabled = true
        pw1 = ""; pw2 = ""
        editingPassword = false
        saving = false
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ScreenShare, null, tint = Gold)
                Spacer(Modifier.width(10.dp))
                Text("Acesso remoto")
            }
        },
        text = {
            Column(Modifier.width(520.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Acessar este PC de outro aparelho", fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Permitir acesso a este PC")
                        Text(
                            if (enabled && hasPassword) "Ligado. Quem souber a senha vê a tela e controla mouse e teclado." else "Desligado. Ninguém consegue acessar este PC.",
                            color = Muted, fontSize = 12.sp,
                        )
                    }
                    Switch(checked = enabled && hasPassword, onCheckedChange = { on ->
                        if (on && !hasPassword) editingPassword = true else settings.remoteEnabled = on
                        if (!on) hub.server.disconnectAll()
                    })
                }

                if (editingPassword || !hasPassword) {
                    Text(if (hasPassword) "Nova senha de acesso" else "Crie a senha de acesso (mínimo ${RemoteCredentials.MIN_PASSWORD} caracteres)", fontWeight = FontWeight.Medium)
                    OutlinedTextField(pw1, { pw1 = it; error = null }, singleLine = true, label = { Text("Senha") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pw2, { pw2 = it; error = null }, singleLine = true, label = { Text("Repita a senha") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    error?.let { Text(it, color = Bad, fontSize = 12.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !saving, onClick = {
                            error = when {
                                pw1.length < RemoteCredentials.MIN_PASSWORD -> "Use pelo menos ${RemoteCredentials.MIN_PASSWORD} caracteres"
                                pw1 != pw2 -> "As senhas não são iguais"
                                else -> null
                            }
                            if (error == null) saving = true
                        }) { Text(if (saving) "Salvando…" else "Salvar senha") }
                        if (hasPassword) TextButton(onClick = { editingPassword = false; pw1 = ""; pw2 = "" }) { Text("Cancelar") }
                    }
                    Text("A senha não fica guardada: o Zeus guarda só um verificador dela. Se trocar, os aparelhos que já entraram pedem a nova.", color = Muted, fontSize = 12.sp)
                } else {
                    OutlinedButton(onClick = { editingPassword = true }) { Text("Trocar senha") }
                }

                if (Startup.available) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Iniciar o Zeus com o Windows")
                            Text("Abre minimizado na bandeja, pronto para ser acessado.", color = Muted, fontSize = 12.sp)
                        }
                        Switch(checked = startup, onCheckedChange = { if (Startup.set(it)) startup = it })
                    }
                    LoginAccess(hub, ready = enabled && hasPassword, onChange = { startup = Startup.isEnabled() })
                }

                HorizontalDivider()
                Text("Microfone do celular", fontWeight = FontWeight.SemiBold)
                when (micReady) {
                    null -> Text("Verificando…", color = Muted, fontSize = 13.sp)
                    true -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(8.dp).clip(CircleShape).background(Ok))
                        Spacer(Modifier.width(8.dp))
                        Text("Pronto. No acesso pelo celular, toque em 🎤 Microfone e fale: os programas deste PC ouvem o celular.", fontSize = 13.sp)
                    }
                    false -> {
                        Text("Para falar no celular e os programas deste PC ouvirem, instale o microfone virtual VB-CABLE (gratuito, da VB-Audio) e reinicie o PC.", fontSize = 13.sp)
                        OutlinedButton(onClick = { openUrl(MicBridge.INSTALL_URL) }) { Text("Baixar o VB-CABLE") }
                    }
                }

                HorizontalDivider()
                Text("Gamepad do celular", fontWeight = FontWeight.SemiBold)
                when (padReady) {
                    null -> Text("Verificando…", color = Muted, fontSize = 13.sp)
                    true -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(8.dp).clip(CircleShape).background(Ok))
                        Spacer(Modifier.width(8.dp))
                        Text("Pronto. No acesso pelo celular, toque em 🎮 Gamepad: os jogos deste PC veem um controle de Xbox.", fontSize = 13.sp)
                    }
                    false -> {
                        Text("Para usar o celular como controle de Xbox, instale o driver ViGEmBus (gratuito, de código aberto).", fontSize = 13.sp)
                        OutlinedButton(onClick = { openUrl(GamepadBridge.INSTALL_URL) }) { Text("Baixar o ViGEmBus") }
                    }
                }

                HorizontalDivider()
                Text("Fora de casa (Tailscale)", fontWeight = FontWeight.SemiBold)
                val t = ts
                when {
                    t == null -> Text("Verificando…", color = Muted, fontSize = 13.sp)
                    !t.installed -> {
                        Text("Para acessar este PC de qualquer rede (inclusive 4G/5G), instale o Tailscale neste PC e no outro aparelho e entre com a mesma conta. É gratuito para uso pessoal.", fontSize = 13.sp)
                        OutlinedButton(onClick = { openUrl("https://tailscale.com/download") }) { Text("Baixar o Tailscale") }
                    }
                    !t.running -> Text("O Tailscale está instalado, mas desconectado. Abra o Tailscale e conecte.", color = Gold, fontSize = 13.sp)
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.size(8.dp).clip(CircleShape).background(Ok))
                            Spacer(Modifier.width(8.dp))
                            Text("Conectado como ${t.selfName ?: "este PC"} · ${t.selfIp ?: "?"}", fontSize = 13.sp)
                        }
                        val online = t.peers.filter { it.online }
                        Text(
                            if (online.isEmpty()) "Nenhum outro aparelho seu online no Tailscale agora."
                            else "Online: " + online.joinToString(", ") { it.name } + ". Com o Zeus aberto neles, aparecem na lista de aparelhos.",
                            color = Muted, fontSize = 12.sp,
                        )
                    }
                }

                if (sessions.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Acessando agora", fontWeight = FontWeight.SemiBold)
                    sessions.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${s.name} · ${s.address}", modifier = Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(onClick = { hub.server.disconnect(s.sessionId) }) { Text("Encerrar", color = Bad) }
                        }
                    }
                }

                val log = remember(version) { settings.remoteLog.take(10) }
                if (log.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Últimos acessos", fontWeight = FontWeight.SemiBold)
                    log.forEach { Text(it, color = Muted, fontSize = 12.sp) }
                }
                HorizontalDivider()
                Text(
                    "Limites: programas abertos como administrador não recebem o mouse e o teclado. A tela de bloqueio e as janelas de permissão (UAC) só aparecem com o \"Acesso antes do login\" ligado. PC suspenso ou desligado não responde.",
                    color = Muted, fontSize = 12.sp,
                )
            }
        },
        confirmButton = { Button(onClick = onClose) { Text("Fechar") } },
    )
}

/** Liga e desliga o serviço que atende antes de alguém entrar no Windows, e mostra como ele está. */
@Composable
private fun LoginAccess(hub: RemoteHub, ready: Boolean, onChange: () -> Unit) {
    var installed by remember { mutableStateOf(LoginService.installed()) }
    var agent by remember { mutableStateOf(hub.link.state) }
    var unattended by remember { mutableStateOf<Boolean?>(null) }
    var request by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            installed = withContext(Dispatchers.IO) { LoginService.installed() }
            agent = hub.link.state
            delay(1_000)
        }
    }
    LaunchedEffect(installed != null) { unattended = withContext(Dispatchers.IO) { Tailscale.unattended() } }
    LaunchedEffect(request) {
        val on = request ?: return@LaunchedEffect
        error = withContext(Dispatchers.IO) { hub.setLoginAccess(on) }
        installed = LoginService.installed()
        onChange()
        delay(3_000) // o serviço acabou de abrir: espera ele responder antes de mostrar a situação
        agent = hub.link.state
        request = null
    }

    val current = installed
    val busy = request != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Acesso antes do login")
            Text(
                "Este PC aceita acesso assim que liga, e você digita a senha ou o PIN do Windows pelo Zeus. Vale também para a tela de bloqueio, para as janelas de administrador (UAC) e com o Zeus fechado.",
                color = Muted, fontSize = 12.sp,
            )
        }
        Switch(checked = if (busy) request == true else current != null, enabled = !busy && (ready || current != null), onCheckedChange = { request = it })
    }
    val problem = when {
        current == null -> null
        LoginServiceSetup.outdated(current) -> "O serviço é de outra versão do Zeus."
        agent == AgentState.STALE -> "A senha de acesso mudou. Atualize para ela valer também antes do login."
        agent == null -> "O serviço não está respondendo."
        else -> null
    }
    when {
        busy -> Text("Confirme a permissão de administrador na tela deste PC…", color = Gold, fontSize = 13.sp)
        current == null -> Text(if (ready) "Para ligar, o Windows pede permissão de administrador na tela deste PC." else "Antes, permita o acesso a este PC.", color = Muted, fontSize = 12.sp)
        problem != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(problem, color = Gold, fontSize = 13.sp, modifier = Modifier.weight(1f))
            OutlinedButton(enabled = ready, onClick = { request = true }) { Text("Atualizar") }
        }
        agent == AgentState.DISABLED -> Text("Parado: o acesso a este PC está desligado.", color = Muted, fontSize = 13.sp)
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(8.dp).clip(CircleShape).background(Ok))
            Spacer(Modifier.width(8.dp))
            Text("Pronto para atender antes do login.", fontSize = 13.sp)
        }
    }
    if (current != null && unattended == false) {
        Text("Para funcionar também fora de casa, ligue \"Run unattended\" nas preferências do Tailscale deste PC.", color = Gold, fontSize = 12.sp)
    }
    error?.let { Text(it, color = Bad, fontSize = 12.sp) }
}

/** Pede a senha antes da primeira conexão a um PC. */
@Composable
fun RemotePasswordDialog(name: String, onConnect: (String) -> Unit, onCancel: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Acessar $name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Digite a senha de acesso remoto definida no Zeus de $name.", fontSize = 13.sp)
                OutlinedTextField(
                    pw, { pw = it }, singleLine = true, label = { Text("Senha") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (pw.isNotEmpty()) onConnect(pw) }),
                    modifier = Modifier.width(360.dp),
                )
                Text("Depois da primeira vez, este PC lembra o acesso (até a senha ser trocada).", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = { Button(onClick = { onConnect(pw) }, enabled = pw.isNotEmpty()) { Text("Conectar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } },
    )
}
