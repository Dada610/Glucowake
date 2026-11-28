package app.glucowake

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Full-screen alarm shown over the lock screen while ringing. */
class AlarmActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var kicker: TextView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var root: LinearLayout
    private var paintedHigh: Boolean? = null

    private fun paintBackground(high: Boolean) {
        if (paintedHigh == high) return
        paintedHigh = high
        val (a, b) = if (high) "#7C2D12" to "#431407" else "#7F1D1D" to "#450A0A"
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor(a), Color.parseColor(b)))
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!MonitorService.ringing) { finish(); return }
            kicker.text = when (MonitorService.reason) {
                MonitorService.Companion.Reason.STALE -> "SIGNAL ALERT"
                MonitorService.Companion.Reason.TEST -> "TEST"
                MonitorService.Companion.Reason.HIGH -> "HIGH GLUCOSE"
                else -> "LOW GLUCOSE"
            }
            paintBackground(MonitorService.reason == MonitorService.Companion.Reason.HIGH)
            title.text = MonitorService.alarmTitle
            body.text = MonitorService.alarmText
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#7F1D1D"), Color.parseColor("#450A0A"))
            )
            setPadding(dp(28), dp(48), dp(28), dp(48))
        }
        kicker = TextView(this).apply {
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 14f
            letterSpacing = 0.25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 40f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        }
        body = TextView(this).apply {
            setTextColor(Color.parseColor("#FECACA"))
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(56))
        }
        val stop = TextView(this).apply {
            text = "I'm awake — Stop alarm"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#7F1D1D"))
            background = GradientDrawable().apply {
                cornerRadius = dp(32).toFloat()
                setColor(Color.WHITE)
            }
            setPadding(dp(24), dp(22), dp(24), dp(22))
            isClickable = true
            setOnClickListener {
                MonitorService.send(this@AlarmActivity, MonitorService.ACTION_DISMISS)
                finish()
            }
        }
        root.addView(kicker)
        root.addView(title)
        root.addView(body)
        root.addView(stop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(dp(28) + b.left, dp(48) + b.top, dp(28) + b.right, dp(48) + b.bottom)
            insets
        }
        setContentView(root)
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }

    @Deprecated("Back must not silence the alarm")
    override fun onBackPressed() { /* only the stop button silences it */ }
}
