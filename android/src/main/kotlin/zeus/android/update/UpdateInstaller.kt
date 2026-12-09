package zeus.android.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zeus.android.BuildConfig
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Atualização pelo próprio app: confere o APK da release (SHA-256 publicado, pacote, versão e
 * assinatura) e abre o instalador do Android. O download fica com [UpdateDownloads].
 *
 * O Android sempre pede a confirmação do usuário; instalação silenciosa não existe
 * para apps fora da Play Store.
 */
class UpdateInstaller(private val context: Context) {

    class UpdateException(val reason: Reason) : Exception(reason.name)

    enum class Reason { NETWORK, CHECKSUM, WRONG_PACKAGE, NOT_NEWER, SIGNATURE, NO_APK }

    /** Permissão "Instalar apps desconhecidos" concedida ao Zeus? */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Abre a tela do sistema para permitir que o Zeus instale apps. */
    fun openInstallPermission() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Confere o APK baixado: tamanho, SHA-256 publicado na release (quando houver), pacote,
     * versão e assinatura. Apaga o arquivo se ele não servir.
     */
    suspend fun verify(apk: File, check: Checksums) = withContext(Dispatchers.IO) {
        if (!apk.isFile || apk.length() == 0L || apk.length() > MAX_BYTES) {
            apk.delete()
            throw UpdateException(Reason.NETWORK)
        }
        val expected = runCatching { expectedSha(check) }.getOrNull()
        if (expected != null && sha256Hex(apk) != expected) {
            apk.delete()
            throw UpdateException(Reason.CHECKSUM)
        }
        verifyPackage(apk)
    }

    /** Onde achar o hash do APK: o `.sha256` dele ou a linha dele no `SHA256SUMS.txt`. */
    data class Checksums(val sha256Url: String?, val sumsUrl: String?, val apkName: String?)

    private fun expectedSha(c: Checksums): String? {
        c.sha256Url?.let { return parseSha256(String(UpdateChecker.get(it), Charsets.UTF_8)) }
        val sums = c.sumsUrl ?: return null
        val name = c.apkName ?: return null
        return String(UpdateChecker.get(sums), Charsets.UTF_8).lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 2 && it.last().removePrefix("*").equals(name, ignoreCase = true) }
            ?.let { parseSha256(it.first()) }
    }

    /** Confere se o APK é do Zeus, mais novo que o instalado e assinado com a mesma chave. */
    private fun verifyPackage(apk: File) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(apk.path, flags)
            ?: run { apk.delete(); throw UpdateException(Reason.WRONG_PACKAGE) }
        if (archive.packageName != context.packageName) {
            apk.delete()
            throw UpdateException(Reason.WRONG_PACKAGE)
        }
        if (archive.longVersionCode <= BuildConfig.VERSION_CODE.toLong()) throw UpdateException(Reason.NOT_NEWER)

        val installed = pm.getPackageInfo(context.packageName, flags)
        val a = signatures(archive)
        val b = signatures(installed)
        // Se o sistema não informar a assinatura do arquivo, o próprio instalador fará a checagem.
        if (a.isNotEmpty() && b.isNotEmpty() && a != b) {
            apk.delete()
            throw UpdateException(Reason.SIGNATURE)
        }
    }

    /** Abre o instalador do Android com o APK baixado. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    companion object {
        private const val MAX_BYTES = 300L * 1024 * 1024

        /** Lê o hash no formato "hash  nome-do-arquivo". */
        fun parseSha256(text: String): String? =
            text.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }

        fun sha256Hex(file: File): String = file.inputStream().use { sha256Hex(it) }

        private fun sha256Hex(input: InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        private fun signatures(info: PackageInfo): Set<String> {
            val sigs = info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
            return sigs.orEmpty().map { sha256Hex(it.toByteArray().inputStream()) }.toSet()
        }
    }
}
