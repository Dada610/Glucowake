package app.glucowake

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors

/**
 * Foreground service that:
 *  - polls Dexcom Share (woken exactly by AlarmManager.setAlarmClock, which works in Doze)
 *  - rings a looping alarm-stream sound + vibration until the user taps stop.
 */
class MonitorService : Service() {

    companion object {
        const val ACTION_START = "app.glucowake.START"
        const val ACTION_POLL = "app.glucowake.POLL"
        const val ACTION_STOP = "app.glucowake.STOP"
        const val ACTION_DISMISS = "app.glucowake.DISMISS"
        const val ACTION_TEST = "app.glucowake.TEST"

        private const val CH_STATUS = "status"
        private const val CH_ALARM = "alarm_v1"
        private const val ID_STATUS = 1
        private const val ID_ALARM = 2

        private const val FIVE_MIN = 5 * 60_000L

        enum class Reason { NONE, LOW, HIGH, STALE, TEST }

        @Volatile var ringing = false
        @Volatile var reason = Reason.NONE
        @Volatile var alarmTitle = ""
        @Volatile var alarmText = ""

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, MonitorService::class.java).setAction(action)
            ctx.startForegroundService(i)
        }
    }

    private val worker = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var savedAlarmVolume = -1
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var rampStep = 0
    /** "Gradually increase": 15% → 100% over 30 s. */
    private val ramp = object : Runnable {
        override fun run() {
            val pl = player ?: return
            rampStep++
            val v = (0.15f + 0.85f * rampStep / 30f).coerceAtMost(1f)
            try { pl.setVolume(v, v) } catch (_: Exception) { return }
            if (v < 1f) main.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        val p = Prefs(this)
        when (intent?.action) {
            ACTION_STOP -> {
                p.running = false
                cancelPoll()
                stopRinging()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DISMISS -> {
                dismiss(p)
                if (!p.running) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_TEST -> {
                startRinging(Reason.TEST, "Test alarm", "Tap Stop to silence it")
                if (!p.running) return START_NOT_STICKY
            }
            else -> { // START, POLL, or system restart (null intent)
                if (!p.running && intent?.action != ACTION_START) {
                    if (!ringing) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                    return START_NOT_STICKY
                }
                p.running = true
                schedulePoll(System.currentTimeMillis() + 60_000) // safety net in case poll crashes
                worker.execute { poll() }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopRinging()
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- polling

    private fun poll() {
        val p = Prefs(this)
        val pm = getSystemService(PowerManager::class.java)
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glucowake:poll")
        wl.acquire(90_000)
        try {
            p.lastCheck = System.currentTimeMillis()
            fetch(p)
            evaluate(p)
            updateStatus(p)
        } catch (t: Throwable) {
            p.lastError = "Error: ${t.message}"
        } finally {
            schedulePoll(nextPollTime(p))
            if (wl.isHeld) wl.release()
        }
    }

    private fun fetch(p: Prefs) {
        if (p.username.isBlank() || p.password.isBlank()) {
            p.lastError = "Enter Dexcom account details first"
            return
        }
        if (p.authFailed) {
            p.lastError = "Sign-in failed. Check the username/password, then tap Save & Start."
            return
        }
        try {
            var sid = p.sessionId
            if (sid.isNullOrEmpty()) sid = login(p)
            val r: Reading? = try {
                DexcomShare.latest(sid, p.region)
            } catch (e: DexcomException) {
                if (e.code.startsWith("HTTP")) throw e
                // session expired or invalid → log in again once
                p.sessionId = null
                DexcomShare.latest(login(p), p.region)
            }
            if (r != null) {
                p.lastValue = r.value
                p.lastTrend = r.trend
                p.lastReadingTime = r.time
            }
            p.lastError = ""
        } catch (e: DexcomException) {
            p.lastError = "Dexcom: ${e.code} ${e.message ?: ""}".trim()
        } catch (e: Exception) {
            p.lastError = "Network error (${e.javaClass.simpleName})"
        }
    }

    /** Logs in; on a credentials error, stops all further logins so the account doesn't get locked. */
    private fun login(p: Prefs): String {
        try {
            val sid = DexcomShare.login(p.username.trim(), p.password, p.region)
            p.sessionId = sid
            return sid
        } catch (e: DexcomException) {
            if (!e.code.startsWith("HTTP")) {
                p.authFailed = true
                p.sessionId = null
            }
            throw e
        }
    }

    private fun evaluate(p: Prefs) {
        val now = System.currentTimeMillis()
        val fresh = p.lastReadingTime > 0 && now - p.lastReadingTime <= 15 * 60_000L
        val v = p.lastValue

        // back in range → clear snoozes so a new excursion rings right away
        if (fresh && v >= p.threshold) { p.snoozeUntil = 0; p.snoozedUrgent = false }
        if (fresh && (!p.highEnabled || v < p.highThreshold)) p.highSnoozeUntil = 0

        // ---- low ----
        if (fresh && v < p.threshold) {
            val urgent = v < p.urgent
            val snoozed = now < p.snoozeUntil && !(urgent && !p.snoozedUrgent)
            if (!snoozed || (ringing && reason == Reason.LOW)) startRinging(Reason.LOW, lowTitle(p), lowText(p))
            return
        }
        // ---- high ----
        if (fresh && p.highEnabled && v >= p.highThreshold) {
            if (now >= p.highSnoozeUntil || (ringing && reason == Reason.HIGH)) startRinging(Reason.HIGH, highTitle(p), highText(p))
            return
        }
        // keep ringing until the user stops it, just refresh the text
        if (ringing && reason == Reason.LOW) { startRinging(Reason.LOW, lowTitle(p), lowText(p)); return }
        if (ringing && reason == Reason.HIGH) { startRinging(Reason.HIGH, highTitle(p), highText(p)); return }

        // ---- no data ----
        if (p.staleEnabled) {
            val ref = if (p.lastReadingTime > 0) maxOf(p.lastReadingTime, p.startedAt) else p.startedAt
            if (ref > 0 && now - ref > p.staleMin * 60_000L && now >= p.staleSnoozeUntil) {
                val mins = if (p.lastReadingTime > 0) minutesAgo(p.lastReadingTime) else minutesAgo(p.startedAt)
                startRinging(Reason.STALE, "NO DATA", "No new reading for $mins min. Check the sensor phone's and this phone's internet. ${p.lastError}".trim())
                return
            }
        }
        if (ringing && reason == Reason.STALE && fresh) stopRinging()
    }

    private fun highTitle(p: Prefs) = "HIGH  ${p.fmt(p.lastValue)} ${p.unitLabel} ${Trend.arrow(p.lastTrend)}".trim()
    private fun highText(p: Prefs) = "Reading ${agoText(p.lastReadingTime)} · alarm above ${p.fmt(p.highThreshold)} ${p.unitLabel}"

    private fun lowTitle(p: Prefs) = "LOW  ${p.fmt(p.lastValue)} ${p.unitLabel} ${Trend.arrow(p.lastTrend)}".trim()
    private fun lowText(p: Prefs) = "Reading ${agoText(p.lastReadingTime)} · alarm below ${p.fmt(p.threshold)} ${p.unitLabel}"

    private fun nextPollTime(p: Prefs): Long {
        val now = System.currentTimeMillis()
        val stale = p.lastReadingTime <= 0 || now - p.lastReadingTime > 15 * 60_000L
        if (stale) return now + FIVE_MIN
        // Next reading is expected ~5 min after the last one; allow ~45s for upload.
        val expected = p.lastReadingTime + FIVE_MIN + 45_000
        return when {
            expected > now + 60_000 -> minOf(expected, now + FIVE_MIN)
            else -> now + 2 * 60_000 // reading is late, check again soon
        }
    }

    private fun schedulePoll(at: Long) {
        val am = getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pollIntent())
        } catch (_: SecurityException) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pollIntent())
        }
    }

    private fun cancelPoll() {
        getSystemService(AlarmManager::class.java).cancel(pollIntent())
    }

    private fun pollIntent(): PendingIntent = PendingIntent.getForegroundService(
        this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_POLL),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    // ---------------------------------------------------------------- alarm

    private fun dismiss(p: Prefs) {
        val now = System.currentTimeMillis()
        when (reason) {
            Reason.LOW -> {
                p.snoozeUntil = now + p.snoozeMin * 60_000L
                p.snoozedUrgent = p.lastValue < p.urgent
            }
            Reason.HIGH -> p.highSnoozeUntil = now + p.highSnoozeMin * 60_000L
            Reason.STALE -> p.staleSnoozeUntil = now + p.staleMin * 60_000L
            else -> {}
        }
        stopRinging()
        updateStatus(p)
    }

    @Synchronized
    private fun startRinging(r: Reason, title: String, text: String) {
        reason = r
        alarmTitle = title
        alarmText = text
        postAlarmNotification(title, text)
        if (ringing) return
        ringing = true

        // sound on the ALARM stream: plays in silent/vibrate mode
        val p = Prefs(this)
        savedAlarmVolume = AlarmSound.setStreamVolume(this, p.volumePct)
        player = AlarmSound.start(this, AlarmSound.chosenUri(p), wake = true)
        if (p.ascending && player != null) {
            rampStep = 0
            player?.setVolume(0.15f, 0.15f)
            main.postDelayed(ramp, 1000)
        }

        if (!p.vibrate) return
        vibrator = getSystemService(VibratorManager::class.java).defaultVibrator
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 900, 500), 0)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator?.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(
                effect,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
        }
    }

    @Synchronized
    private fun stopRinging() {
        ringing = false
        reason = Reason.NONE
        main.removeCallbacks(ramp)
        AlarmSound.stop(player)
        player = null
        try { vibrator?.cancel() } catch (_: Exception) {}
        AlarmSound.restoreStreamVolume(this, savedAlarmVolume)
        savedAlarmVolume = -1
        getSystemService(NotificationManager::class.java).cancel(ID_ALARM)
    }

    private fun postAlarmNotification(title: String, text: String) {
        val full = PendingIntent.getActivity(
            this, 20,
            Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getForegroundService(
            this, 21, Intent(this, MonitorService::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CH_ALARM)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setAutoCancel(false)
            .setColor(0xFFC62828.toInt())
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .addAction(Notification.Action.Builder(null, "I'm awake — Stop", stop).build())
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        getSystemService(NotificationManager::class.java).notify(ID_ALARM, n)
    }

    // ---------------------------------------------------------------- status notification

    private fun goForeground() {
        val n = buildStatus(Prefs(this))
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ID_STATUS, n)
        }
    }

    private fun updateStatus(p: Prefs) {
        getSystemService(NotificationManager::class.java).notify(ID_STATUS, buildStatus(p))
    }

    private fun buildStatus(p: Prefs): Notification {
        val open = PendingIntent.getActivity(
            this, 30, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (p.lastReadingTime > 0)
            "${p.fmt(p.lastValue)} ${p.unitLabel} ${Trend.arrow(p.lastTrend)}  ·  ${agoText(p.lastReadingTime)}"
        else "Monitoring"
        val text = when {
            p.lastError.isNotEmpty() -> p.lastError
            System.currentTimeMillis() < p.snoozeUntil ->
                "Alarm snoozed for ${(p.snoozeUntil - System.currentTimeMillis()) / 60_000 + 1} min"
            else -> "Alarms: below ${p.fmt(p.threshold)}" + (if (p.highEnabled) " · above ${p.fmt(p.highThreshold)}" else "") + " ${p.unitLabel}"
        }
        return Notification.Builder(this, CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, "Monitoring status", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALARM, "Glucose alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // the service plays the looping sound itself
                enableVibration(false)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }
}
