package io.github.abdullahkaraman.pano

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Telefon açılınca, izinler verilmişse hizmeti yeniden başlatır. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && MainActivity.hasPermissions(context)) {
            BridgeService.start(context)
        }
    }
}
