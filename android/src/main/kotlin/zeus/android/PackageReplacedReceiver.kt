package zeus.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Depois de uma atualização do Zeus, o Android mata o app no meio de qualquer transferência.
 * Se havia transferência pausada, liga o serviço de novo para ela continuar sozinha.
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = context.zeus.resumeDir.listFiles()?.any { it.name.endsWith(".properties") } == true
        if (pending) ZeusService.start(context)
    }
}
