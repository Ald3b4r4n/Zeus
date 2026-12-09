package zeus.android.update

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Versão semântica simples (MAJOR.MINOR.PATCH), tolerante a prefixo "v" e sufixos como "-debug". */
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

data class ReleaseInfo(
    val version: SemVer,
    val tag: String,
    val pageUrl: String,
    val apkUrl: String?,
    val apkName: String?,
    val apkSize: Long,
    val notes: String?,
    /** `<apk>.sha256` publicado junto com o APK (formato "hash  nome"). */
    val sha256Url: String?,
    /** `SHA256SUMS.txt` da release, usado quando não há o `.sha256` próprio do APK. */
    val sumsUrl: String?,
)

/** Consulta a última release pública do Zeus no GitHub. Chamadas bloqueantes: use fora da main thread. */
object UpdateChecker {
    const val REPO = "Ald3b4r4n/Zeus"
    const val USER_AGENT = "Zeus-Android"

    fun latest(): ReleaseInfo? {
        val release = JSONObject(String(get("https://api.github.com/repos/$REPO/releases/latest"), Charsets.UTF_8))
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val tag = release.optString("tag_name")
        val version = SemVer.parse(tag) ?: return null
        val assets = release.optJSONArray("assets")
        val list = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
        val apk = pickApk(list.map { it.optString("name") })?.let { name -> list.first { it.optString("name") == name } }
        fun urlOf(predicate: (String) -> Boolean) =
            list.firstOrNull { predicate(it.optString("name")) }?.optString("browser_download_url")
        val apkName = apk?.optString("name")
        return ReleaseInfo(
            version = version,
            tag = tag,
            pageUrl = release.optString("html_url"),
            apkUrl = apk?.optString("browser_download_url"),
            apkName = apkName,
            apkSize = apk?.optLong("size") ?: 0,
            notes = release.optString("body").takeIf { it.isNotBlank() },
            sha256Url = apkName?.let { n -> urlOf { it.equals("$n.sha256", ignoreCase = true) } },
            sumsUrl = urlOf { it.equals("SHA256SUMS.txt", ignoreCase = true) },
        )
    }

    /** O APK do Android na release: `Zeus-X.Y.Z-android.apk` (ou, na falta dele, o primeiro .apk). */
    internal fun pickApk(names: List<String>): String? =
        names.firstOrNull { it.endsWith("-android.apk", ignoreCase = true) }
            ?: names.firstOrNull { it.endsWith(".apk", ignoreCase = true) }

    /** Baixa um arquivo pequeno (JSON da API, arquivos de hash). */
    fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", USER_AGENT)
            c.setRequestProperty("Accept", if (url.startsWith("https://api.github.com/")) "application/vnd.github+json" else "*/*")
            val code = c.responseCode
            if (code != 200) throw java.io.IOException(if (code == 403 || code == 429) "GitHub limitou as consultas" else "HTTP $code")
            return c.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                input.copyTo(out)
                out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    }
}
