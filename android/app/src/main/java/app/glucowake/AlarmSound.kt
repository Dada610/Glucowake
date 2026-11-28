package app.glucowake

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.PowerManager
import kotlin.math.roundToInt

/** Shared sound logic for the real alarm and the settings preview. */
object AlarmSound {

    fun defaultUri(): Uri =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    fun chosenUri(p: Prefs): Uri = p.soundUri.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) } ?: defaultUri()

    /** Sets the alarm stream to [pct]% of max. Returns the previous level so it can be restored, or -1. */
    fun setStreamVolume(ctx: Context, pct: Int): Int {
        val am = ctx.getSystemService(AudioManager::class.java)
        return try {
            val saved = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val level = (max * pct / 100.0).roundToInt().coerceIn(1, max)
            am.setStreamVolume(AudioManager.STREAM_ALARM, level, 0)
            saved
        } catch (_: Exception) {
            -1
        }
    }

    fun restoreStreamVolume(ctx: Context, saved: Int) {
        if (saved < 0) return
        try {
            ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
        } catch (_: Exception) {
        }
    }

    /** Creates a started, looping player on the alarm stream. Falls back to the default alarm if [uri] fails. */
    fun start(ctx: Context, uri: Uri, wake: Boolean): MediaPlayer? {
        for (u in listOf(uri, defaultUri()).distinct()) {
            try {
                return MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(ctx, u)
                    isLooping = true
                    if (wake) setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)
                    prepare()
                    start()
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun stop(player: MediaPlayer?) {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
    }
}
