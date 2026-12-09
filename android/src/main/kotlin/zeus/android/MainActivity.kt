package zeus.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import zeus.android.ui.ZeusScreen

class MainActivity : ComponentActivity() {
    /** Arquivos recebidos de outro app via "Compartilhar", aguardando a escolha do aparelho. */
    val pendingShare = mutableStateOf<List<Uri>>(emptyList())

    /** Android 17+: acesso à rede local negado (sem ele o PC fica invisível). */
    val localNetworkBlocked = mutableStateOf(false)

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        localNetworkBlocked.value = localNetworkDenied()
        ZeusService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShare(intent)
        setContent { ZeusScreen(activity = this) }
        requestNeededPermissions()
        zeus.checkForUpdates(silent = true)
    }

    override fun onStart() {
        super.onStart()
        localNetworkBlocked.value = localNetworkDenied()
        ZeusService.start(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun requestNeededPermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 37) add(PERMISSION_LOCAL_NETWORK)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    private fun localNetworkDenied(): Boolean =
        Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(this, PERMISSION_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    fun askLocalNetwork() {
        if (Build.VERSION.SDK_INT >= 37) permissions.launch(arrayOf(PERMISSION_LOCAL_NETWORK))
    }

    private fun handleShare(intent: Intent?) {
        intent ?: return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) pendingShare.value = uris
    }

    companion object {
        const val PERMISSION_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
