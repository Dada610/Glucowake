package app.glucowake

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.SeekBar
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.provider.OpenableColumns
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    // ---- palette ----
    private val BG = Color.parseColor("#0B0E13")
    private val CARD = Color.parseColor("#151A21")
    private val STROKE = Color.parseColor("#232A34")
    private val FIELD = Color.parseColor("#0F1318")
    private val FIELD_STROKE = Color.parseColor("#2B3340")
    private val TEXT = Color.parseColor("#F1F3F5")
    private val MUTED = Color.parseColor("#8B95A3")
    private val ACCENT = Color.parseColor("#3B82F6")
    private val GREEN = Color.parseColor("#22C55E")
    private val RED = Color.parseColor("#EF4444")
    private val AMBER = Color.parseColor("#F59E0B")

    private lateinit var p: Prefs
    private val handler = Handler(Looper.getMainLooper())

    // status card
    private lateinit var pill: TextView
    private lateinit var bigValue: TextView
    private lateinit var bigUnit: TextView
    private lateinit var subLine: TextView
    private lateinit var errLine: TextView

    // inputs
    private lateinit var user: EditText
    private lateinit var pass: EditText
    private lateinit var region: Segmented
    private lateinit var units: Segmented
    private lateinit var threshold: EditText
    private lateinit var thresholdLabel: TextView
    private lateinit var snooze: EditText
    private lateinit var staleOn: Switch
    private lateinit var staleMin: EditText
    private lateinit var urgentNote: TextView
    private lateinit var highOn: Switch
    private lateinit var highThreshold: EditText
    private lateinit var highLabel: TextView
    private lateinit var highSnooze: EditText
    private lateinit var highFields: LinearLayout

    // account card states
    private lateinit var acctSummary: LinearLayout
    private lateinit var acctSummaryName: TextView
    private lateinit var acctSummaryRegion: TextView
    private lateinit var acctForm: LinearLayout
    private lateinit var acctCancel: TextView
    private lateinit var eye: TextView
    private var passVisible = false

    // sound
    private lateinit var soundName: TextView
    private lateinit var volLabel: TextView
    private lateinit var volWarn: TextView
    private lateinit var previewBtn: TextView
    private var previewPlayer: MediaPlayer? = null
    private var previewSavedVol = -1
    private val stopPreviewLater = Runnable { stopPreview() }

    // checklist
    private val checks = mutableListOf<Pair<TextView, () -> Boolean>>()

    private val refresher = object : Runnable {
        override fun run() { renderStatus(); handler.postDelayed(this, 5000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        window.decorView.setBackgroundColor(BG)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(40))
        }

        // ---------- header ----------
        col.addView(text("GlucoWake", 28f, TEXT, bold = true))
        col.addView(text("Loud low & high glucose alarms for Dexcom CGM", 14f, MUTED).apply { setPadding(0, dp(2), 0, dp(20)) })

        // ---------- status card ----------
        val status = card()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("LATEST READING", 12f, MUTED, bold = true).apply { letterSpacing = 0.12f }, LinearLayout.LayoutParams(0, -2, 1f))
        pill = text("", 12f, TEXT, bold = true).apply { setPadding(dp(12), dp(5), dp(12), dp(5)) }
        top.addView(pill)
        status.addView(top)
        val valueRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        bigValue = text("--", 60f, TEXT, bold = true).apply { includeFontPadding = false }
        bigUnit = text("", 16f, MUTED).apply { setPadding(dp(10), 0, 0, dp(10)) }
        valueRow.addView(bigValue); valueRow.addView(bigUnit)
        status.addView(valueRow, lp(top = 10))
        subLine = text("", 14f, MUTED)
        status.addView(subLine, lp(top = 4))
        errLine = text("", 13f, AMBER)
        status.addView(errLine, lp(top = 10))
        col.addView(status)

        // ---------- account ----------
        col.addView(section("Dexcom account"))
        val acct = card()

        // signed-in summary (credentials never shown)
        acctSummary = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatar = text("", 18f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(ACCENT, 100)
        }
        acctSummary.addView(avatar, LinearLayout.LayoutParams(dp(44), dp(44)))
        val sumTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
        acctSummaryName = text("", 15f, TEXT, bold = true).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        acctSummaryRegion = text("", 12f, MUTED)
        sumTexts.addView(acctSummaryName); sumTexts.addView(acctSummaryRegion)
        acctSummary.addView(sumTexts, LinearLayout.LayoutParams(0, -2, 1f))
        acctSummary.addView(text("Change", 14f, ACCENT, bold = true).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(Color.argb(40, 59, 130, 246), 100)
            isClickable = true
            setOnClickListener { showAccountForm(true) }
        })
        acct.addView(acctSummary)

        // sign-in form
        acctForm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        acctForm.addView(text(
            "Sign in with the Dexcom account of the person wearing the sensor — not a Follow account. " +
                "Dexcom Share must be turned on, with at least one follower.", 13f, MUTED
        ).apply { setLineSpacing(0f, 1.15f) })
        acctForm.addView(label("Username, email, or phone"), lp(top = 16))
        user = field("name@example.com", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        acctForm.addView(user, lp(top = 6))
        acctForm.addView(label("Password"), lp(top = 14))
        val passBox = android.widget.FrameLayout(this)
        pass = field("Password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
            setPadding(dp(14), dp(13), dp(56), dp(13))
        }
        passBox.addView(pass, android.widget.FrameLayout.LayoutParams(-1, -2))
        eye = text("Show", 13f, ACCENT, bold = true).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            setOnClickListener { togglePassword() }
        }
        passBox.addView(eye, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        acctForm.addView(passBox, lp(top = 6))
        acctForm.addView(label("Account region"), lp(top = 14))
        region = Segmented(listOf("US", "Outside US", "Japan"), p.region) {}
        acctForm.addView(region.view, lp(top = 6))
        acctCancel = text("Cancel", 14f, MUTED, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
            isClickable = true
            setOnClickListener { showAccountForm(false) }
        }
        acctForm.addView(acctCancel, lp(top = 4))
        acct.addView(acctForm)
        col.addView(acct)
        renderAccount(avatar)

        // ---------- alarm ----------
        col.addView(section("Alarm"))
        val alarm = card()
        alarm.addView(label("Units"))
        units = Segmented(listOf("mg/dL", "mmol/L"), p.units) { old, new -> convertThreshold(old, new) }
        alarm.addView(units.view, lp(top = 6))

        val two = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val c1 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        thresholdLabel = label("Low alarm below")
        c1.addView(thresholdLabel)
        threshold = field("70", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText(p.fmt(p.threshold)) }
        c1.addView(threshold, lp(top = 6))
        val c2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c2.addView(label("Repeat after (min)"))
        snooze = field("15", InputType.TYPE_CLASS_NUMBER).apply { setText(p.snoozeMin.toString()) }
        c2.addView(snooze, lp(top = 6))
        two.addView(c1, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
        two.addView(c2, LinearLayout.LayoutParams(0, -2, 1f))
        alarm.addView(two, lp(top = 16))
        urgentNote = text("", 12f, MUTED)
        alarm.addView(urgentNote, lp(top = 8))

        alarm.addView(divider(), lp(top = 16))
        highOn = styledSwitch(p.highEnabled).apply { setOnCheckedChangeListener { _, on -> setEnabledLook(highFields, on) } }
        alarm.addView(toggleRow("High alarm", "Also ring when glucose goes high", highOn), lp(top = 4))
        highFields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val h1 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        highLabel = label("Alarm above")
        h1.addView(highLabel)
        highThreshold = field("250", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText(p.fmt(p.highThreshold)) }
        h1.addView(highThreshold, lp(top = 6))
        val h2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        h2.addView(label("Repeat after (min)"))
        highSnooze = field("60", InputType.TYPE_CLASS_NUMBER).apply { setText(p.highSnoozeMin.toString()) }
        h2.addView(highSnooze, lp(top = 6))
        highFields.addView(h1, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
        highFields.addView(h2, LinearLayout.LayoutParams(0, -2, 1f))
        alarm.addView(highFields, lp(top = 4))
        setEnabledLook(highFields, p.highEnabled)

        alarm.addView(divider(), lp(top = 16))
        val staleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val staleTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        staleTexts.addView(text("No-data alarm", 15f, TEXT, bold = true))
        staleTexts.addView(text("Ring if readings stop (internet or sensor issue)", 12f, MUTED))
        staleRow.addView(staleTexts, LinearLayout.LayoutParams(0, -2, 1f))
        staleOn = Switch(this).apply {
            isChecked = p.staleEnabled
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, Color.parseColor("#C9CFD6")))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(ACCENT, FIELD_STROKE))
            setOnCheckedChangeListener { _, on -> staleMin.isEnabled = on; staleMin.alpha = if (on) 1f else 0.4f }
        }
        staleRow.addView(staleOn)
        alarm.addView(staleRow, lp(top = 16))
        alarm.addView(label("Ring after no data for (min)"), lp(top = 12))
        staleMin = field("30", InputType.TYPE_CLASS_NUMBER).apply { setText(p.staleMin.toString()) }
        staleMin.isEnabled = p.staleEnabled; staleMin.alpha = if (p.staleEnabled) 1f else 0.4f
        alarm.addView(staleMin, lp(top = 6))
        col.addView(alarm)

        // ---------- sound ----------
        col.addView(section("Alarm sound"))
        val snd = card(padV = 6)
        val soundRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14)); isClickable = true
            setOnClickListener { pickRingtone() }
        }
        val soundTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        soundTexts.addView(text("Sound", 15f, TEXT, bold = true))
        soundName = text(p.soundName, 13f, MUTED)
        soundTexts.addView(soundName)
        soundRow.addView(soundTexts, LinearLayout.LayoutParams(0, -2, 1f))
        soundRow.addView(text("Change  ›", 13f, ACCENT, bold = true))
        snd.addView(soundRow)
        snd.addView(divider())
        val fileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14)); isClickable = true
            setOnClickListener { pickFile() }
        }
        fileRow.addView(text("Use an audio file from this phone", 14f, TEXT), LinearLayout.LayoutParams(0, -2, 1f))
        fileRow.addView(text("Browse  ›", 13f, ACCENT, bold = true))
        snd.addView(fileRow)
        snd.addView(divider())

        val volHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        volHead.addView(text("Volume", 15f, TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        volLabel = text("", 15f, TEXT, bold = true)
        volHead.addView(volLabel)
        snd.addView(volHead)
        val seek = SeekBar(this).apply {
            max = 18 // 10% .. 100% in 5% steps
            progress = ((p.volumePct - 10) / 5).coerceIn(0, 18)
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(FIELD_STROKE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) {
                    p.volumePct = 10 + v * 5
                    renderVolume()
                    if (previewPlayer != null) AlarmSound.setStreamVolume(this@MainActivity, p.volumePct)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        snd.addView(seek, lp(top = 8))
        volWarn = text("Low volume may not wake you up.", 12f, AMBER)
        snd.addView(volWarn, lp(top = 2))
        renderVolume()
        snd.addView(divider(), lp(top = 14))

        snd.addView(switchRow("Gradually increase", "Starts soft, reaches full volume in 30 seconds", p.ascending) { p.ascending = it })
        snd.addView(divider())
        snd.addView(switchRow("Vibrate", "Vibrates along with the sound", p.vibrate) { p.vibrate = it })
        snd.addView(divider())
        previewBtn = outlineButton("▶  Preview sound", TEXT) { togglePreview() }
        snd.addView(previewBtn, lp(top = 14))
        snd.addView(View(this), LinearLayout.LayoutParams(-1, dp(12)))
        col.addView(snd)

        // ---------- actions ----------
        col.addView(primaryButton("Save & Start Monitoring") { saveAndStart() }, lp(top = 20))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(outlineButton("Test Alarm", TEXT) { MonitorService.send(this, MonitorService.ACTION_TEST) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
        actions.addView(outlineButton("Stop Monitoring", RED) {
            MonitorService.send(this, MonitorService.ACTION_STOP)
            handler.postDelayed({ renderStatus() }, 500)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(actions, lp(top = 12))

        // ---------- checklist ----------
        col.addView(section("Setup checklist"))
        val list = card(padV = 6)
        list.addView(checkRow("Notifications", "Lets the alarm and status appear", ::notifOk) { askNotifications() })
        list.addView(divider())
        list.addView(checkRow("Battery: Unrestricted", "Keeps monitoring running overnight", ::batteryOk) { askBattery() })
        list.addView(divider())
        list.addView(checkRow("Full-screen alarm", "Shows the alarm over the lock screen", ::fullOk) { askFullScreen() })
        list.addView(divider())
        list.addView(checkRow("Exact alarms", "Checks for new readings on time", ::exactOk) { askExact() })
        col.addView(list)

        // ---------- tips ----------
        col.addView(section("Samsung tips"))
        val tips = card()
        listOf(
            "Settings › Battery › Background usage limits: add GlucoWake to Never sleeping apps.",
            "Do Not Disturb: keep Alarms allowed. GlucoWake rings on the alarm channel at full volume, even on silent.",
            "An alarm-clock icon in the status bar is normal — GlucoWake uses it to wake itself every 5 minutes.",
            "Tap Test Alarm with the phone on silent and the screen locked before relying on it overnight.",
        ).forEachIndexed { i, s ->
            tips.addView(text("•  $s", 13f, MUTED).apply { setLineSpacing(0f, 1.15f) }, lp(top = if (i == 0) 0 else 10))
        }
        col.addView(tips)

        col.addView(text(
            "Dosing decisions should not be made based on this device. The user should follow instructions on the continuous glucose monitoring system. " +
                "This device is not intended to replace self-monitoring practices as advised by a physician.\n\n" +
                "GlucoWake is free, open-source software provided as is, with no warranty. Keep Dexcom's own alerts on. " +
                "It reads data from Dexcom Share, an unofficial service that may change or stop working without notice. Not affiliated with Dexcom.",
            12f, MUTED
        ).apply { gravity = Gravity.CENTER; alpha = 0.8f; setLineSpacing(0f, 1.15f) }, lp(top = 24))

        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; clipToPadding = true; addView(col) }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(scroll)
        updateUnitLabels()

        if (Build.VERSION.SDK_INT >= 33 && !notifOk()) askNotifications()
    }

    override fun onResume() {
        super.onResume()
        renderChecks()
        handler.post(refresher)
    }

    override fun onPause() { handler.removeCallbacks(refresher); stopPreview(); super.onPause() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_RINGTONE -> {
                @Suppress("DEPRECATION")
                val uri: Uri? = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                if (uri == null || RingtoneManager.isDefault(uri)) {
                    p.soundUri = ""; p.soundName = "Default alarm"
                } else {
                    p.soundUri = uri.toString()
                    p.soundName = RingtoneManager.getRingtone(this, uri)?.getTitle(this) ?: "Custom sound"
                }
            }
            REQ_FILE -> {
                val uri = data.data ?: return
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                p.soundUri = uri.toString()
                p.soundName = displayName(uri) ?: "Audio file"
            }
        }
        soundName.text = p.soundName
        if (previewPlayer != null) { stopPreview(); togglePreview() }
    }

    // ================================================================= sound

    private fun pickRingtone() {
        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Alarm sound")
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, AlarmSound.defaultUri())
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, AlarmSound.chosenUri(p))
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_RINGTONE)
        } catch (_: Exception) { pickFile() }
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_FILE)
        } catch (_: Exception) { toast("No file picker available") }
    }

    private fun displayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
        }
    } catch (_: Exception) { null }

    private fun renderVolume() {
        volLabel.text = "${p.volumePct}%"
        volWarn.visibility = if (p.volumePct < 50) View.VISIBLE else View.GONE
    }

    private fun togglePreview() {
        if (previewPlayer != null) { stopPreview(); return }
        if (MonitorService.ringing) { toast("The alarm is ringing right now"); return }
        previewSavedVol = AlarmSound.setStreamVolume(this, p.volumePct)
        previewPlayer = AlarmSound.start(this, AlarmSound.chosenUri(p), wake = false)
        if (previewPlayer == null) {
            AlarmSound.restoreStreamVolume(this, previewSavedVol); previewSavedVol = -1
            toast("Couldn't play this sound"); return
        }
        previewBtn.text = "■  Stop preview"
        handler.postDelayed(stopPreviewLater, 10_000)
    }

    private fun stopPreview() {
        handler.removeCallbacks(stopPreviewLater)
        if (previewPlayer == null) return
        AlarmSound.stop(previewPlayer)
        previewPlayer = null
        AlarmSound.restoreStreamVolume(this, previewSavedVol)
        previewSavedVol = -1
        if (::previewBtn.isInitialized) previewBtn.text = "▶  Preview sound"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = renderChecks()

    // ================================================================= logic

    private fun parseMgdl(e: EditText, unitsIdx: Int): Int? {
        val raw = e.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: return null
        return if (unitsIdx == 1) (raw * 18.0).roundToInt() else raw.roundToInt()
    }

    private fun showMg(e: EditText, mg: Int?, unitsIdx: Int) {
        if (mg != null) e.setText(if (unitsIdx == 1) String.format(Locale.US, "%.1f", mg / 18.0) else mg.toString())
    }

    private fun convertThreshold(oldUnits: Int, newUnits: Int) {
        showMg(threshold, parseMgdl(threshold, oldUnits), newUnits)
        showMg(highThreshold, parseMgdl(highThreshold, oldUnits), newUnits)
        updateUnitLabels()
    }

    private fun updateUnitLabels() {
        val u = if (units.selected == 1) "mmol/L" else "mg/dL"
        thresholdLabel.text = "Low alarm below ($u)"
        highLabel.text = "Alarm above ($u)"
        val urgent = if (units.selected == 1) String.format(Locale.US, "%.1f", p.urgent / 18.0) else p.urgent.toString()
        urgentNote.text = "Below $urgent $u it rings right away, even during the repeat wait."
    }

    // ---- account card ----
    private var avatarView: TextView? = null

    private fun renderAccount(avatar: TextView? = avatarView) {
        avatarView = avatar
        val has = p.username.isNotEmpty() && p.password.isNotEmpty()
        acctSummaryName.text = maskAccount(p.username)
        acctSummaryRegion.text = "Signed in · " + listOf("United States", "Outside US", "Japan")[p.region.coerceIn(0, 2)]
        avatar?.text = p.username.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        showAccountForm(!has)
    }

    private fun showAccountForm(show: Boolean) {
        val has = p.username.isNotEmpty() && p.password.isNotEmpty()
        acctSummary.visibility = if (show) View.GONE else View.VISIBLE
        acctForm.visibility = if (show) View.VISIBLE else View.GONE
        acctCancel.visibility = if (show && has) View.VISIBLE else View.GONE
        if (show) {
            user.setText(p.username)
            pass.setText("")
            pass.hint = if (has) "Leave blank to keep current password" else "Password"
            region.select(p.region)
        } else {
            user.setText(""); pass.setText("")
            hideKeyboard()
        }
    }

    private fun togglePassword() {
        passVisible = !passVisible
        pass.transformationMethod = if (passVisible) null else android.text.method.PasswordTransformationMethod.getInstance()
        pass.setSelection(pass.text.length)
        eye.text = if (passVisible) "Hide" else "Show"
    }

    private fun hideKeyboard() {
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        currentFocus?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    private fun setEnabledLook(v: LinearLayout, on: Boolean) {
        v.alpha = if (on) 1f else 0.4f
        fun walk(x: View) { x.isEnabled = on; if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i)) }
        walk(v)
    }

    private fun saveAndStart() {
        val mg = parseMgdl(threshold, units.selected)
        if (mg == null || mg !in 40..250) { toast("Enter a valid low alarm level (40–250 mg/dL / 2.2–13.9 mmol/L)"); return }
        val highMg = parseMgdl(highThreshold, units.selected)
        if (highOn.isChecked && (highMg == null || highMg !in 120..400)) { toast("Enter a valid high alarm level (120–400 mg/dL / 6.7–22.2 mmol/L)"); return }
        if (highOn.isChecked && highMg!! <= mg + 20) { toast("The high alarm must be well above the low alarm"); return }

        val editing = acctForm.visibility == View.VISIBLE
        if (editing) {
            val newUser = user.text.toString().trim()
            val newPass = pass.text.toString()
            val keepPass = newPass.isEmpty() && newUser == p.username && p.password.isNotEmpty()
            if (newUser.isEmpty() || (newPass.isEmpty() && !keepPass)) { toast("Enter the Dexcom username and password"); return }
            p.username = newUser
            if (!keepPass) p.password = newPass
            p.region = region.selected
        }
        if (p.username.isEmpty() || p.password.isEmpty()) { toast("Sign in to a Dexcom account first"); return }

        p.units = units.selected
        p.threshold = mg
        p.snoozeMin = snooze.text.toString().toIntOrNull()?.coerceIn(5, 120) ?: 15
        p.highEnabled = highOn.isChecked
        if (highMg != null && highMg in 120..400) p.highThreshold = highMg
        p.highSnoozeMin = highSnooze.text.toString().toIntOrNull()?.coerceIn(15, 240) ?: 60
        p.staleEnabled = staleOn.isChecked
        p.staleMin = staleMin.text.toString().toIntOrNull()?.coerceIn(15, 240) ?: 30
        p.sessionId = null
        p.authFailed = false
        p.lastError = ""
        p.snoozeUntil = 0
        p.highSnoozeUntil = 0
        p.staleSnoozeUntil = 0
        p.startedAt = System.currentTimeMillis()
        p.running = true

        renderAccount()
        MonitorService.send(this, MonitorService.ACTION_START)
        toast("Monitoring started")
        renderStatus()
        handler.postDelayed({ renderStatus() }, 4000)
    }

    private fun renderStatus() {
        val running = p.running
        pill.text = if (running) "●  Monitoring" else "○  Stopped"
        pill.setTextColor(if (running) GREEN else MUTED)
        pill.background = rounded(if (running) Color.argb(40, 34, 197, 94) else Color.argb(30, 139, 149, 163), 100)

        if (p.lastReadingTime > 0) {
            bigValue.text = p.fmt(p.lastValue)
            bigUnit.text = "${p.unitLabel}  ${Trend.arrow(p.lastTrend)}"
            val stale = minutesAgo(p.lastReadingTime) > 15
            bigValue.setTextColor(when {
                stale -> MUTED
                p.lastValue < p.threshold -> RED
                p.highEnabled && p.lastValue >= p.highThreshold -> AMBER
                else -> TEXT
            })
            subLine.text = "${agoText(p.lastReadingTime)}  ·  alarms: < ${p.fmt(p.threshold)}" +
                (if (p.highEnabled) "  > ${p.fmt(p.highThreshold)}" else "")
        } else {
            bigValue.text = "--"
            bigValue.setTextColor(MUTED)
            bigUnit.text = p.unitLabel
            subLine.text = if (running) "Waiting for the first reading…" else "Sign in below and tap Save & Start."
        }
        errLine.text = p.lastError
        errLine.visibility = if (p.lastError.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderChecks() {
        for ((chip, ok) in checks) {
            val good = ok()
            chip.text = if (good) "✓  Done" else "Fix  ›"
            chip.setTextColor(if (good) GREEN else ACCENT)
            chip.background = rounded(if (good) Color.argb(36, 34, 197, 94) else Color.argb(40, 59, 130, 246), 100)
        }
    }

    // ---- permission checks ----
    private fun notifOk() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    private fun batteryOk() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    private fun fullOk() = Build.VERSION.SDK_INT < 34 || getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
    private fun exactOk() = getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notifOk()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1); return
        }
        safeStart(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    @Suppress("BatteryLife")
    private fun askBattery() = safeStart(
        if (!batteryOk()) Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    )

    private fun askFullScreen() = safeStart(
        if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))
        else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )

    private fun askExact() = safeStart(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))

    private fun safeStart(i: Intent) {
        try { startActivity(i) } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    // ================================================================= UI kit

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun rounded(color: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private fun section(s: String) = text(s.uppercase(), 12f, MUTED, bold = true).apply {
        letterSpacing = 0.12f
        setPadding(dp(4), dp(28), 0, dp(10))
    }

    private fun label(s: String) = text(s, 13f, MUTED)

    private fun card(padV: Int = 18) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 18, STROKE)
        setPadding(dp(18), dp(padV), dp(18), dp(padV))
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(STROKE)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
    }

    private fun field(hint: String, type: Int) = EditText(this).apply {
        this.hint = hint
        inputType = type
        isSingleLine = true
        textSize = 16f
        setTextColor(TEXT)
        setHintTextColor(Color.parseColor("#4B5563"))
        background = rounded(FIELD, 12, FIELD_STROKE)
        setPadding(dp(14), dp(13), dp(14), dp(13))
    }

    private fun primaryButton(s: String, onClick: () -> Unit) = text(s, 16f, Color.WHITE, bold = true).apply {
        gravity = Gravity.CENTER
        background = rounded(ACCENT, 14)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun outlineButton(s: String, color: Int, onClick: () -> Unit) = text(s, 15f, color, bold = true).apply {
        gravity = Gravity.CENTER
        background = rounded(CARD, 14, FIELD_STROKE)
        setPadding(dp(12), dp(14), dp(12), dp(14))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun checkRow(title: String, sub: String, ok: () -> Boolean, fix: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
            isClickable = true
            setOnClickListener { fix() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title, 15f, TEXT, bold = true))
        texts.addView(text(sub, 12f, MUTED))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val chip = text("", 12f, ACCENT, bold = true).apply { setPadding(dp(12), dp(6), dp(12), dp(6)) }
        row.addView(chip)
        checks += chip to ok
        return row
    }

    private fun toggleRow(title: String, sub: String, sw: Switch): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title, 15f, TEXT, bold = true))
        texts.addView(text(sub, 12f, MUTED))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(sw)
        return row
    }

    private fun switchRow(title: String, sub: String, initial: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title, 15f, TEXT, bold = true))
        texts.addView(text(sub, 12f, MUTED))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(styledSwitch(initial).apply { setOnCheckedChangeListener { _, on -> onChange(on) } })
        return row
    }

    private fun styledSwitch(initial: Boolean) = Switch(this).apply {
        isChecked = initial
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, Color.parseColor("#C9CFD6")))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(ACCENT, FIELD_STROKE))
    }

    companion object {
        private const val REQ_RINGTONE = 10
        private const val REQ_FILE = 11
    }

    /** Simple segmented control. */
    inner class Segmented(options: List<String>, initial: Int, private val onChange: (old: Int, new: Int) -> Unit) {
        constructor(options: List<String>, initial: Int, onSelect: (Int) -> Unit) :
            this(options, initial, { _: Int, n: Int -> onSelect(n) })

        var selected = initial.coerceIn(0, options.size - 1); private set
        private val items = mutableListOf<TextView>()
        val view = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(FIELD, 12, FIELD_STROKE)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        init {
            options.forEachIndexed { i, s ->
                val t = text(s, 14f, MUTED, bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(10), dp(6), dp(10))
                    isClickable = true
                    setOnClickListener {
                        if (i != selected) {
                            val old = selected
                            selected = i
                            paint()
                            onChange(old, i)
                        }
                    }
                }
                items += t
                view.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            }
            paint()
        }

        fun select(i: Int) { selected = i.coerceIn(0, items.size - 1); paint() }

        private fun paint() = items.forEachIndexed { i, t ->
            val on = i == selected
            t.setTextColor(if (on) Color.WHITE else MUTED)
            t.background = if (on) rounded(ACCENT, 9) else null
        }
    }
}
