package com.tvhub

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Calendar

class LauncherActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var grid: LinearLayout
    private lateinit var greeting: TextView
    private lateinit var pill: TextView
    private lateinit var qr: ImageView
    private lateinit var urlTxt: TextView
    private var showAll = false
    private var asked = false
    private var lastUrl = ""

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun c(s: String) = Color.parseColor(s)

    private fun box(fill: String, stroke: String, strokeDp: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(c(fill))
        setStroke(dp(strokeDp), c(stroke))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        buildUi()
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(c("#0E1330"), c("#171A4A"), c("#0F3350")))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(56), dp(36), dp(56), dp(28))
            clipChildren = false
            clipToPadding = false
        }
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        // Header: greeting + clock on the left, protection status on the right.
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        greeting = TextView(this).apply { setTextColor(c("#F4F2FF")); textSize = 34f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        val clock = TextClock(this).apply {
            format24Hour = "EEEE d MMMM   HH:mm"; format12Hour = "EEEE d MMMM   h:mm a"
            setTextColor(c("#9AA0D0")); textSize = 18f
        }
        left.addView(greeting); left.addView(clock)
        header.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        pill = TextView(this).apply {
            textSize = 17f; setTextColor(c("#0E1330")); gravity = Gravity.CENTER
            setPadding(dp(22), dp(12), dp(22), dp(12))
            isFocusable = true; isClickable = true
            setOnClickListener { if (Hub.vpnUp) Hub.setProtection(false) else ensureProtection(true); refresh() }
            setOnFocusChangeListener { v, f -> v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(120).start() }
        }
        header.addView(pill)
        content.addView(header)

        // Body: apps on the left, QR card on the right.
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; setPadding(dp(8), dp(14), dp(8), dp(14)) }
        val scroll = ScrollView(this).apply { clipChildren = false; clipToPadding = false; isVerticalScrollBarEnabled = false; addView(grid) }
        body.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = box("#1A2060", "#2A3170", 1, 22)
            setPadding(dp(22), dp(22), dp(22), dp(18))
        }
        card.addView(TextView(this).apply { text = "Use your phone as the remote"; setTextColor(c("#F4F2FF")); textSize = 17f; gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
        qr = ImageView(this).apply { background = box("#FFFFFF", "#FFFFFF", 0, 12); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        card.addView(qr, LinearLayout.LayoutParams(dp(200), dp(200)).apply { topMargin = dp(14) })
        card.addView(TextView(this).apply { text = "Point your phone camera here.\nSame Wi‑Fi as this TV."; setTextColor(c("#9AA0D0")); textSize = 14f; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) })
        urlTxt = TextView(this).apply { setTextColor(c("#6C74B8")); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        card.addView(urlTxt)
        body.addView(card, LinearLayout.LayoutParams(dp(260), -2).apply { leftMargin = dp(32); topMargin = dp(14) })

        content.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
        setContentView(root)
    }

    private fun bg(focused: Boolean) =
        if (focused) box("#3A3F8F", "#FFFFFF", 3, 18) else box("#1A2060", "#2A3170", 1, 18)

    private fun tile(label: String, icon: Drawable?, glyph: String?, onClick: () -> Unit): View {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            isFocusable = true; isClickable = true
            setPadding(dp(10), dp(14), dp(10), dp(10))
            background = bg(false)
            setOnClickListener { onClick() }
            setOnFocusChangeListener { view, f ->
                view.background = bg(f)
                view.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(120).start()
            }
        }
        if (icon != null) {
            v.addView(ImageView(this).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(60), dp(60)))
        } else {
            v.addView(TextView(this).apply { text = glyph; textSize = 36f; setTextColor(c("#4DF0C2")); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(60), dp(60)))
        }
        v.addView(TextView(this).apply {
            text = label; setTextColor(c("#F4F2FF")); textSize = 15f; gravity = Gravity.CENTER
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0)
        })
        return v
    }

    private fun buildGrid() {
        grid.removeAllViews()
        val pm = packageManager
        val all = Hub.apps()
        val pins = Hub.pinned(all)
        val list = if (showAll) all else all.filter { it.pkg in pins }
        val items = ArrayList<View>()
        for (a in list) {
            val icon = try { pm.getApplicationIcon(a.pkg) } catch (_: Exception) { null }
            items.add(tile(a.label, icon, "•") { Hub.launch(a.pkg) })
        }
        if (showAll) {
            items.add(tile("Back", null, "←") { showAll = false; buildGrid() })
        } else {
            items.add(tile("All apps", null, "▦") { showAll = true; buildGrid() })
            items.add(tile("Settings", null, "⚙") { startActivity(Intent(Settings.ACTION_SETTINGS)) })
        }
        for (chunk in items.chunked(4)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
            for (t in chunk) row.addView(t, LinearLayout.LayoutParams(0, dp(130), 1f).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            repeat(4 - chunk.size) { row.addView(View(this), LinearLayout.LayoutParams(0, dp(130), 1f).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) }) }
            grid.addView(row)
        }
        grid.post { ((grid.getChildAt(0) as? ViewGroup)?.getChildAt(0))?.requestFocus() }
    }

    private fun refresh() {
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        greeting.text = when { hr < 5 -> "Late night"; hr < 12 -> "Good morning"; hr < 18 -> "Good afternoon"; else -> "Good evening" }
        if (Hub.vpnUp) {
            pill.text = "Ads blocked: %,d".format(Hub.blocked.get())
            pill.background = box("#4DF0C2", "#4DF0C2", 0, 28)
        } else {
            pill.text = "Protection is off. Press OK to turn on"
            pill.background = box("#FFC247", "#FFC247", 0, 28)
        }
        val u = Hub.url()
        if (u != lastUrl) {
            lastUrl = u
            qr.setImageBitmap(qrBitmap(u))
            urlTxt.text = u.substringBefore("?")
        }
    }

    private fun qrBitmap(text: String): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf<EncodeHintType, Any>(EncodeHintType.MARGIN to 0))
        val w = m.width
        val bmp = Bitmap.createBitmap(w, m.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until w) for (y in 0 until m.height) bmp.setPixel(x, y, if (m.get(x, y)) Color.parseColor("#0E1330") else Color.WHITE)
        return Bitmap.createScaledBitmap(bmp, 480, 480, false)
    }

    private fun ensureProtection(force: Boolean = false) {
        if (!force && (!Hub.wanted || Hub.vpnUp)) return
        Hub.wanted = true
        val i = VpnService.prepare(this)
        if (i != null) {
            if (force || !asked) { asked = true; startActivityForResult(i, 7) }
        } else startService(Intent(this, DnsVpnService::class.java))
    }

    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        if (req == 7 && res == RESULT_OK) startService(Intent(this, DnsVpnService::class.java))
    }

    private val tick = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 2000) }
    }

    private fun remoteKey(k: String) {
        runOnUiThread {
            val dir = when (k) { "up" -> View.FOCUS_UP; "down" -> View.FOCUS_DOWN; "left" -> View.FOCUS_LEFT; "right" -> View.FOCUS_RIGHT; else -> -1 }
            when {
                dir != -1 -> {
                    val f = currentFocus
                    if (f == null) ((grid.getChildAt(0) as? ViewGroup)?.getChildAt(0))?.requestFocus()
                    else f.focusSearch(dir)?.requestFocus(dir)
                }
                k == "ok" -> currentFocus?.performClick()
                k == "back" -> onBackPressed()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Hub.onKey = { remoteKey(it) }
        buildGrid()
        ensureProtection()
        Hub.keepAlive()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(tick)
        Hub.onKey = null
    }

    override fun onNewIntent(i: Intent?) {
        super.onNewIntent(i)
        if (showAll) { showAll = false; buildGrid() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (showAll) { showAll = false; buildGrid() }
        // This is the home screen: Back does nothing otherwise.
    }
}
