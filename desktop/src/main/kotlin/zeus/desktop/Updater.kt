package zeus.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Versão MAJOR.MINOR.PATCH, tolerante a prefixo "v" e sufixos como "-beta". */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer) = compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)
    override fun toString() = "$major.$minor.$patch"

    companion object {
        fun parse(raw: String?): SemVer? {
            val core = raw?.trim()?.removePrefix("v")?.removePrefix("V")?.substringBefore('-')?.substringBefore('+') ?: return null
            val parts = core.split('.').map { it.toIntOrNull() ?: return null }
            if (parts.isEmpty() || parts.size > 3) return null
            return SemVer(parts[0], parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 })
        }
    }
}

/** Release do GitHub com o instalador do Windows. */
data class DesktopRelease(
    val version: SemVer,
    val pageUrl: String,
    val msiUrl: String,
    val msiName: String,
    val msiSize: Long,
    val sumsUrl: String,
)

sealed interface DesktopUpdateState {
    data object Idle : DesktopUpdateState
    data object Checking : DesktopUpdateState
    data object UpToDate : DesktopUpdateState
    data class Available(val release: DesktopRelease) : DesktopUpdateState
    data class Downloading(val release: DesktopRelease, val done: Long, val total: Long) : DesktopUpdateState
    data class Installing(val release: DesktopRelease) : DesktopUpdateState
    data class Failed(val message: String, val release: DesktopRelease?) : DesktopUpdateState
}

/**
 * Atualização do Zeus no Windows: procura a última release no GitHub, baixa o MSI, confere o
 * SHA-256 publicado em SHA256SUMS.txt e, ao instalar, entrega para um script do PowerShell que
 * espera o Zeus fechar, roda o instalador por cima (mesma pasta) e abre o Zeus de novo.
 */
class DesktopUpdater(private val scope: CoroutineScope) {
    private val current = SemVer.parse(System.getenv("ZEUS_UPDATE_CURRENT") ?: BuildInfo.VERSION)
    private val apiUrl = System.getenv("ZEUS_UPDATE_URL")?.takeIf { it.isNotBlank() }
        ?: "https://api.github.com/repos/$REPO/releases/latest"
    private val dir: Path = Paths.get(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "Zeus", "updates")

    private val _state = MutableStateFlow<DesktopUpdateState>(DesktopUpdateState.Idle)
    val state: StateFlow<DesktopUpdateState> = _state.asStateFlow()

    /** Resultado da última instalação feita pelo script (null = nada a relatar). */
    var lastInstallError: String? = null
        private set

    /** Só dá para instalar sozinho no Zeus instalado (no app rodando pelo Gradle não há Zeus.exe). */
    val canInstall: Boolean get() = installedExe() != null

    private var job: Job? = null

    init {
        readLastInstall()
    }

    /** Verifica ao abrir e depois a cada 6 horas, sem atrapalhar se a rede falhar. */
    fun startPeriodicCheck() {
        scope.launch(Dispatchers.IO) {
            delay(5_000)
            while (isActive) {
                if (_state.value.let { it is DesktopUpdateState.Idle || it is DesktopUpdateState.UpToDate || it is DesktopUpdateState.Failed && it.release == null }) {
                    check(silent = true)
                }
                delay(6 * 3600 * 1000L)
            }
        }
    }

    fun check(silent: Boolean = false) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            if (!silent) _state.value = DesktopUpdateState.Checking
            _state.value = try {
                val r = latest()
                if (r != null && current != null && r.version > current) DesktopUpdateState.Available(r) else DesktopUpdateState.UpToDate
            } catch (e: Exception) {
                if (silent) DesktopUpdateState.Idle else DesktopUpdateState.Failed(e.message ?: "Sem conexão", null)
            }
        }
    }

    /** Baixa e confere o instalador; depois chama [onReady] com o arquivo para instalar. */
    fun download(release: DesktopRelease, onReady: (File) -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            try {
                Files.createDirectories(dir)
                // Limpa downloads antigos de outras versões.
                Files.list(dir).use { s -> s.filter { it.fileName.toString().endsWith(".msi") && it.fileName.toString() != release.msiName }.forEach { runCatching { Files.delete(it) } } }
                val target = dir.resolve(release.msiName)
                val expected = expectedSha(release) ?: throw IOException("A release não publicou o SHA-256 do instalador")
                if (!(Files.exists(target) && sha256(target) == expected)) {
                    val part = dir.resolve(release.msiName + ".part")
                    _state.value = DesktopUpdateState.Downloading(release, 0, release.msiSize)
                    fetchTo(release.msiUrl, part) { done -> _state.value = DesktopUpdateState.Downloading(release, done, release.msiSize) }
                    if (sha256(part) != expected) {
                        Files.deleteIfExists(part)
                        throw IOException("O arquivo baixado não confere com o SHA-256 publicado")
                    }
                    if (!isMsi(part)) {
                        Files.deleteIfExists(part)
                        throw IOException("O arquivo baixado não é um instalador do Windows")
                    }
                    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
                }
                _state.value = DesktopUpdateState.Installing(release)
                onReady(target.toFile())
            } catch (e: Exception) {
                _state.value = DesktopUpdateState.Failed(e.message ?: "Falha no download", release)
            }
        }
    }

    /**
     * Inicia o script que instala por cima depois que este processo terminar.
     * Quem chama deve fechar o Zeus logo em seguida (pausando as transferências antes).
     */
    fun launchInstaller(msi: File) {
        val exe = installedExe() ?: throw IOException("Instale o Zeus pelo instalador para atualizar sozinho")
        val script = dir.resolve("instalar-atualizacao.ps1")
        Files.writeString(script, INSTALL_SCRIPT)
        val log = dir.resolve("ultima-instalacao.txt")
        Files.deleteIfExists(log)
        ProcessBuilder(
            "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
            "-File", script.toString(),
            "-ZeusPid", ProcessHandle.current().pid().toString(),
            "-Msi", msi.absolutePath,
            // Sem barra no fim: uma "\" antes da aspas quebraria o argumento; o script põe a barra.
            "-Dir", exe.parentFile.absolutePath.trimEnd('\\'),
            "-Exe", exe.absolutePath,
            "-Log", log.toString(),
        ).redirectErrorStream(true)
            .redirectOutput(dir.resolve("instalar-atualizacao.log").toFile())
            .start()
    }

    fun dismissError() {
        lastInstallError = null
    }

    private fun installedExe(): File? {
        val path = System.getProperty("jpackage.app-path") ?: return null
        return File(path).takeIf { it.isFile && it.name.endsWith(".exe", ignoreCase = true) }
    }

    private fun readLastInstall() {
        val log = dir.resolve("ultima-instalacao.txt")
        val code = runCatching { Files.readString(log).trim().toInt() }.getOrNull() ?: return
        runCatching { Files.delete(log) }
        // 0 = ok, 3010 = ok (pede reiniciar), 1602 = cancelado pelo usuário.
        lastInstallError = when (code) {
            0, 3010 -> null
            1602 -> "A atualização foi cancelada."
            else -> "A atualização não foi instalada (código $code do instalador do Windows)."
        }
    }

    private fun latest(): DesktopRelease? {
        val release = Json.parse(String(get(apiUrl), Charsets.UTF_8)) as? Map<*, *> ?: return null
        if (release["draft"] == true || release["prerelease"] == true) return null
        val version = SemVer.parse(release["tag_name"] as? String) ?: return null
        val assets = (release["assets"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        fun name(a: Map<*, *>) = a["name"] as? String ?: ""
        val msi = assets.firstOrNull { name(it).endsWith("-windows-x64.msi", ignoreCase = true) }
            ?: assets.firstOrNull { name(it).endsWith(".msi", ignoreCase = true) } ?: return null
        val sums = assets.firstOrNull { name(it).equals("SHA256SUMS.txt", ignoreCase = true) } ?: return null
        return DesktopRelease(
            version = version,
            pageUrl = release["html_url"] as? String ?: "https://github.com/$REPO/releases/latest",
            msiUrl = msi["browser_download_url"] as? String ?: return null,
            msiName = name(msi),
            msiSize = (msi["size"] as? Number)?.toLong() ?: 0,
            sumsUrl = sums["browser_download_url"] as? String ?: return null,
        )
    }

    private fun expectedSha(r: DesktopRelease): String? =
        String(get(r.sumsUrl), Charsets.UTF_8).lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 2 && it.last().removePrefix("*").equals(r.msiName, ignoreCase = true) }
            ?.first()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }

    private fun open(url: String): HttpURLConnection {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.setRequestProperty("Accept", if (url.startsWith("https://api.github.com/")) "application/vnd.github+json" else "*/*")
        val code = c.responseCode
        if (code != 200) {
            c.disconnect()
            throw IOException(if (code == 403 || code == 429) "GitHub limitou as consultas; tente mais tarde" else "HTTP $code")
        }
        return c
    }

    private fun get(url: String): ByteArray {
        val c = open(url)
        try {
            return c.inputStream.use { input -> ByteArrayOutputStream().also { input.copyTo(it) }.toByteArray() }
        } finally {
            c.disconnect()
        }
    }

    private fun fetchTo(url: String, target: Path, progress: (Long) -> Unit) {
        val c = open(url)
        try {
            c.inputStream.use { input ->
                Files.newOutputStream(target).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 200) { progress(done); last = now }
                    }
                    progress(done)
                }
            }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val REPO = "Ald3b4r4n/Zeus"
        const val USER_AGENT = "Zeus-Desktop"

        fun sha256(p: Path): String {
            val md = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(p).use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /** Arquivos .msi começam com a assinatura de "compound file" do Windows. */
        private fun isMsi(p: Path): Boolean {
            val magic = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
            val head = Files.newInputStream(p).use { it.readNBytes(8) }
            return head.contentEquals(magic)
        }

        /** Espera o Zeus fechar, instala por cima na mesma pasta e abre o Zeus de novo. */
        private val INSTALL_SCRIPT = """
            param([int]${'$'}ZeusPid, [string]${'$'}Msi, [string]${'$'}Dir, [string]${'$'}Exe, [string]${'$'}Log)
            try { Wait-Process -Id ${'$'}ZeusPid -Timeout 60 -ErrorAction Stop } catch { }
            Start-Sleep -Milliseconds 500
            ${'$'}target = ${'$'}Dir.TrimEnd('\') + '\'
            ${'$'}p = Start-Process msiexec.exe -ArgumentList "/i `"${'$'}Msi`" INSTALLDIR=`"${'$'}target`" /passive /norestart" -Wait -PassThru
            Set-Content -Path ${'$'}Log -Value ${'$'}p.ExitCode -Encoding ascii
            Start-Process -FilePath ${'$'}Exe
        """.trimIndent() + "\r\n"
    }
}

/** Leitor de JSON mínimo (objetos, listas, textos, números, true/false/null) para a API do GitHub. */
object Json {
    fun parse(text: String): Any? = Parser(text).run { val v = value(); ws(); if (i != s.length) err(); v }

    private class Parser(val s: String) {
        var i = 0
        fun err(): Nothing = throw IOException("Resposta inválida do GitHub (posição $i)")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) err()
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> num()
            }
        }
        fun lit(word: String, v: Any?): Any? { if (!s.startsWith(word, i)) err(); i += word.length; return v }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (s.getOrNull(i) == '}') { i++; return m }
            while (true) {
                ws(); if (s.getOrNull(i) != '"') err()
                val k = str(); ws()
                if (s.getOrNull(i) != ':') err(); i++
                m[k] = value(); ws()
                when (s.getOrNull(i)) { ',' -> i++; '}' -> { i++; return m }; else -> err() }
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; ws()
            if (s.getOrNull(i) == ']') { i++; return l }
            while (true) {
                l += value(); ws()
                when (s.getOrNull(i)) { ',' -> i++; ']' -> { i++; return l }; else -> err() }
            }
        }
        fun str(): String {
            val b = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) err()
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> {
                        if (i >= s.length) err()
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> b.append(e)
                            'b' -> b.append('\b'); 'f' -> b.append('\u000C'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                            'u' -> { if (i + 4 > s.length) err(); b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> err()
                        }
                    }
                    else -> b.append(c)
                }
            }
        }
        fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(start, i)
            if (t.isEmpty()) err()
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: err()
        }
    }
}
