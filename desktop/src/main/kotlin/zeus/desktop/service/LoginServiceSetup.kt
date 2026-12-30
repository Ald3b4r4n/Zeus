package zeus.desktop.service

import com.sun.jna.Native
import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.platform.win32.ShlObj
import com.sun.jna.platform.win32.W32Service
import com.sun.jna.platform.win32.W32ServiceManager
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.Winsvc
import zeus.desktop.remote.Startup
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass

/**
 * Instala, atualiza e remove o serviço. O app pede a elevação ([request]) e abre outro Zeus.exe como
 * administrador, que faz o trabalho ([run]) e sai.
 */
object LoginServiceSetup {
    const val INSTALL = "--service-install"
    const val UNINSTALL = "--service-uninstall"
    private const val RULE = "Zeus (login)"
    private const val UAC_DENIED = 1223
    private const val NOT_ELEVATED = 2

    val files: ServiceFiles by lazy {
        ServiceFiles(
            System.getProperty("zeus.service.dir")?.let { Paths.get(it) }
                ?: Paths.get(Shell32Util.getFolderPath(ShlObj.CSIDL_PROGRAM_FILES), "ZeusService"),
        )
    }

    // ------------------------------------------------------------------ no app

    /** O serviço é de outra versão, ou de outra pasta do Zeus. */
    fun outdated(installed: LoginService.Installed): Boolean =
        installed.revision != LoginService.REVISION || !installed.app.equals(Startup.exe(), ignoreCase = true)

    /** Abre a instalação ([install]) ou a remoção pedindo permissão de administrador. Null = deu certo. */
    fun request(install: Boolean, settings: Path): String? {
        val exe = Startup.exe() ?: return "Disponível só no Zeus instalado"
        val args = if (install) "$INSTALL \"$settings\"" else UNINSTALL
        val script = "try { \$p = Start-Process -FilePath ${quote(exe)} -ArgumentList ${quote(args)} -Verb RunAs -Wait -PassThru -WindowStyle Hidden; exit \$p.ExitCode } catch { exit $UAC_DENIED }"
        val started = System.currentTimeMillis()
        val code = runCatching {
            val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script).redirectErrorStream(true).start()
            p.outputStream.close()
            p.inputStream.readAllBytes()
            if (p.waitFor(5, TimeUnit.MINUTES)) p.exitValue() else -1
        }.getOrElse { return "Não foi possível pedir a permissão: ${it.message}" }
        if (code == UAC_DENIED) return "O Windows não recebeu a permissão de administrador"
        if (code == 0 && (LoginService.installed() != null) == install) return null
        val detail = runCatching {
            files.setupLog.takeIf { Files.getLastModifiedTime(it).toMillis() >= started - 2_000 }?.let { Files.readString(it).trim() }
        }.getOrNull()
        return detail?.takeIf { it.isNotEmpty() && it != "OK" } ?: "O Windows não concluiu (código $code)"
    }

    private fun quote(s: String) = "'${s.replace("'", "''")}'"

    // ------------------------------------------------------------------ como administrador

    /** Trata os argumentos de instalação. Null = o Zeus foi aberto normalmente. */
    fun run(args: Array<String>): Int? {
        val job: () -> Unit = when (args.firstOrNull()) {
            INSTALL -> {
                val settings = Paths.get(args.getOrNull(1) ?: return 1);
                { install(settings) }
            }
            UNINSTALL -> ::uninstall
            else -> return null
        }
        return try {
            job()
            0
        } catch (e: Win32Exception) {
            if (e.errorCode == WinError.ERROR_ACCESS_DENIED) return NOT_ELEVATED
            fail(e)
        } catch (e: Exception) {
            fail(e)
        }
    }

    private fun fail(e: Exception): Int {
        report(e.message?.takeIf { it.isNotBlank() } ?: e.toString())
        ServiceLog(files.logs.resolve("setup-error.log")).write(e.stackTraceToString())
        return 1
    }

    private fun report(text: String) {
        runCatching { Files.createDirectories(files.logs); Files.writeString(files.setupLog, text) }
    }

    private fun install(settings: Path) {
        val exe = Paths.get(Startup.exe() ?: throw IOException("Disponível só no Zeus instalado"))
        val profile = profile(settings, exe)
        W32ServiceManager(Winsvc.SC_MANAGER_ALL_ACCESS).use { manager ->
            manager.find()?.use { stop(it) }
            endProcesses()
            Files.createDirectories(files.logs)
            copyProgram(exe, Paths.get(System.getProperty("java.home")))
            // Fecha a pasta antes de gravar nela o verificador da senha.
            Files.createDirectories(files.temp)
            tool("icacls.exe", files.data.toString(), "/inheritance:r", "/grant:r", "*S-1-5-18:(OI)(CI)F", "*S-1-5-32-544:(OI)(CI)F")
            profile.save(files.profile)
            (manager.find() ?: create(manager)).use { service ->
                configure(service)
                writeRegistry(settings, exe)
                allowInFirewall()
                service.startService()
                service.waitForNonPendingState()
                if (service.queryStatus().dwCurrentState != Winsvc.SERVICE_RUNNING) throw IOException("O serviço não iniciou")
            }
        }
        report("OK")
    }

    private fun uninstall() {
        W32ServiceManager(Winsvc.SC_MANAGER_ALL_ACCESS).use { manager ->
            manager.find()?.use {
                stop(it)
                if (!Advapi32.INSTANCE.DeleteService(it.handle)) throw Win32Exception(Native.getLastError())
            }
        }
        endProcesses()
        runCatching { tool("netsh.exe", "advfirewall", "firewall", "delete", "rule", "name=$RULE") }
        deleteTree(files.root)
    }

    /** Lê do settings do usuário o que o agente precisa. */
    private fun profile(settings: Path, exe: Path): HostProfile {
        val p = Properties()
        Files.newInputStream(settings).use { p.load(it) }
        fun get(key: String) = p.getProperty(key)?.takeIf { it.isNotBlank() }
        return HostProfile(
            deviceId = get("deviceId") ?: throw IOException("O Zeus deste usuário ainda não foi configurado"),
            deviceName = get("deviceName") ?: System.getenv("COMPUTERNAME") ?: "PC",
            credentials = get("remoteCredentials") ?: throw IOException("Crie antes a senha de acesso remoto"),
            settings = settings, app = exe,
        )
    }

    private fun W32ServiceManager.find(): W32Service? = try {
        openService(LoginService.NAME, Winsvc.SERVICE_ALL_ACCESS)
    } catch (e: Win32Exception) {
        if (e.errorCode == WinError.ERROR_SERVICE_DOES_NOT_EXIST) null else throw e
    }

    private fun stop(service: W32Service) {
        if (service.queryStatus().dwCurrentState != Winsvc.SERVICE_STOPPED) runCatching { service.stopService() }
    }

    /** Espera o serviço e o agente saírem da pasta (os arquivos ficam presos enquanto rodam) e força os que sobrarem. */
    private fun endProcesses() {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (running().isNotEmpty() && System.nanoTime() < end) Thread.sleep(200)
        running().forEach { runCatching { tool("taskkill.exe", "/F", "/PID", it.pid().toString()) } }
        repeat(25) { if (running().isEmpty()) return; Thread.sleep(200) }
        throw IOException("O serviço antigo não fechou. Reinicie o PC e tente de novo")
    }

    private fun running(): List<ProcessHandle> =
        ProcessHandle.allProcesses().filter { p -> p.info().command().map { Paths.get(it).startsWith(files.root) }.orElse(false) }.toList()

    private fun create(manager: W32ServiceManager): W32Service {
        val handle = Advapi32.INSTANCE.CreateService(
            manager.handle, LoginService.NAME, LoginService.DISPLAY_NAME, Winsvc.SERVICE_ALL_ACCESS,
            WinNT.SERVICE_WIN32_OWN_PROCESS, WinNT.SERVICE_AUTO_START, WinNT.SERVICE_ERROR_NORMAL,
            "\"${files.root.resolve(LoginService.SERVICE_EXE)}\"", null, null, null, null, null,
        )
        if (handle == null) {
            val error = Native.getLastError()
            if (error == WinError.ERROR_SERVICE_MARKED_FOR_DELETE) throw IOException("O Windows ainda está removendo o serviço antigo. Reinicie o PC e tente de novo")
            throw Win32Exception(error)
        }
        return W32Service(handle)
    }

    private fun configure(service: W32Service) {
        val restart = List(3) { Winsvc.SC_ACTION().apply { type = Winsvc.SC_ACTION_RESTART; delay = 5_000 } }
        service.setFailureActions(restart, 24 * 60 * 60, null, null)
        val description = Winsvc.SERVICE_DESCRIPTION().apply { lpDescription = "Acesso remoto do Zeus na tela de login do Windows." }
        Advapi32.INSTANCE.ChangeServiceConfig2(service.handle, Winsvc.SERVICE_CONFIG_DESCRIPTION, description)
    }

    private fun writeRegistry(settings: Path, exe: Path) {
        val machine = WinReg.HKEY_LOCAL_MACHINE
        val windows = Shell32Util.getFolderPath(ShlObj.CSIDL_WINDOWS)
        val system = Shell32Util.getFolderPath(ShlObj.CSIDL_SYSTEM)
        // Com estas pastas já no PATH, o lançador roda o Java no próprio processo, em vez de abrir um segundo.
        Advapi32Util.registrySetStringArray(
            machine, LoginService.REGISTRY_KEY, "Environment",
            arrayOf("PATH=${files.app};${files.runtime.resolve("bin")};$system;$windows", "TEMP=${files.temp}", "TMP=${files.temp}"),
        )
        Advapi32Util.registryCreateKey(machine, LoginService.PARAMETERS)
        Advapi32Util.registrySetIntValue(machine, LoginService.PARAMETERS, "Revision", LoginService.REVISION)
        Advapi32Util.registrySetStringValue(machine, LoginService.PARAMETERS, "Settings", settings.toString())
        Advapi32Util.registrySetStringValue(machine, LoginService.PARAMETERS, "App", exe.toString())
    }

    private fun allowInFirewall() {
        runCatching { tool("netsh.exe", "advfirewall", "firewall", "delete", "rule", "name=$RULE") }
        tool(
            "netsh.exe", "advfirewall", "firewall", "add", "rule", "name=$RULE", "dir=in", "action=allow",
            "program=${files.root.resolve(LoginService.AGENT_EXE)}", "enable=yes", "profile=any",
        )
    }

    /** Ferramenta do Windows, pelo caminho completo: aqui o PATH do usuário não é confiável. */
    private fun tool(name: String, vararg args: String) {
        val exe = Paths.get(Shell32Util.getFolderPath(ShlObj.CSIDL_SYSTEM), name).toString()
        val p = ProcessBuilder(exe, *args).redirectErrorStream(true).start()
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor() != 0) throw IOException("$name falhou: ${out.takeLast(300)}")
    }

    // ------------------------------------------------------------------ arquivos

    /**
     * Copia de [launcher] só o que o serviço usa: o Java embutido, as bibliotecas sem interface e o
     * executável, que o jpackage liga ao .cfg de mesmo nome.
     */
    internal fun copyProgram(launcher: Path, javaHome: Path) {
        deleteTree(files.runtime)
        deleteTree(files.app)
        copyTree(javaHome, files.runtime)
        Files.createDirectories(files.app)
        val jars = LIBRARIES.map(::jarOf).distinct()
        jars.forEach { Files.copy(it, files.app.resolve(it.fileName), StandardCopyOption.REPLACE_EXISTING) }
        val native = Paths.get(System.getProperty("skiko.library.path") ?: throw IOException("Pasta do motor de imagem desconhecida"))
        SKIKO.forEach { Files.copy(native.resolve(it), files.app.resolve(it), StandardCopyOption.REPLACE_EXISTING) }
        Native::class.java.getResourceAsStream("/com/sun/jna/win32-x86-64/jnidispatch.dll").use {
            Files.copy(it ?: throw IOException("Biblioteca do Windows ausente"), files.app.resolve("jnidispatch.dll"), StandardCopyOption.REPLACE_EXISTING)
        }
        val names = jars.map { it.fileName.toString() }
        for ((exe, main, memory) in listOf(
            Triple(LoginService.SERVICE_EXE, ZeusService::class, listOf("-Xmx64m", "-XX:TieredStopAtLevel=1")),
            Triple(LoginService.AGENT_EXE, ZeusAgent::class, listOf("-Xms16m", "-Xmx384m")),
        )) {
            deleteTree(files.root.resolve(exe)) // também é somente leitura: não dá para copiar por cima
            Files.copy(launcher, files.root.resolve(exe))
            Files.writeString(files.app.resolve(exe.removeSuffix(".exe") + ".cfg"), launcherConfig(main, names, memory))
        }
    }

    private fun launcherConfig(main: KClass<*>, jars: List<String>, memory: List<String>): String {
        val options = memory + listOf(
            "-XX:+UseSerialGC", "-XX:-UsePerfData",
            "-Xrs", // sem isto o Java fecharia sozinho quando alguém sai da conta
            "-Dfile.encoding=UTF-8",
            "-Djna.boot.library.path=\$APPDIR", "-Djna.nounpack=true",
            "-Dskiko.library.path=\$APPDIR",
            "-Djava.io.tmpdir=${files.temp}",
        )
        val lines = listOf("[Application]", "app.mainclass=${main.java.name}") +
            jars.map { "app.classpath=\$APPDIR\\$it" } +
            listOf("", "[JavaOptions]") + options.map { "java-options=$it" }
        return lines.joinToString("\r\n", postfix = "\r\n")
    }

    /** Uma classe de cada biblioteca que o serviço e o agente usam. */
    private val LIBRARIES: List<Class<*>> = listOf(
        ZeusAgent::class.java, zeus.core.ZeusNode::class.java, Unit::class.java, kotlinx.coroutines.CoroutineScope::class.java,
        Native::class.java, Advapi32::class.java, org.jetbrains.skia.Image::class.java,
    )

    private val SKIKO = listOf("skiko-windows-x64.dll", "skiko-windows-x64.dll.sha256", "icudtl.dat")

    private fun jarOf(c: Class<*>): Path =
        Paths.get(c.protectionDomain.codeSource.location.toURI()).takeIf { Files.isRegularFile(it) } ?: throw IOException("Biblioteca de ${c.name} não encontrada")

    private fun copyTree(from: Path, to: Path) {
        Files.walk(from).use { tree ->
            tree.forEach { src ->
                val dst = to.resolve(from.relativize(src).toString())
                if (Files.isDirectory(src)) Files.createDirectories(dst) else Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    private fun deleteTree(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { tree ->
            tree.sorted(Comparator.reverseOrder()).forEach {
                it.toFile().setWritable(true) // o jpackage deixa parte dos arquivos somente leitura
                Files.delete(it)
            }
        }
    }
}
