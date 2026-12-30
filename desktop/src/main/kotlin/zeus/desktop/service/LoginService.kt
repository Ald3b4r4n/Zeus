package zeus.desktop.service

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import zeus.core.Protocol
import zeus.core.remote.RemoteAccessEvent
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties

/**
 * "Acesso antes do login": um serviço do Windows que atende o acesso remoto sem ninguém ter entrado
 * no PC e alcança as telas que o Windows esconde dos programas (login, bloqueio e UAC).
 *
 * São três processos:
 * - [ZeusService] roda como SYSTEM na sessão 0, que não tem tela. Só mantém o agente no ar.
 * - [ZeusAgent] roda como SYSTEM na sessão que está na tela do PC. Captura, digita e atende a rede.
 * - O app do Zeus, da conta do usuário. Enquanto está aberto é ele quem atende, e repassa ao agente
 *   ([AgentLink]) só quem chega com uma tela protegida na frente.
 *
 * O serviço roda de uma cópia em Arquivos de Programas: a pasta do app pode ser alterada sem
 * permissão de administrador, e o que estivesse nela viraria SYSTEM.
 */
object LoginService {
    const val NAME = "ZeusService"
    const val DISPLAY_NAME = "Zeus - acesso antes do login"
    const val PORT = Protocol.TCP_PORT + 3 // 52528, somente loopback
    /** Aumentar quando o serviço já instalado precisar ser trocado para funcionar com o app novo. */
    const val REVISION = 1

    const val SERVICE_EXE = "ZeusService.exe"
    const val AGENT_EXE = "ZeusAgent.exe"
    private const val KEY = "SYSTEM\\CurrentControlSet\\Services\\$NAME"
    const val PARAMETERS = "$KEY\\Parameters"
    const val REGISTRY_KEY = KEY

    /** O que está instalado, lido do registro (não precisa de administrador). */
    class Installed(val revision: Int, val app: String)

    fun installed(): Installed? = runCatching {
        Installed(
            Advapi32Util.registryGetIntValue(WinReg.HKEY_LOCAL_MACHINE, PARAMETERS, "Revision"),
            Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, PARAMETERS, "App"),
        )
    }.getOrNull()
}

/** Pastas do serviço. */
class ServiceFiles(val root: Path) {
    val app: Path = root.resolve("app")
    val runtime: Path = root.resolve("runtime")
    /** Só SYSTEM e administradores leem: aqui fica o verificador da senha. */
    val data: Path = root.resolve("data")
    val temp: Path = data.resolve("tmp")
    val profile: Path = data.resolve("host.properties")
    val pendingLog: Path = data.resolve("pending.log")
    val logs: Path = root.resolve("logs")
    /** Resultado da última instalação ou remoção, para o app explicar uma falha. */
    val setupLog: Path = logs.resolve("setup.log")

    companion object {
        /** A pasta do próprio serviço ou agente: o executável fica na raiz dela. */
        fun ofThisProcess(): ServiceFiles =
            ServiceFiles(Paths.get(ProcessHandle.current().info().command().orElseThrow()).toAbsolutePath().parent)
    }
}

/** O que o agente precisa saber deste PC, gravado na instalação do serviço (com administrador). */
class HostProfile(
    val deviceId: String,
    val deviceName: String,
    /** [zeus.core.remote.RemoteCredentials.encode]. */
    val credentials: String,
    /** settings.properties do app, na conta do usuário. */
    val settings: Path,
    /** Zeus.exe do usuário: sem ele por um tempo, o Zeus foi desinstalado e o agente para de atender. */
    val app: Path,
) {
    fun save(file: Path) {
        val p = Properties()
        p["deviceId"] = deviceId
        p["deviceName"] = deviceName
        p["credentials"] = credentials
        p["settings"] = settings.toString()
        p["app"] = app.toString()
        Files.newOutputStream(file).use { p.store(it, "Zeus") }
    }

    companion object {
        fun load(file: Path): HostProfile {
            val p = Properties()
            Files.newInputStream(file).use { p.load(it) }
            fun get(key: String) = p.getProperty(key)?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Falta \"$key\" em $file")
            return HostProfile(get("deviceId"), get("deviceName"), get("credentials"), Paths.get(get("settings")), Paths.get(get("app")))
        }
    }
}

/** Como o agente está em relação ao que o usuário configurou no app. */
enum class AgentState {
    READY,
    /** A senha mudou no app depois que o serviço foi instalado. */
    STALE,
    /** O usuário desligou o acesso remoto (ou desinstalou o Zeus). */
    DISABLED,
}

/**
 * Acompanha o settings.properties do usuário. Ele só consegue *restringir* o agente: qualquer programa
 * da conta pode alterar esse arquivo, então uma senha nova só vale depois de passar pela instalação.
 */
internal class SettingsWatch(private val profile: HostProfile, private val now: () -> Long = System::currentTimeMillis) {
    var state = AgentState.DISABLED
        private set
    var deviceName = profile.deviceName
        private set
    private var seen = 0L
    private var appMissingSince = 0L

    fun poll(): AgentState {
        val attrs = runCatching { Files.readAttributes(profile.settings, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
        val modified = attrs?.lastModifiedTime()?.toMillis() ?: 0L
        when {
            attrs == null || !attrs.isRegularFile || attrs.size() > MAX_SIZE -> { state = AgentState.DISABLED; seen = 0L }
            // Recém-gravado pode estar pela metade: espera assentar.
            modified != seen && now() - modified !in 0 until SETTLE_MS -> read(modified)
        }
        return if (appGone()) AgentState.DISABLED else state
    }

    private fun read(modified: Long) {
        val p = Properties()
        if (runCatching { Files.newInputStream(profile.settings).use { p.load(it) } }.isFailure) return
        if (p.getProperty("deviceId").isNullOrBlank()) return // gravação interrompida: vale o que já se sabia
        seen = modified
        state = when {
            p.getProperty("remoteEnabled") != "true" -> AgentState.DISABLED
            p.getProperty("remoteCredentials") != profile.credentials -> AgentState.STALE
            else -> AgentState.READY
        }
        deviceName = p.getProperty("deviceName")?.trim()?.take(80)?.takeIf { it.isNotEmpty() } ?: profile.deviceName
    }

    /** Uma atualização do Zeus também tira o Zeus.exe do lugar por um instante. */
    private fun appGone(): Boolean {
        if (Files.exists(profile.app)) { appMissingSince = 0L; return false }
        if (appMissingSince == 0L) appMissingSince = now()
        return now() - appMissingSince > APP_GONE_MS
    }

    private companion object {
        const val SETTLE_MS = 500L
        const val MAX_SIZE = 1L shl 20
        const val APP_GONE_MS = 10 * 60_000L
    }
}

/** Linha do registro de acessos. [place] diz por onde foi, quando não é pelo app. */
fun accessLine(e: RemoteAccessEvent, place: String = ""): String {
    val time = SimpleDateFormat("dd/MM HH:mm").format(Date(e.time))
    return when (e) {
        is RemoteAccessEvent.Connected -> "$time · ${e.viewer.name} entrou$place (${e.viewer.address})"
        is RemoteAccessEvent.Disconnected -> "$time · ${e.viewer.name} saiu$place" + (e.reason?.let { " ($it)" } ?: "")
        is RemoteAccessEvent.Refused -> "$time · Recusado$place: ${e.name} (${e.address}) · ${e.reason}"
    }
}

/** Registro de falhas do serviço e do agente, com tamanho limitado. */
internal class ServiceLog(private val file: Path) {
    @Synchronized fun write(line: String) {
        runCatching {
            Files.createDirectories(file.parent)
            if (Files.exists(file) && Files.size(file) > MAX_SIZE) Files.delete(file)
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(Date())
            Files.writeString(file, "$time $line\r\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }
    }

    private companion object { const val MAX_SIZE = 200_000L }
}

/** Funções do Windows usadas pelo serviço que o jna-platform não traz. */
@Suppress("FunctionName")
internal interface Kernel32Session : StdCallLibrary {
    /** Sessão que está na tela do PC. -1 = nenhuma no momento. */
    fun WTSGetActiveConsoleSessionId(): Int

    companion object {
        val I: Kernel32Session = Native.load("kernel32", Kernel32Session::class.java, W32APIOptions.DEFAULT_OPTIONS)
    }
}

@Suppress("FunctionName")
internal interface Advapi32Token : StdCallLibrary {
    fun SetTokenInformation(token: WinNT.HANDLE, infoClass: Int, info: Pointer, length: Int): Boolean

    companion object {
        val I: Advapi32Token = Native.load("advapi32", Advapi32Token::class.java, W32APIOptions.DEFAULT_OPTIONS)
    }
}
