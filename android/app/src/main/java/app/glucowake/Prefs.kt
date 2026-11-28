package app.glucowake

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/** All persisted settings and state live here. Glucose values are always stored in mg/dL. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    private fun str(k: String, d: String = "") = sp.getString(k, d) ?: d
    private fun put(k: String, v: Any?) {
        val e = sp.edit()
        when (v) {
            null -> e.remove(k)
            is String -> e.putString(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Boolean -> e.putBoolean(k, v)
        }
        e.apply()
    }

    // ---- settings ----
    var username: String get() = str("user"); set(v) = put("user", v)
    /** Stored encrypted with an Android Keystore key; migrates the old plain-text value on first read. */
    var password: String
        get() {
            val enc = str("passEnc")
            if (enc.isNotEmpty()) return Secret.decrypt(enc)
            val legacy = str("pass")
            if (legacy.isNotEmpty()) { password = legacy }
            return legacy
        }
        set(v) {
            try {
                put("passEnc", Secret.encrypt(v))
                put("pass", null)
            } catch (_: Exception) {
                // Keystore unavailable on this device: fall back to app-private storage
                put("passEnc", null)
                put("pass", v)
            }
        }
    /** 0 = US, 1 = outside US, 2 = Japan */
    var region: Int get() = sp.getInt("region", 0); set(v) = put("region", v)
    /** 0 = mg/dL, 1 = mmol/L (display only) */
    var units: Int get() = sp.getInt("units", 0); set(v) = put("units", v)
    var threshold: Int get() = sp.getInt("threshold", 70); set(v) = put("threshold", v)
    var urgent: Int get() = sp.getInt("urgent", 55); set(v) = put("urgent", v)
    var snoozeMin: Int get() = sp.getInt("snoozeMin", 15); set(v) = put("snoozeMin", v)
    var highEnabled: Boolean get() = sp.getBoolean("highOn", false); set(v) = put("highOn", v)
    var highThreshold: Int get() = sp.getInt("highThreshold", 250); set(v) = put("highThreshold", v)
    var highSnoozeMin: Int get() = sp.getInt("highSnoozeMin", 60); set(v) = put("highSnoozeMin", v)
    var staleEnabled: Boolean get() = sp.getBoolean("staleOn", true); set(v) = put("staleOn", v)
    var staleMin: Int get() = sp.getInt("staleMin", 30); set(v) = put("staleMin", v)

    // ---- sound ----
    /** Empty = system default alarm sound. */
    var soundUri: String get() = str("soundUri"); set(v) = put("soundUri", v)
    var soundName: String get() = str("soundName", "Default alarm"); set(v) = put("soundName", v)
    var volumePct: Int get() = sp.getInt("volumePct", 100); set(v) = put("volumePct", v)
    var ascending: Boolean get() = sp.getBoolean("ascending", false); set(v) = put("ascending", v)
    var vibrate: Boolean get() = sp.getBoolean("vibrate", true); set(v) = put("vibrate", v)

    // ---- runtime state ----
    var running: Boolean get() = sp.getBoolean("running", false); set(v) = put("running", v)
    var startedAt: Long get() = sp.getLong("startedAt", 0); set(v) = put("startedAt", v)
    var sessionId: String? get() = sp.getString("sid", null); set(v) = put("sid", v)
    var authFailed: Boolean get() = sp.getBoolean("authFailed", false); set(v) = put("authFailed", v)

    var lastValue: Int get() = sp.getInt("lastValue", 0); set(v) = put("lastValue", v)
    var lastTrend: String get() = str("lastTrend"); set(v) = put("lastTrend", v)
    var lastReadingTime: Long get() = sp.getLong("lastReadingTime", 0); set(v) = put("lastReadingTime", v)
    var lastCheck: Long get() = sp.getLong("lastCheck", 0); set(v) = put("lastCheck", v)
    var lastError: String get() = str("lastError"); set(v) = put("lastError", v)

    var snoozeUntil: Long get() = sp.getLong("snoozeUntil", 0); set(v) = put("snoozeUntil", v)
    var snoozedUrgent: Boolean get() = sp.getBoolean("snoozedUrgent", false); set(v) = put("snoozedUrgent", v)
    var highSnoozeUntil: Long get() = sp.getLong("highSnoozeUntil", 0); set(v) = put("highSnoozeUntil", v)
    var staleSnoozeUntil: Long get() = sp.getLong("staleSnoozeUntil", 0); set(v) = put("staleSnoozeUntil", v)

    // ---- formatting ----
    val unitLabel get() = if (units == 1) "mmol/L" else "mg/dL"
    fun fmt(mgdl: Int): String =
        if (units == 1) String.format(Locale.US, "%.1f", mgdl / 18.0) else mgdl.toString()
}

object Trend {
    private val names = arrayOf(
        "None", "DoubleUp", "SingleUp", "FortyFiveUp", "Flat",
        "FortyFiveDown", "SingleDown", "DoubleDown", "NotComputable", "RateOutOfRange"
    )

    fun normalize(raw: Any?): String = when (raw) {
        is Number -> names.getOrElse(raw.toInt()) { "None" }
        is String -> raw.toIntOrNull()?.let { names.getOrElse(it) { "None" } } ?: raw
        else -> "None"
    }

    fun arrow(t: String): String = when (t) {
        "DoubleUp" -> "⇈"
        "SingleUp" -> "↑"
        "FortyFiveUp" -> "↗"
        "Flat" -> "→"
        "FortyFiveDown" -> "↘"
        "SingleDown" -> "↓"
        "DoubleDown" -> "⇊"
        else -> ""
    }
}

fun minutesAgo(t: Long): Long = if (t <= 0) -1 else (System.currentTimeMillis() - t) / 60_000

fun agoText(t: Long): String {
    val m = minutesAgo(t)
    return when {
        m < 0 -> "never"
        m == 0L -> "just now"
        m == 1L -> "1 min ago"
        m < 60 -> "$m min ago"
        else -> "${m / 60} h ${m % 60} min ago"
    }
}
