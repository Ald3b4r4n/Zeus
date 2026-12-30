package zeus.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import zeus.desktop.PowerShell.quote
import zeus.desktop.remote.Startup
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * "Enviar com Zeus" no botão direito do Explorador, para o usuário atual. A DLL (desktop/winshell)
 * entra pelo registro, sem pedir nada; no Windows 11 esse caminho só leva a "Mostrar mais opções".
 * Para o menu principal, o Windows exige um pacote assinado por alguém em quem o PC confie, e
 * autorizar o certificado do Zeus pede administrador uma vez.
 */
class ExplorerMenu(private val settings: DesktopSettings) {
    enum class Place { OFF, MORE_OPTIONS, MAIN }

    private val _place = MutableStateFlow<Place?>(null)
    /** Onde o item está. Null = ainda verificando, ou o Zeus não está instalado. */
    val place: StateFlow<Place?> = _place.asStateFlow()

    /** Ao abrir o Zeus: confere o registro e o atualiza se o Zeus mudou de versão ou de pasta. */
    fun sync() {
        if (!Startup.available) return
        if (settings.explorerMenu) runCatching(::register).onFailure { _place.value = Place.OFF } else _place.value = Place.OFF
    }

    /** Liga o item no melhor lugar possível. Demora e pode pedir administrador. Null = deu certo. */
    @Synchronized
    fun turnOn(): String? = try {
        settings.explorerMenu = true
        val files = register()
        if (_place.value == Place.MORE_OPTIONS) {
            trust(files)
            addPackage(files)
            register()
        }
        null
    } catch (e: Exception) {
        e.message ?: e.toString()
    }

    @Synchronized
    fun turnOff(): String? = try {
        if (packaged()) powershell(REMOVE_PACKAGE)
        removeClassic()
        settings.explorerMenu = false
        _place.value = Place.OFF
        null
    } catch (e: Exception) {
        e.message ?: e.toString()
    }

    @Synchronized
    private fun register(): Path {
        val exe = Startup.exe() ?: throw IOException("Disponível só no Zeus instalado")
        Advapi32Util.registryCreateKey(HKEY_CURRENT_USER, APP_KEY)
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, APP_KEY, "App", exe)
        val files = extract()
        // Se o pacote novo não entrar (certificado trocado, por exemplo), o item fica em "Mostrar mais opções".
        if (packaged() && settings.explorerPackage != files.fileName.toString()) runCatching { addPackage(files) }
        val packaged = packaged()
        if (packaged) removeClassic() else addClassic(files)
        _place.value = if (packaged || !WINDOWS_11) Place.MAIN else Place.MORE_OPTIONS
        return files
    }

    /**
     * Copia a DLL e o pacote para uma pasta própria, com o nome tirado do conteúdo. Fora da pasta do
     * Zeus, o Explorador não prende arquivos que o instalador precisa trocar.
     */
    private fun extract(): Path {
        val contents = FILES.associateWith { name ->
            ExplorerMenu::class.java.getResourceAsStream("/explorer/$name")?.use { it.readBytes() } ?: throw IOException("Arquivo do menu ausente: $name")
        }
        val sha = MessageDigest.getInstance("SHA-256").apply { contents.values.forEach(::update) }.digest()
        val base = settings.file.resolveSibling("menu")
        val dir = Files.createDirectories(base.resolve(hex(sha).take(12)))
        for ((name, bytes) in contents) {
            val file = dir.resolve(name)
            if (!Files.exists(file) || !Files.readAllBytes(file).contentEquals(bytes)) Files.write(file, bytes)
        }
        // Uma versão antiga ainda aberta no Explorador sai na próxima vez.
        base.toFile().listFiles()?.filter { it != dir.toFile() }?.forEach(File::deleteRecursively)
        return dir
    }

    // ------------------------------------------------------------------ registro

    private fun addClassic(files: Path) {
        val server = "$CLASS_KEY\\InprocServer32"
        Advapi32Util.registryCreateKey(HKEY_CURRENT_USER, server)
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, server, "", files.resolve(DLL).toString())
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, server, "ThreadingModel", "Apartment")
        for (key in VERB_KEYS) {
            Advapi32Util.registryCreateKey(HKEY_CURRENT_USER, key)
            Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, key, "ExplorerCommandHandler", CLSID)
        }
    }

    private fun removeClassic() {
        for (key in VERB_KEYS + "$CLASS_KEY\\InprocServer32" + CLASS_KEY) {
            if (Advapi32Util.registryKeyExists(HKEY_CURRENT_USER, key)) Advapi32Util.registryDeleteKey(HKEY_CURRENT_USER, key)
        }
    }

    // ------------------------------------------------------------------ pacote do Windows 11

    private fun packaged(): Boolean =
        WINDOWS_11 && Advapi32Util.registryKeyExists(HKEY_CURRENT_USER, PACKAGES_KEY) &&
            Advapi32Util.registryGetKeys(HKEY_CURRENT_USER, PACKAGES_KEY).any { it.startsWith("${PACKAGE}_") }

    /** Põe o certificado em "Pessoas confiáveis" do PC, que vale só para pacotes de aplicativo. */
    private fun trust(files: Path) {
        val certificate = files.resolve(CERTIFICATE)
        val thumbprint = hex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(certificate))).uppercase()
        fun trusted() = Advapi32Util.registryKeyExists(HKEY_LOCAL_MACHINE, "$TRUSTED_KEY\\$thumbprint")
        if (trusted()) return
        val code = PowerShell.elevate("certutil.exe", "-f -addstore TrustedPeople \"$certificate\"")
        if (code == PowerShell.DENIED) throw IOException("O Windows não recebeu a permissão de administrador")
        if (!trusted()) throw IOException("O Windows não aceitou o certificado do Zeus (código $code)")
    }

    /** Remove antes de adicionar: o Windows não troca a pasta de um pacote já registrado. */
    private fun addPackage(files: Path) {
        powershell("$REMOVE_PACKAGE; Add-AppxPackage -Path ${quote(files.resolve(MSIX))} -ExternalLocation ${quote(files)}")
        if (!packaged()) throw IOException("O Windows não registrou o menu")
        settings.explorerPackage = files.fileName.toString()
    }

    private fun powershell(script: String) {
        val result = PowerShell.run("\$ErrorActionPreference = 'Stop'; try { $script } catch { \$_.Exception.Message; exit 1 }")
        if (result.code != 0) throw IOException(result.output.lineSequence().firstOrNull { it.isNotBlank() } ?: "O Windows recusou o pedido")
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    companion object {
        val WINDOWS_11 = System.getProperty("os.name") == "Windows 11"

        /** O mesmo de ZeusShell.cpp e AppxManifest.xml. */
        private const val CLSID = "{3B9D2FCC-4EEB-4B1A-B3C9-FB74AEBB0C19}"
        private const val PACKAGE = "Zeus.ExplorerMenu"
        private const val DLL = "ZeusShell.dll"
        private const val MSIX = "ZeusMenu.msix"
        private const val CERTIFICATE = "zeus.cer"
        private val FILES = listOf(DLL, MSIX, CERTIFICATE)

        private const val APP_KEY = "Software\\Zeus"
        private const val CLASS_KEY = "Software\\Classes\\CLSID\\$CLSID"
        private val VERB_KEYS = listOf("Software\\Classes\\*\\shell\\ZeusSend", "Software\\Classes\\Directory\\shell\\ZeusSend")
        private const val PACKAGES_KEY = "Software\\Classes\\Local Settings\\Software\\Microsoft\\Windows\\CurrentVersion\\AppModel\\Repository\\Packages"
        private const val TRUSTED_KEY = "SOFTWARE\\Microsoft\\SystemCertificates\\TrustedPeople\\Certificates"
        private const val REMOVE_PACKAGE = "Get-AppxPackage -Name $PACKAGE | Remove-AppxPackage"
    }
}
