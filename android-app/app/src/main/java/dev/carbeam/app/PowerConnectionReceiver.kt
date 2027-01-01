package dev.carbeam.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Automatically launches CarBeam when the phone is placed on a car charger
 * (wireless or USB) if the user enabled "Auto-inicio al cargar" in Settings.
 */
class PowerConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_POWER_CONNECTED && action != Intent.ACTION_BOOT_COMPLETED) return

        val cfg = QualityPrefs.load(context)
        if (!cfg.autoStartOnCharge) return
        if (ServerStateHolder.state.value.isStreaming) return

        Log.i("CarBeamBoot", "Auto-starting CarBeam on $action")
        runCatching {
            val launch = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_WAKE, true)
            }
            context.startActivity(launch)
        }.onFailure { err ->
            Log.w("CarBeamBoot", "Auto-start launch failed: ${err.message}")
        }
    }
}
