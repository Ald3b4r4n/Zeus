package zeus.desktop.service

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.Winsvc
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * O serviço do Windows: mantém um [ZeusAgent] na sessão que está na tela do PC, troca-o de sessão
 * quando outra conta assume a tela e o abre de novo se ele cair.
 */
object ZeusService {
    private lateinit var files: ServiceFiles
    private lateinit var log: ServiceLog
    private val stopping = CountDownLatch(1)
    private var handle: Winsvc.SERVICE_STATUS_HANDLE? = null

    // Em campos: o Windows guarda só o endereço destas funções, e o coletor de lixo as levaria embora.
    private val serviceMain = Winsvc.SERVICE_MAIN_FUNCTION { _, _ -> run() }
    private val control = Winsvc.HandlerEx { code, _, _, _ ->
        when (code) {
            Winsvc.SERVICE_CONTROL_STOP, Winsvc.SERVICE_CONTROL_SHUTDOWN -> {
                report(Winsvc.SERVICE_STOP_PENDING)
                stopping.countDown()
                WinError.NO_ERROR
            }
            Winsvc.SERVICE_CONTROL_INTERROGATE -> WinError.NO_ERROR
            else -> WinError.ERROR_CALL_NOT_IMPLEMENTED
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        files = ServiceFiles.ofThisProcess()
        log = ServiceLog(files.logs.resolve("service.log"))
        Thread.setDefaultUncaughtExceptionHandler { t, e -> log.write("Erro em ${t.name}: ${e.stackTraceToString()}") }
        @Suppress("UNCHECKED_CAST")
        val table = Winsvc.SERVICE_TABLE_ENTRY().toArray(2) as Array<Winsvc.SERVICE_TABLE_ENTRY> // a segunda, vazia, marca o fim
        table[0].lpServiceName = LoginService.NAME
        table[0].lpServiceProc = serviceMain
        if (!Advapi32.INSTANCE.StartServiceCtrlDispatcher(table)) {
            log.write("Só o Windows abre este programa (erro ${Native.getLastError()})")
            exitProcess(1)
        }
        exitProcess(0)
    }

    private fun run() {
        try {
            handle = Advapi32.INSTANCE.RegisterServiceCtrlHandlerEx(LoginService.NAME, control, null)
            report(Winsvc.SERVICE_RUNNING)
            log.write("Serviço no ar")
            supervise()
        } catch (e: Throwable) {
            log.write("O serviço caiu: ${e.stackTraceToString()}")
        } finally {
            report(Winsvc.SERVICE_STOPPED)
        }
    }

    private fun report(state: Int) {
        val status = Winsvc.SERVICE_STATUS()
        status.dwServiceType = WinNT.SERVICE_WIN32_OWN_PROCESS
        status.dwCurrentState = state
        status.dwControlsAccepted = if (state == Winsvc.SERVICE_RUNNING) Winsvc.SERVICE_ACCEPT_STOP or Winsvc.SERVICE_ACCEPT_SHUTDOWN else 0
        status.dwWaitHint = if (state == Winsvc.SERVICE_STOP_PENDING) 5_000 else 0
        handle?.let { Advapi32.INSTANCE.SetServiceStatus(it, status) }
    }

    private class Agent(val process: WinNT.HANDLE, val session: Int, val since: Long) {
        fun alive(): Boolean = Kernel32.INSTANCE.WaitForSingleObject(process, 0) == WinError.WAIT_TIMEOUT

        fun kill() {
            Kernel32.INSTANCE.TerminateProcess(process, 0)
            Kernel32.INSTANCE.WaitForSingleObject(process, 3_000)
        }
    }

    private fun supervise() {
        var agent: Agent? = null
        var delay = MIN_DELAY_MS
        var notBefore = 0L
        while (!stopping.await(1, TimeUnit.SECONDS)) {
            val now = System.nanoTime() / 1_000_000
            val session = Kernel32Session.I.WTSGetActiveConsoleSessionId()
            agent?.let {
                if (it.alive() && it.session == session) return@let
                if (it.alive()) {
                    it.kill()
                    delay = MIN_DELAY_MS
                } else {
                    // Caiu sozinho: espera cada vez mais, para um defeito não virar um laço de aberturas.
                    delay = if (now - it.since > STABLE_MS) MIN_DELAY_MS else minOf(delay * 2, MAX_DELAY_MS)
                    notBefore = now + delay
                    log.write("O agente fechou; novo em ${delay / 1000} s")
                }
                Kernel32.INSTANCE.CloseHandle(it.process)
                agent = null
            }
            if (agent == null && session != NO_SESSION && now >= notBefore) {
                agent = runCatching { launch(session, now) }.getOrElse {
                    delay = minOf(delay * 2, MAX_DELAY_MS)
                    notBefore = now + delay
                    log.write("Não abriu o agente na sessão $session: ${it.message}")
                    null
                }
            }
        }
        agent?.kill()
        log.write("Serviço encerrado")
    }

    /** Abre o agente como SYSTEM na [session]: um processo comum do serviço ficaria na sessão 0, sem tela. */
    private fun launch(session: Int, now: Long): Agent {
        val own = WinNT.HANDLEByReference()
        check(Advapi32.INSTANCE.OpenProcessToken(Kernel32.INSTANCE.GetCurrentProcess(), WinNT.TOKEN_ALL_ACCESS, own), "OpenProcessToken")
        val token = WinNT.HANDLEByReference()
        try {
            check(
                Advapi32.INSTANCE.DuplicateTokenEx(own.value, WinNT.TOKEN_ALL_ACCESS, null, WinNT.SECURITY_IMPERSONATION_LEVEL.SecurityIdentification, WinNT.TOKEN_TYPE.TokenPrimary, token),
                "DuplicateTokenEx",
            )
        } finally {
            Kernel32.INSTANCE.CloseHandle(own.value)
        }
        try {
            val id = Memory(4).apply { setInt(0, session) }
            check(Advapi32Token.I.SetTokenInformation(token.value, TOKEN_SESSION_ID, id, 4), "SetTokenInformation")
            val exe: Path = files.root.resolve(LoginService.AGENT_EXE)
            val startup = WinBase.STARTUPINFO().apply { lpDesktop = "winsta0\\default" }
            val info = WinBase.PROCESS_INFORMATION()
            check(
                Advapi32.INSTANCE.CreateProcessAsUser(
                    token.value, exe.toString(), "\"$exe\" --parent ${ProcessHandle.current().pid()}", null, null, false,
                    WinBase.CREATE_NO_WINDOW, null, files.root.toString(), startup, info,
                ),
                "CreateProcessAsUser",
            )
            Kernel32.INSTANCE.CloseHandle(info.hThread)
            log.write("Agente aberto na sessão $session (processo ${info.dwProcessId})")
            return Agent(info.hProcess, session, now)
        } finally {
            Kernel32.INSTANCE.CloseHandle(token.value)
        }
    }

    private fun check(ok: Boolean, what: String) {
        if (!ok) throw IllegalStateException("$what falhou (erro ${Native.getLastError()})")
    }

    private const val TOKEN_SESSION_ID = 12
    private const val NO_SESSION = -1
    private const val MIN_DELAY_MS = 1_000L
    private const val MAX_DELAY_MS = 30_000L
    private const val STABLE_MS = 60_000L
}
