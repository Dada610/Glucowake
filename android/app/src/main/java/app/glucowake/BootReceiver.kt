package app.glucowake

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts monitoring after a reboot or app update, if it was on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs(context).running) {
            try {
                MonitorService.send(context, MonitorService.ACTION_POLL)
            } catch (_: Exception) {
            }
        }
    }
}
