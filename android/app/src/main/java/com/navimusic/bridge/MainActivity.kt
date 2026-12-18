package com.navimusic.bridge

import com.navimusic.ytm.R
import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bảng màu kiểu Nothing: đen / trắng / xám, chỉ dùng đỏ cho lỗi. */
class Pal(val dark: Boolean) {
    private fun c(h: String) = Color.parseColor(h)
    val bg = c(if (dark) "#000000" else "#EDEDED")
    val header = bg
    val card = c(if (dark) "#121212" else "#FFFFFF")
    val cardAlt = c(if (dark) "#1E1E1E" else "#E6E6E6")
    val stroke = c(if (dark) "#2A2A2A" else "#D9D9D9")
    val text = c(if (dark) "#F5F5F5" else "#0A0A0A")
    val sub = c(if (dark) "#8C8C8C" else "#7A7A7A")
    val accent = text
    val onAccent = c(if (dark) "#000000" else "#FFFFFF")
    val ok = text
    val good = c("#2BD36B")
    val bad = c("#E0222B")
    val warn = sub
}

class MainActivity : Activity() {
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var pal: Pal
    private val h = Handler(Looper.getMainLooper())
    private var curTab = 0
    private val pages = ArrayList<ScrollView>()
    private val tabViews = ArrayList<LinearLayout>()
    private val tabIcons = ArrayList<NIconView>()
    private fun t(s: String) = I18n.t(s)
    private val MONO: Typeface = Typeface.create("monospace", Typeface.NORMAL)
    private val MONO_B: Typeface = Typeface.create("monospace", Typeface.BOLD)

    // ---- header ghim ----
    private lateinit var hdrRunBtn: TextView
    private val hdrDotViews = ArrayList<StatusDot>()

    // ---- tab Thiết lập ----
    private class TileSpec(val icon: String, val label: String, val state: (() -> Int)?, val onClick: () -> Unit)
    private class TileRef(val dot: StatusDot?, val fn: (() -> Int)?)
    private val tileRefs = ArrayList<TileRef>()
    private class AppDef(val title: String, val icon: String, val body: LinearLayout, val info: String?)
    private val mainApps = ArrayList<AppDef>()
    private val apiApps = ArrayList<AppDef>()
    private var regList = mainApps
    private val allDots = ArrayList<StatusDot>()
    private var dotAnim: android.animation.ValueAnimator? = null
    private val apiRes = HashMap<String, TextView>()
    private val useBtns = HashMap<String, TextView>()
    private var devOn = false
    private val tvDev = ArrayList<TextView>()

    // ---- tab API ----
    private lateinit var etMbToken: EditText
    private lateinit var etMbStyle: EditText
    private lateinit var etGKey: EditText
    private lateinit var etLimit: EditText
    private lateinit var tvUsage: TextView

    // ---- tab Chính ----
    private lateinit var etDest: EditText
    private lateinit var tvA11yStatus: TextView
    private lateinit var tvGpsStatus: TextView
    private lateinit var tvMusicStatus: TextView
    private lateinit var etName: EditText
    private lateinit var etF1: EditText
    private lateinit var etF2: EditText
    private lateinit var tvRouteInfo: TextView
    private lateinit var rotSeg: List<TextView>
    private lateinit var tvAod: TextView
    private var swPopup: Switch? = null
    private lateinit var batView: BatView
    private lateinit var tvBat: TextView
    private lateinit var aodList: LinearLayout
    private lateinit var etAodUrl: EditText
    private lateinit var btnAodNow: TextView
    private var aodListSig = ""

    private val tick = object : Runnable {
        override fun run() {
            try {
                refreshHeader(); refreshSetup(); refreshMain(); refreshUpd()
                if (curTab == 1) refreshApi()
                if (devOn && curTab == 4) refreshDev()
            } catch (_: Throwable) {}
            h.postDelayed(this, 1000)
        }
    }

    // =====================================================================================
    //                                      KHỞI TẠO
    // =====================================================================================
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        devOn = Prefs.bool(this, "dev", false)
        pal = Pal(resolveDark())
        applyWindowColors()
        curTab = savedInstanceState?.getInt("tab", 0) ?: 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        root.addView(buildHeader(), lp(MATCH, WRAP))
        val frame = FrameLayout(this)
        pages.add(buildSetupPage())
        pages.add(buildApiPage())
        pages.add(buildMainPage())
        pages.add(buildSettingsPage())
        if (devOn) pages.add(buildDevPage())
        if (curTab >= pages.size) curTab = 0
        for (p in pages) frame.addView(p, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(frame, lp(MATCH, 0, 1f))
        root.addView(buildTabBar(), lp(MATCH, WRAP))
        setContentView(root)

        selectTab(curTab)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", curTab)
    }

    override fun onResume() {
        super.onResume(); h.post(tick); startDots()
        if (Prefs.bool(this, "upd_check", true) && Updater.token(this).isNotEmpty() && System.currentTimeMillis() - Prefs.long(this, "upd_at") > 3600_000L)
            Thread { Updater.check(this, false) }.start()           // mở app: kiểm tra nếu lần trước đã hơn 1 giờ
    }
    override fun onPause() { super.onPause(); saveSettings(); h.removeCallbacks(tick); dotAnim?.cancel() }

    private fun startDots() {
        dotAnim?.cancel()
        dotAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1800
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { a ->
                val v = a.animatedValue as Float
                for (d in allDots) { d.phase = v; d.invalidate() }
            }
            start()
        }
    }

    private fun newDot(): StatusDot {
        val d = StatusDot(this)
        d.good = pal.good; d.bad = pal.bad; d.idle = pal.sub
        allDots.add(d)
        return d
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshSetup()
    }

    // =====================================================================================
    //                                   TIỆN ÍCH GIAO DIỆN
    // =====================================================================================
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
    private fun toast(m: String) = Toast.makeText(this, t(m), Toast.LENGTH_LONG).show()
    private fun yn(b: Boolean) = if (b) "✓" else "✗"

    private fun rounded(fill: Int, radius: Int, stroke: Int = 0, strokeW: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (strokeW > 0) setStroke(dp(strokeW), stroke)
    }

    private fun oval(fill: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }

    private fun resolveDark(): Boolean = when (Prefs.str(this, "theme", "system")) {
        "dark" -> true
        "light" -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    @Suppress("DEPRECATION")
    private fun applyWindowColors() {
        window.statusBarColor = pal.header
        window.navigationBarColor = pal.card
        var f = window.decorView.systemUiVisibility
        f = if (!pal.dark) {
            f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else {
            f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        window.decorView.systemUiVisibility = f
    }

    private fun newPage(): Pair<ScrollView, LinearLayout> {
        val sv = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(24))
        }
        sv.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        return sv to col
    }

    private fun card(parent: LinearLayout): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(pal.card, 28, pal.stroke, 1)
            setPadding(dp(18), dp(16), dp(18), dp(18))
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND     // bo tròn thật: nội dung không bao giờ tràn ra khỏi khung
            clipToOutline = true
        }
        parent.addView(c, lp(MATCH, WRAP).apply { setMargins(0, 0, 0, dp(12)) })
        return c
    }

    private fun tv(parent: LinearLayout, text: String, size: Float = 14f, color: Int = pal.text,
                   bold: Boolean = false, top: Int = 0): TextView {
        val tvw = TextView(this).apply {
            this.text = t(text)
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        parent.addView(tvw, lp(MATCH, WRAP).apply { topMargin = dp(top) })
        return tvw
    }

    private fun button(parent: LinearLayout, text: String, primary: Boolean = false, onClick: () -> Unit): TextView {
        val horizontal = parent.orientation == LinearLayout.HORIZONTAL
        val b = TextView(this).apply {
            this.text = t(text)
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = MONO_B
            letterSpacing = 0.06f
            setTextColor(if (primary) pal.onAccent else pal.accent)
            background = if (primary) rounded(pal.accent, 40) else rounded(Color.TRANSPARENT, 40, pal.stroke, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { onClick() }
        }
        val params = if (horizontal) lp(0, WRAP, 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) }
        else lp(MATCH, WRAP).apply { topMargin = dp(8) }
        parent.addView(b, params)
        return b
    }

    /** Nút có icon (ảnh bạn gửi) + chữ. tint = tô màu theo giao diện (icon đơn sắc); không tint = giữ màu gốc (icon RESET). */
    private fun iconButton(parent: LinearLayout, key: String, text: String, primary: Boolean = false, tint: Boolean = true,
                           onClick: () -> Unit): LinearLayout {
        val horizontal = parent.orientation == LinearLayout.HORIZONTAL
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = if (primary) rounded(pal.accent, 40) else rounded(Color.TRANSPARENT, 40, pal.stroke, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { onClick() }
        }
        val iv = NIconView(this, key, if (primary) pal.onAccent else pal.accent)
        b.addView(iv, lp(dp(22), dp(22)))
        val tx = TextView(this).apply {
            this.text = t(text)
            textSize = 12f
            typeface = MONO_B
            letterSpacing = 0.06f
            setTextColor(if (primary) pal.onAccent else pal.accent)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        b.addView(tx, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        val params = if (horizontal) lp(0, WRAP, 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) }
        else lp(MATCH, WRAP).apply { topMargin = dp(8) }
        parent.addView(b, params)
        return b
    }

    private fun hrow(parent: LinearLayout): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        parent.addView(r, lp(MATCH, WRAP))
        return r
    }

    /** Hộp thoại giải thích chi tiết (mở bằng nút (!) cạnh tiêu đề). */
    private fun showInfo(title: String, msg: String) {
        android.app.AlertDialog.Builder(this).setTitle(t(title)).setMessage(t(msg)).setPositiveButton(t("Đã hiểu"), null).show()
    }

    private fun bang(onClick: () -> Unit): TextView = TextView(this).apply {
        text = "!"
        textSize = 12f
        typeface = MONO_B
        gravity = Gravity.CENTER
        setTextColor(pal.sub)
        background = oval(Color.TRANSPARENT).apply { setStroke(dp(1), pal.sub) }
        setOnClickListener { onClick() }
    }

    private fun infoBtn(parent: LinearLayout, title: String, msg: String): TextView {
        val b = bang { showInfo(title, msg) }
        b.contentDescription = t("Chi tiết") + ": " + t(title)
        parent.addView(b, lp(dp(24), dp(24)).apply { leftMargin = dp(8) })
        return b
    }

    /** Dòng trạng thái ẩn: nội dung được gộp vào hộp "!" của tính năng (không hiện 1 dòng trên giao diện). */
    private fun stat(parent: LinearLayout, text: String, size: Float, color: Int, bold: Boolean, top: Int): TextView {
        val v = tv(parent, text, size, color, bold, top)
        v.tag = "st"; v.visibility = View.GONE
        return v
    }

    private fun collectStatus(v: View, out: StringBuilder) {
        if (v is TextView && v.tag == "st") {
            val x = v.text.toString().trim()
            if (x.isNotEmpty() && x != "-") out.append(x).append('\n')
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) collectStatus(v.getChildAt(i), out)
    }

    private fun infoWithStatus(d: AppDef): String {
        val sb = StringBuilder()
        collectStatus(d.body, sb)
        val st = sb.toString().trim()
        return (if (st.isNotEmpty()) st + "\n\n" else "") + (d.info?.let { t(it) } ?: "")
    }

    /** Cửa sổ app con nhỏ nổi lên (nền mờ) chứa phần tinh chỉnh của 1 tính năng. */
    private fun showPopup(title: String, icon: String, body: View, info: (() -> String)?) {
        val dlg = android.app.Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(pal.card, 32, pal.stroke, 1)
            setPadding(dp(18), dp(16), dp(18), dp(18))
        }
        val head = hrow(root)
        head.addView(NIconView(this, icon, pal.text).also { if (icon == "update") updIcons.add(it) }, lp(dp(22), dp(22)).apply { rightMargin = dp(10) })
        head.addView(TextView(this).apply {
            text = t(title); textSize = 13f; typeface = MONO_B; letterSpacing = 0.08f; isAllCaps = true; setTextColor(pal.text)
        }, lp(0, WRAP, 1f))
        if (info != null) {
            val b = bang { val m = info(); if (m.isNotBlank()) showInfo(title, m) }
            head.addView(b, lp(dp(24), dp(24)).apply { rightMargin = dp(10) })
        }
        head.addView(NIconView(this, "cross", pal.sub).apply { setOnClickListener { dlg.dismiss() } }, lp(dp(22), dp(22)))
        val maxH = (resources.displayMetrics.heightPixels * 0.72f).toInt()
        val sv = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
            }
        }
        sv.isVerticalScrollBarEnabled = false
        (body.parent as? ViewGroup)?.removeView(body)
        body.visibility = View.VISIBLE
        sv.addView(body, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(sv, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        dlg.setContentView(root)
        dlg.setOnDismissListener { sv.removeAllViews() }
        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), WRAP)
            w.setDimAmount(0.55f)
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val a = w.attributes; a.blurBehindRadius = 40; w.attributes = a
                }
            } catch (_: Throwable) {}
        }
        dlg.show()
    }

    private fun openApp(d: AppDef) = showPopup(d.title, d.icon, d.body) { infoWithStatus(d) }

    private fun tileView(sp: TileSpec): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        val box = FrameLayout(this).apply { background = rounded(pal.card, 22, pal.stroke, 1) }
        val tIc = NIconView(this, sp.icon, pal.text)
        if (sp.icon == "update") updIcons.add(tIc)
        box.addView(tIc, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        if (sp.state != null) {
            val d = newDot()
            box.addView(d, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(4), dp(4), 0) })
            d.state = try { sp.state.invoke() } catch (_: Throwable) { 0 }
            tileRefs.add(TileRef(d, sp.state))
        }
        cell.addView(box, lp(dp(66), dp(66)))
        cell.addView(TextView(this).apply {
            text = t(sp.label); textSize = 10f; typeface = MONO; setTextColor(pal.sub)
            gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        cell.setOnClickListener { sp.onClick() }
        cell.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        return cell
    }

    private fun tileGrid(parent: LinearLayout, items: List<TileSpec>) {
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 4) {
                val sp = items.getOrNull(i + k)
                if (sp == null) row.addView(View(this), lp(0, 1, 1f)) else row.addView(tileView(sp), lp(0, WRAP, 1f))
            }
            parent.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
            i += 4
        }
    }

    private fun refreshTiles() {
        for (r in tileRefs) r.dot?.state = try { r.fn?.invoke() ?: 0 } catch (_: Throwable) { 0 }
    }

    /** Tiêu đề card + nút (!) mở giải thích chi tiết (thay cho dòng chữ dài bên ngoài). */
    private fun cardTitle(parent: LinearLayout, title: String, info: String?, size: Float = 17f) {
        val r = hrow(parent)
        val tx = TextView(this).apply { text = t(title); textSize = 13f; setTextColor(pal.text); typeface = MONO_B; letterSpacing = 0.08f; isAllCaps = true }
        r.addView(tx, lp(0, WRAP, 1f))
        if (info != null) infoBtn(r, title, info)
    }

    private fun edit(parent: LinearLayout, hint: String, value: String, number: Boolean = false,
                     onChange: () -> Unit = {}): EditText {
        val e = EditText(this).apply {
            this.hint = t(hint)
            setText(value)
            isSingleLine = true
            textSize = 14f
            setTextColor(pal.text)
            setHintTextColor(pal.sub)
            inputType = if (number) InputType.TYPE_CLASS_NUMBER
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = rounded(pal.cardAlt, 18)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { onChange() }
            })
        }
        parent.addView(e, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        return e
    }

    private fun switchRow(parent: LinearLayout, title: String, desc: String?, key: String, def: Boolean,
                          onChange: ((Boolean) -> Unit)? = null): Switch {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tv(col, title, 14f, pal.text, true)
        row.addView(col, lp(0, WRAP, 1f))
        if (desc != null) infoBtn(row, title, desc).also { (it.layoutParams as LinearLayout.LayoutParams).rightMargin = dp(10) }
        val sw = Switch(this).apply {
            isChecked = Prefs.bool(this@MainActivity, key, def)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(pal.onAccent, pal.sub))
            trackTintList = ColorStateList(states, intArrayOf(pal.text, pal.cardAlt))
            setOnCheckedChangeListener { _, v ->
                Prefs.putBool(this@MainActivity, key, v)
                onChange?.invoke(v)
            }
        }
        row.addView(sw)
        parent.addView(row, lp(MATCH, WRAP))
        return sw
    }

    /** Thanh chọn 1 trong nhiều lựa chọn. Trả về danh sách nút để tô lại khi trạng thái đổi. */
    private fun segmented(parent: LinearLayout, options: List<String>, selected: Int, onPick: (Int) -> Unit): List<TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(pal.cardAlt, 40)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val views = ArrayList<TextView>()
        options.forEachIndexed { i, label ->
            val tb = TextView(this).apply {
                text = t(label)
                gravity = Gravity.CENTER
                textSize = 12f
                setPadding(dp(6), dp(9), dp(6), dp(9))
                setOnClickListener { onPick(i) }
            }
            views.add(tb)
            row.addView(tb, lp(0, WRAP, 1f))
        }
        parent.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        paintSeg(views, selected)
        return views
    }

    private fun paintSeg(views: List<TextView>, selected: Int) {
        views.forEachIndexed { i, t ->
            val on = i == selected
            t.setTextColor(if (on) pal.onAccent else pal.sub)
            t.typeface = if (on) MONO_B else MONO
            t.background = if (on) rounded(pal.accent, 40) else null
        }
    }

    /** 0 chờ · 1 tốt · 2 đang xử lý · 3 lỗi (dựa vào chuỗi trạng thái gốc tiếng Việt). */
    private fun levelState(t: String): Int = when {
        t.contains("✓") || t.contains("Đã kết nối") || t.startsWith("Đến \"") || t.contains("Đã gửi") ||
            t.contains("Đã chọn") || t.contains("Đã đến") || t.startsWith("▶") -> 1
        t.contains("Lỗi") || t.contains("lỗi") || t.contains("Mất kết nối") || t.contains("Thiếu quyền") ||
            t.contains("không khớp") || t.contains("im lặng") || t.startsWith("Chưa cấp") -> 3
        t == "-" || t.startsWith("Chưa chạy") || t.startsWith("Đã dừng") || t.startsWith("Chưa chọn") -> 0
        else -> 2
    }

    private fun openUrl(u: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Throwable) { toast("Không mở được liên kết") }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    // =====================================================================================
    //                                HEADER GHIM CỐ ĐỊNH
    // =====================================================================================
    private fun buildHeader(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.header)
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val top = hrow(box)
        top.addView(View(this).apply { background = oval(pal.bad) }, lp(dp(10), dp(10)).apply { rightMargin = dp(10) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ttl = tv(col, "NaviMusic", 20f, pal.text, true)
        ttl.typeface = MONO_B; ttl.letterSpacing = 0.1f; ttl.isAllCaps = true
        top.addView(col, lp(0, WRAP, 1f))
        hdrRunBtn = TextView(this).apply {
            textSize = 12f
            typeface = MONO_B
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                if (BridgeService.isRunning) stopService(Intent(this@MainActivity, BridgeService::class.java))
                else startForegroundService(Intent(this@MainActivity, BridgeService::class.java))
            }
        }
        val quick = NIconView(this, "reset", pal.text).apply {
            contentDescription = t("Reset nhanh")
            setOnClickListener {
                if (!BridgeService.isRunning) startForegroundService(Intent(this@MainActivity, BridgeService::class.java))
                else { Prefs.putInt(this@MainActivity, "reset_req", 1); Prefs.putInt(this@MainActivity, "music_req", 1) }
                toast("Reset nhanh: nối lại ESP32 + nạp lại nhạc")
            }
        }
        top.addView(quick, lp(dp(32), dp(32)).apply { rightMargin = dp(10) })
        top.addView(hdrRunBtn)

        // 5 chấm trạng thái (ESP32 · Bản đồ · Nhạc · Ảnh bìa · Đường đi) + "!" mở hộp chi tiết nhỏ
        val row = hrow(box)
        row.setPadding(dp(2), dp(12), 0, 0)
        for (i in 0 until 5) {
            val d = newDot()
            hdrDotViews.add(d)
            row.addView(d, lp(dp(26), dp(26)).apply { rightMargin = dp(6) })
        }
        row.addView(View(this), lp(0, 1, 1f))
        row.addView(bang { showStatusPopup() }, lp(dp(24), dp(24)))
        return box
    }

    private fun viewLabel() = when (BridgeService.view) {
        "MAP" -> "đang hiện Bản đồ"
        "MAPSD" -> "đang hiện Bản đồ (SD)"
        "MUSIC" -> "đang hiện Nhạc"
        else -> "-"
    }

    private fun headerRows(): List<Pair<Int, String>> {
        val esp = "ESP32: " + BridgeService.status +
            (if (BridgeService.isRunning) " · xoay ${BridgeService.rot * 90}° · ${viewLabel()}" else "") +
            (if (BridgeService.connected && BridgeService.batValid) " · pin ${BridgeService.batPct}%" + (if (BridgeService.batCharging) " ⚡" else "")
             else if (BridgeService.connected && BridgeService.batSrc == 1 && System.currentTimeMillis() - BridgeService.batAt < 40000) " · USB-C" else "") +
            (if (BridgeService.connected && BridgeService.espSleep) " · ngủ" else "")
        val vals = listOf(esp, "Bản đồ: ${Bus.mapStatus}", "Nhạc: ${Bus.musicStatus}", "Ảnh bìa: ${Bus.coverStatus}", "Đường đi: ${Bus.routeStatus}")
        return vals.map { levelState(it.substringAfter(": ")) to it }
    }

    private fun showStatusPopup() {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((st, txt) in headerRows()) {
            val r = hrow(body)
            r.setPadding(0, dp(7), 0, dp(7))
            val d = newDot(); d.state = st
            r.addView(d, lp(dp(24), dp(24)).apply { rightMargin = dp(10) })
            r.addView(TextView(this).apply { text = t(txt); textSize = 12f; typeface = MONO; setTextColor(pal.text) }, lp(0, WRAP, 1f))
        }
        showPopup("Trạng thái hiện tại", "info", body, null)
    }

    private fun refreshHeader() {
        val rows = headerRows()
        for (i in rows.indices) hdrDotViews[i].state = rows[i].first
        val running = BridgeService.isRunning
        hdrRunBtn.text = t(if (running) "■ DỪNG" else "▶ BẮT ĐẦU")
        hdrRunBtn.setTextColor(if (running) Color.WHITE else pal.onAccent)
        hdrRunBtn.background = rounded(if (running) pal.bad else pal.accent, 40)
    }

    // =====================================================================================
    //                                      TAB BAR
    // =====================================================================================
    private fun buildTabBar(): View {
        val wrap = FrameLayout(this).apply { setPadding(dp(12), dp(6), dp(12), dp(10)) }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(pal.card, 40, pal.stroke, 1)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val defs = mutableListOf("ok" to "Thiết lập", "key" to "API", "grid4" to "Chính", "gear" to "Cài đặt")
        if (devOn) defs.add("code" to "Dev")
        defs.forEachIndexed { i, d ->
            val cell = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                contentDescription = t(d.second)
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { selectTab(i) }
            }
            val ic = NIconView(this, d.first, pal.sub)
            cell.addView(ic, lp(dp(24), dp(24)))
            tabViews.add(cell); tabIcons.add(ic)
            bar.addView(cell, lp(0, WRAP, 1f))
        }
        wrap.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP))
        return wrap
    }

    private fun selectTab(i: Int) {
        curTab = i
        pages.forEachIndexed { k, p -> p.visibility = if (k == i) View.VISIBLE else View.GONE }
        tabViews.forEachIndexed { k, cell ->
            cell.background = if (k == i) rounded(pal.accent, 40) else null
            tabIcons[k].set(tabIcons[k].key, if (k == i) pal.onAccent else pal.sub)
        }
        if (devOn && i == 4) refreshDev()
        if (i == 1) refreshApi()
    }

    // =====================================================================================
    //                              TAB 1: THIẾT LẬP LẦN ĐẦU
    // =====================================================================================
    private fun hasPerm(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun btPermOk() = Build.VERSION.SDK_INT < 31 ||
        (hasPerm(Manifest.permission.BLUETOOTH_SCAN) && hasPerm(Manifest.permission.BLUETOOTH_CONNECT))
    private fun btOn(): Boolean = try {
        getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    } catch (_: Throwable) { false }
    private fun locPermOk() = hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun gpsOn(): Boolean = try {
        getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)
    } catch (_: Throwable) { false }
    private fun notifPermOk() = Build.VERSION.SDK_INT < 33 || hasPerm(Manifest.permission.POST_NOTIFICATIONS)
    private fun listenerOn(): Boolean =
        (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)
    private fun battOk(): Boolean = try {
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Throwable) { false }

    private fun askPermissions() {
        val p = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(p.toTypedArray(), 1)
    }

    private fun buildSetupPage(): ScrollView {
        val (sv, col) = newPage()
        val specs = listOf(
            TileSpec("ok", "Cấp nhanh: Bluetooth + Vị trí + Thông báo", { if (btPermOk() && locPermOk() && notifPermOk()) 1 else 3 }) { askPermissions() },
            TileSpec("bluetooth", "Bluetooth", { if (btPermOk() && btOn()) 1 else 3 }) {
                if (!btPermOk()) askPermissions() else startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            },
            TileSpec("pin", "Vị trí (GPS)", { if (locPermOk() && gpsOn()) 1 else 3 }) {
                if (!locPermOk()) askPermissions() else startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            },
            TileSpec("bell", "Thông báo của app", { if (notifPermOk()) 1 else 3 }) {
                if (!notifPermOk()) askPermissions()
                else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            },
            TileSpec("inbox", "Đọc thông báo (nhạc & dẫn đường Google Maps)", { if (listenerOn()) 1 else 3 }) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            TileSpec("bolt", "Chạy nền không bị tắt (pin)", { if (battOk()) 1 else 3 }) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            },
            TileSpec("person", "Trợ năng (tuỳ chọn – tự nhận điểm đến)", { if (QuickToggle.serviceGranted(this)) 1 else 0 }) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            TileSpec("info", "Mở thông tin ứng dụng (nếu bị khóa)", null) { openAppInfo() }
        )
        tileGrid(col, specs)
        return sv
    }

    private fun refreshSetup() = refreshTiles()

    // =====================================================================================
    //                                    TAB 2: API
    // =====================================================================================
    private fun buildApiPage(): ScrollView {
        val (sv, col) = newPage()
        regList = apiApps

        val mb = foldCard(col, "Mapbox", "Đường xanh luôn do Mapbox tính nên cần Mapbox token dù ảnh nền là Mapbox hay Google.\n\nTạo tài khoản tại account.mapbox.com → Access tokens → sao chép Default public token (bắt đầu bằng pk.). Nhà cung cấp có hạn mức miễn phí hàng tháng; app tự ngừng tải ảnh khi chạm hạn mức bạn đặt.")
        etMbToken = edit(mb, "Public token (bắt đầu bằng pk.)", Prefs.str(this, "mbtoken")) { saveSettings() }
        etMbStyle = edit(mb, "Style (mặc định streets-v12, nhẹ hơn: light-v11)", Prefs.str(this, "mbstyle", "streets-v12")) { saveSettings() }
        apiActions(mb, "mapbox", "Lấy token", "https://account.mapbox.com/access-tokens/")

        val gg = foldCard(col, "Google Maps", "Cần tạo API key trong Google Cloud, bật Maps Static API (chỉ dùng để tải ảnh nền) và gắn tài khoản thanh toán; Google có hạn mức miễn phí hàng tháng, hãy đặt hạn mức app thấp hơn mức đó. Đường xanh vẫn do Mapbox tính nên vẫn cần Mapbox token.")
        etGKey = edit(gg, "Google Maps API key", Prefs.str(this, "gkey")) { saveSettings() }
        apiActions(gg, "google", "Mở Google Cloud", "https://console.cloud.google.com/google/maps-apis/credentials")

        val lm = foldCard(col, "Hạn mức ảnh bản đồ / tháng", "Đạt hạn mức, app ngừng tải ảnh mới. Hãy đặt thấp hơn hạn mức miễn phí của nhà cung cấp (xem bảng giá hiện hành).")
        etLimit = edit(lm, "Số ảnh tối đa mỗi tháng", Prefs.int(this, "limit", 45000).toString(), true) { saveSettings() }
        tvUsage = stat(lm, "", 12f, pal.sub, false, 6)

        val yk = foldCard(col, "YouTube", "Để chạm bài \"Gần đây\" trên ESP32 là YouTube Music phát đúng bài: app tra mã video theo tên bài + ca sĩ rồi mở link music.youtube.com/watch?v=<mã> bằng đúng app đã phát.\n\nTạo khóa: Google Cloud Console → tạo dự án → APIs & Services → Library → bật \"YouTube Data API v3\" → Credentials → Create credentials → API key (nên Restrict key chỉ cho YouTube Data API v3).\nMiễn phí khoảng 100 lần tra mỗi ngày; mỗi bài chỉ tra 1 lần rồi lưu lại. Khóa chỉ lưu trong điện thoại.")
        val ye = edit(yk, "YouTube Data API key", Prefs.str(this, "yt_key"))
        ye.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { Prefs.putStr(this@MainActivity, "yt_key", s?.toString()?.trim() ?: "") }
        })
        apiActions(yk, "youtube", "Mở Google Cloud", "https://console.cloud.google.com/apis/library/youtube.googleapis.com", selectable = false)


        tileGrid(col, apiApps.map { d -> TileSpec(d.icon, d.title, apiState(d.title)) { openApp(d) } })
        return sv
    }

    private fun apiState(title: String): (() -> Int)? = when (title) {
        "Mapbox" -> fun(): Int = if (Prefs.str(this, "provider", "mapbox") != "mapbox") 0 else if (Prefs.str(this, "mbtoken").isNotBlank()) 1 else 3
        "Google Maps" -> fun(): Int = if (Prefs.str(this, "provider", "mapbox") != "google") 0 else if (Prefs.str(this, "gkey").isNotBlank()) 1 else 3
        else -> null
    }

    /** Hàng nút trong popup nguồn bản đồ: liên kết · kiểm tra (chỉ hiện ✓ / ✗) · chọn làm nguồn đang dùng. */
    /** selectable = false: API không phải nguồn bản đồ (vd YouTube) => không có nút "Dùng nguồn này". */
    private fun apiActions(body: LinearLayout, prov: String, linkLabel: String, url: String, selectable: Boolean = true) {
        val r = hrow(body)
        button(r, linkLabel) { openUrl(url) }
        button(r, "Kiểm tra", true) { testApi(prov) }
        val res = TextView(this).apply { textSize = 34f; gravity = Gravity.CENTER; typeface = MONO_B; setTextColor(pal.sub) }
        body.addView(res, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        apiRes[prov] = res
        if (!selectable) return
        val ub = button(body, "○ Dùng nguồn này") {
            if (Prefs.str(this, "provider", "mapbox") != prov) Prefs.putInt(this, "zoom", -1)
            Prefs.putStr(this, "provider", prov)
            refreshApi(); refreshTiles()
        }
        useBtns[prov] = ub
        refreshApi()
    }

    private fun monthUsage(): Int {
        val k = "cnt_" + SimpleDateFormat("yyyyMM", Locale.US).format(Date())
        return Prefs.int(this, k, 0)
    }

    private fun refreshApi() {
        if (::tvUsage.isInitialized) tvUsage.text = t("Đã dùng tháng này: ${monthUsage()} ảnh (tính trên điện thoại này)")
        val cur = Prefs.str(this, "provider", "mapbox")
        for ((k, b) in useBtns) b.text = t(if (cur == k) "● Đang dùng" else "○ Dùng nguồn này")
    }

    private fun testApi(provider: String) {
        saveSettings()
        val res = apiRes[provider]
        res?.text = "…"; res?.setTextColor(pal.sub)
        Thread {
            var ok = false
            var note = ""
            try {
                val url = if (provider == "google")
                    "https://maps.googleapis.com/maps/api/staticmap?center=21.03,105.85&zoom=12&size=64x64&key=${Prefs.str(this, "gkey")}"
                else if (provider == "youtube")             // videos.list chỉ tốn 1 điểm hạn mức (search tốn 100)
                    "https://www.googleapis.com/youtube/v3/videos?part=id&id=dQw4w9WgXcQ&key=${java.net.URLEncoder.encode(Prefs.str(this, "yt_key"), "UTF-8")}"
                else
                    "https://api.mapbox.com/styles/v1/mapbox/streets-v12/static/105.85,21.03,10/64x64?access_token=${Prefs.str(this, "mbtoken")}"
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                val code = c.responseCode
                val body = if (code == 200) "" else try {
                    (c.errorStream ?: c.inputStream).bufferedReader().use { it.readText() }.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(300)
                } catch (_: Exception) { "" }
                c.disconnect()
                ok = code == 200
                note = "HTTP $code $body"
            } catch (t: Throwable) { note = "Lỗi mạng: ${t.message}" }
            AppLog.add("API", (if (ok) "✓ " else "✗ ") + provider + " " + note)
            runOnUiThread {
                res?.text = if (ok) "✓" else "✗"
                res?.setTextColor(if (ok) pal.good else pal.bad)
            }
        }.start()
    }

    private fun saveSettings() {
        if (!::etMbToken.isInitialized || !::etLimit.isInitialized) return
        Prefs.putStr(this, "mbtoken", etMbToken.text.toString().trim())
        Prefs.putStr(this, "mbstyle", etMbStyle.text.toString().trim())
        Prefs.putStr(this, "gkey", etGKey.text.toString().trim())
        Prefs.putInt(this, "limit", etLimit.text.toString().toIntOrNull() ?: 45000)
    }

    // =====================================================================================
    //                                   TAB 3: CHÍNH
    // =====================================================================================
    // ---- Thẻ gập: chạm tiêu đề để mở/đóng (chỉ mở 1 thẻ một lúc để tab Chính gọn) ----
    private val iconOf = mapOf(
        "Điều khiển" to "power", "Nhạc & ảnh bìa" to "music", "Intro & tên trên ESP32" to "hello", "Sửa lỗi GPS" to "crosshair",
        "Chức năng" to "toggle", "Trợ năng – tự nhận điểm đến" to "person", "Xoay màn hình ESP32" to "rotate",
        "Điểm đến & đường xanh" to "flag", "Thông báo trên ESP32 (vuốt xuống)" to "bell", "Lời bài hát (Lyrics) trên ESP32" to "lyrics",
        "Pin ESP32" to "battery", "Ngủ nhẹ ESP32" to "moon", "Cảnh báo tốc độ" to "gauge", "Cuộc gọi đến" to "phone", "Màn hình chờ AOD (ảnh · GIF · đồng hồ)" to "aod",
        "Cập nhật" to "update", "Ngôn ngữ" to "globe", "Giao diện" to "half", "Widget" to "link", "Developer" to "code",
        "Mapbox" to "mapbox", "Google Maps" to "gmap", "Hạn mức ảnh bản đồ / tháng" to "gauge")

    /** Tạo phần thân của 1 "app con": không gắn vào trang, chỉ hiện trong popup khi chạm icon. */
    private fun foldCard(@Suppress("UNUSED_PARAMETER") parent: LinearLayout, title: String, info: String?): LinearLayout {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        regList.add(AppDef(title, iconOf[title] ?: "grid4", body, info))
        return body
    }

    private fun mainState(title: String): (() -> Int)? = when (title) {
        "Điều khiển" -> fun(): Int = if (BridgeService.isRunning) (if (BridgeService.connected) 1 else 2) else 3
        "Màn hình chờ AOD (ảnh · GIF · đồng hồ)" -> fun(): Int = if (BridgeService.aodOn) 1 else 0
        "Cảnh báo tốc độ" -> fun(): Int = if (Prefs.int(this, "spd_veh", 0) == 0) 0 else 1
        "Cuộc gọi đến" -> fun(): Int = if (!Prefs.bool(this, "call_on", true)) 0 else if (Calls.ringing != null) 2 else 1
        "Ngủ nhẹ ESP32" -> fun(): Int = if (BridgeService.connected && BridgeService.espSleep) 2 else if (Prefs.bool(this, "sleep_on", true)) 1 else 0
        "Pin ESP32" -> fun(): Int = if (!BridgeService.connected) 0 else if (BridgeService.batSrc == 1) 1 else if (!BridgeService.batValid) 0 else if (BridgeService.batCharging) 1 else if (BridgeService.batPct <= 20) 3 else 1
        "Trợ năng – tự nhận điểm đến" -> fun(): Int = if (QuickToggle.serviceGranted(this)) 1 else 0
        else -> null
    }

    private fun buildMainPage(): ScrollView {
        val (sv, col) = newPage()
        regList = mainApps

        // ---- Điều khiển ----
        val c1 = foldCard(col, "Điều khiển", "RESET NHANH: ngắt và nối lại Bluetooth, tải lại bản đồ/ảnh bìa (ESP32 chiếu intro 2 giây).\nKhởi động lại ESP32: ESP32 khởi động lại hoàn toàn (intro 3 giây).\nTrên ESP32 cũng có chip RST: chạm nhanh = reset kết nối, giữ 1,5 giây = khởi động lại. Tên cá nhân hóa vẫn được giữ.")
        val r1 = hrow(c1)
        button(r1, "▶ BẮT ĐẦU", true) { startForegroundService(Intent(this, BridgeService::class.java)) }
        button(r1, "■ DỪNG") { stopService(Intent(this, BridgeService::class.java)) }
        val r2 = hrow(c1)
        iconButton(r2, "reset", "RESET NHANH", false, false) {
            Prefs.putInt(this, "reset_req", 1)
            h.postDelayed({ stopService(Intent(this, BridgeService::class.java)) }, 900)
            h.postDelayed({ startForegroundService(Intent(this, BridgeService::class.java)) }, 2600)
        }
        iconButton(r2, "reset", "Khởi động lại", false, false) { Prefs.putInt(this, "reset_req", 2) }

        // ---- Nhạc & ảnh bìa ----
        val cm = foldCard(col, "Nhạc & ảnh bìa", "Nếu ESP32 không hiện tên bài / ảnh bìa:\n1) Tab Thiết lập → \"Đọc thông báo\" phải có ✓ (sau khi cài APK mới thường phải cấp lại).\n2) Phát 1 bài trong YouTube Music / Spotify…\n3) Bấm \"Sửa nhạc & ảnh bìa\" ở đây, hoặc chạm chip SYNC trên màn hình nhạc của ESP32.\n4) Vẫn lỗi: ⟲ RESET NHANH rồi gửi báo cáo ở tab Debug.")
        tvMusicStatus = stat(cm, "", 12f, pal.sub, false, 4)
        val rm = hrow(cm)
        iconButton(rm, "sync", "Sửa nhạc & ảnh bìa", true) { Prefs.putInt(this, "music_req", 1); toast("Đang nạp lại nhạc…") }
        button(rm, "Quyền đọc thông báo") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        // ---- Cá nhân hóa ESP32 (intro) ----
        val cp = foldCard(col, "Intro & tên trên ESP32", "Màn hình chào (intro) hiện khi bật nguồn (3 giây), khi reset nhanh (2 giây) và khi khởi động lại. Tên và tên tính năng được lưu ngay trong ESP32 nên reset kiểu nào cũng giữ. Chỉ hiển thị chữ không dấu (app tự bỏ dấu). Tối đa 16 ký tự cho tên, 10 ký tự cho mỗi tính năng.")
        etName = edit(cp, "Tên của bạn (hiện: Xin chao, <tên>)", Prefs.str(this, "uname", "")) { Prefs.putStr(this, "uname", etName.text.toString().trim().take(16)) }
        val rf = hrow(cp)
        etF1 = edit(rf, "Tính năng 1", Prefs.str(this, "f1", "BAN DO")) { Prefs.putStr(this, "f1", etF1.text.toString().trim().take(10)) }
        etF2 = edit(rf, "Tính năng 2", Prefs.str(this, "f2", "NHAC")) { Prefs.putStr(this, "f2", etF2.text.toString().trim().take(10)) }
        for (e in listOf(etF1, etF2)) (e.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f; marginEnd = dp(4) }
        button(cp, "▶ Xem thử intro trên ESP32") { Prefs.putInt(this, "intro_req", 1) }

        // ---- Sửa lỗi GPS ----
        val cg = foldCard(col, "Sửa lỗi GPS", "Cách dò lỗi:\n" +
            "1) Bấm \"Gửi tọa độ thử\": nếu icon GPS trên ESP32 chuyển xanh → đường BLE ổn, lỗi nằm ở GPS điện thoại (làm bước 2–4).\n" +
            "2) Bật Vị trí của điện thoại, cấp quyền \"Vị trí chính xác\" (không phải \"gần đúng\"), chọn \"Cho phép\" hoặc \"Chỉ khi dùng app\".\n" +
            "3) Ra chỗ thoáng 1–2 phút (trong nhà GPS không có tín hiệu); app tự dùng thêm Wi‑Fi/mạng khi GPS im.\n" +
            "4) Bấm \"Sửa GPS\". Nếu vẫn đỏ: ⟲ RESET NHANH, rồi bấm RST trên ESP32.\n" +
            "5) Icon vẫn đỏ dù trạng thái ở trên báo OK → gửi báo cáo ở tab Debug.")
        tvGpsStatus = stat(cg, "", 12f, pal.sub, false, 4)
        val rg1 = hrow(cg)
        iconButton(rg1, "sync", "Sửa GPS", true) {
            if (!locPermOk()) askPermissions()
            Prefs.putInt(this, "gps_req", 1)
            toast("Đang khởi động lại GPS…")
        }
        button(rg1, "📍 Gửi tọa độ thử") { Prefs.putInt(this, "gps_req", 2) }
        val rg2 = hrow(cg)
        button(rg2, "Cài đặt Vị trí") { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        button(rg2, "Quyền của app") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
        }

        // ---- Chức năng ----
        val c2 = foldCard(col, "Chức năng", null)
        switchRow(c2, "Dùng bản đồ / dẫn đường", "Tắt = chỉ dùng nhạc: không bật GPS, không tải bản đồ.", "mapenabled", true)
        switchRow(c2, "Gửi ảnh bản đồ sang ESP32", null, "sendmap", true)
        switchRow(c2, "Bản đồ xoay theo hướng đi", "Chỉ Mapbox, chỉ khi chạy trên 8 km/h. Tắt = hướng Bắc ở trên.", "headingup", false)
        switchRow(c2, "Đảo chiều xoay", "Bật nếu mũi tên không chỉ theo đường.", "invert", false)

        // ---- Trợ năng ----
        val c3 = foldCard(col, "Trợ năng – tự nhận điểm đến", "App chỉ đọc chữ trên màn hình Google Maps để lấy tên điểm đến; không ghi hình, không gửi nội dung màn hình đi đâu. Bật dịch vụ trong Cài đặt Trợ năng để vẽ đường xanh tự động mà không cần Chia sẻ.")
        switchRow(c3, "Tự nhận điểm đến từ Google Maps", "Vẽ đường xanh khi bắt đầu dẫn đường, không cần Chia sẻ.", "autodest", true) {
            QuickToggle.refreshAll(this)
        }
        tvA11yStatus = stat(c3, "", 12f, pal.sub, false, 2)
        button(c3, "Mở cài đặt Trợ năng") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        // ---- Xoay ----
        val c4 = foldCard(col, "Xoay màn hình ESP32", "0°/180° = dọc, 90°/270° = ngang. Cũng có chip XOAY trên thanh trên của ESP32; hướng được lưu và giữ sau khi tắt nguồn.")
        rotSeg = segmented(c4, listOf("0°", "90°", "180°", "270°"), BridgeService.rot) { i -> Prefs.putInt(this, "rot_req", i) }
        iconButton(c4, "rotate", "Xoay tiếp 90°") { Prefs.putInt(this, "rot_req", (BridgeService.rot + 1) % 4) }

        // ---- Điểm đến ----
        val c5 = foldCard(col, "Điểm đến & đường xanh", "Cách nhanh: Google Maps → chọn địa điểm → Chia sẻ → NaviMusic Bridge. Hoặc bật Trợ năng để app tự nhận. Đường xanh do Mapbox tính rồi chọn tuyến khớp Google Maps nhất (theo quãng đường, chỗ rẽ kế tiếp, tên đường), nên có thể vẫn lệch ở vài đoạn.\nWaze Mod: chọn điểm đến ở đây rồi bấm \"Chỉ đường bằng Waze\" (Waze mở sẵn cùng điểm đến), hoặc trong Waze chọn điểm đến → Chia sẻ → NaviMusic Bridge. Đường xanh chọn tuyến khớp Waze nhất.")
        etDest = edit(c5, "Tên/địa chỉ điểm đến, hoặc tọa độ (lat,lon)", "")
        val r5 = hrow(c5)
        button(r5, "Tìm & vẽ đường", true) { searchDestination() }
        button(r5, "Chỉ đường bằng Waze") { openWaze() }
        button(r5, "Xóa") {
            RouteManager.clear(this)
            Prefs.putInt(this, "route_req", 2)
            Bus.routeStatus = "Đã xóa điểm đến"
        }
        tvRouteInfo = stat(c5, "", 12f, pal.sub, false, 6)

        buildNotifCard(col)
        buildCallCard(col)
        buildSpeedCard(col)
        buildLyricsCard(col)
        buildBatteryCard(col)
        buildSleepCard(col)
        buildAodCard(col)

        tileGrid(col, mainApps.map { d -> TileSpec(d.icon, d.title, mainState(d.title)) { openApp(d) } })
        return sv
    }

    // =====================================================================================
    //                                    TAB 5: CÀI ĐẶT
    // =====================================================================================
    private val settingsApps = ArrayList<AppDef>()

    private fun buildSettingsPage(): ScrollView {
        val (sv, col) = newPage()
        regList = settingsApps

        val cl = foldCard(col, "Ngôn ngữ", null)
        segmented(cl, listOf("Tiếng Việt", "English"), if (I18n.en) 1 else 0) { i ->
            val v = if (i == 1) "en" else "vi"
            if (v != Prefs.str(this, "lang", "vi")) { Prefs.putStr(this, "lang", v); recreate() }
        }

        val ct = foldCard(col, "Giao diện", null)
        val cur = when (Prefs.str(this, "theme", "system")) { "light" -> 1; "dark" -> 2; else -> 0 }
        segmented(ct, listOf("Theo hệ thống", "Sáng", "Tối"), cur) { i ->
            Prefs.putStr(this, "theme", listOf("system", "light", "dark")[i])
            recreate()
        }

        val ca = foldCard(col, "Widget", "Widget luôn có 2 ô: Bật tính năng (Trợ năng) và Kết nối (dừng/bắt đầu cầu nối). Bạn chọn thêm AOD và/hoặc Reset (chạm 1 lần = reset nhanh, chạm lại trong 2,5 giây = khởi động lại ESP32). Widget không có chữ: icon đổi màu theo trạng thái (xanh = tốt, vàng = đang tìm, đỏ = dừng/tắt).\n\nĐể ô Trợ năng bật/tắt THẬT: cấp 1 lần trên máy tính (bật gỡ lỗi USB): " + QuickToggle.ADB_CMD + "\nChưa cấp thì chạm ô này sẽ mở Cài đặt Trợ năng của Android. Android không cho widget làm mờ nền thật nên nền là kính trong mờ giả lập.")
        switchRow(ca, "AOD", null, "w_aod", true) { QuickWidget.updateAll(this) }
        switchRow(ca, "Reset", null, "w_reset", true) { QuickWidget.updateAll(this) }
        val r7 = hrow(ca)
        button(r7, "Thêm widget") { addWidget() }
        button(r7, "Thêm ô cài đặt nhanh") { addTile() }

        val cu = foldCard(col, "Cập nhật", "App và firmware ESP32 tự kiểm tra bản mới trên GitHub. Repo riêng tư nên cần token chỉ đọc: GitHub > Settings > Developer settings > Fine-grained tokens, chọn 2 repo NaviMusic-APK và NaviMusicESP32-S3, quyền Contents: Read-only.\n\nAndroid luôn hỏi trước khi cài app (bấm Cài đặt 1 lần). Firmware gửi qua Bluetooth; lần đầu phải nạp bằng dây bản có hỗ trợ. Mất điện giữa chừng ESP32 vẫn chạy bản cũ.")
        tvUpd = TextView(this).apply { textSize = 13f; setTextColor(pal.text) }
        cu.addView(tvUpd, lp(MATCH, WRAP))
        val te = edit(cu, "GitHub token (chỉ đọc)", Prefs.str(this, "gh_token"))
        te.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { Prefs.putStr(this@MainActivity, "gh_token", s?.toString()?.trim() ?: "") }
        })
        switchRow(cu, "Tự kiểm tra bản mới", null, "upd_check", true)
        switchRow(cu, "Thông báo khi có bản mới", null, "upd_notify", true)
        switchRow(cu, "Tự tải bản app mới", null, "upd_auto", false)
        val ur = hrow(cu)
        button(ur, "Kiểm tra ngay", true) { Thread { val r = Updater.check(this, false); runOnUiThread { toast(r) } }.start() }
        val ur2 = hrow(cu)
        button(ur2, "Cập nhật app") { installApp() }
        button(ur2, "Cập nhật ESP32") { updateEsp() }

        val cd = foldCard(col, "Developer", "Bật để hiện thêm tab Dev ở thanh dưới: nhật ký ngắn chia 4 cửa sổ theo từng tab (Thiết lập, API, Chính, Cài đặt), có nút sao chép/chia sẻ báo cáo.")
        switchRow(cd, "Developer", null, "dev", false) { recreate() }

        val devState: () -> Int = { if (devOn) 1 else 0 }
        tileGrid(col, settingsApps.map { d ->
            TileSpec(d.icon, d.title, if (d.title == "Developer") devState else null) { openApp(d) }
        })
        return sv
    }

    private fun refreshMain() {
        val granted = QuickToggle.serviceGranted(this)
        val cand = DestCapture.candidate
        setIfChanged(tvMusicStatus, Bus.musicStatus + "\nChip SYNC trên ESP32 = nạp lại nhạc")
        setIfChanged(tvGpsStatus, "Trạng thái: " + Bus.gpsStatus + "\nQuyền vị trí chính xác: " + (if (locPermOk()) "có ✓" else "CHƯA ✗") + " · GPS điện thoại: " + (if (gpsOn()) "bật ✓" else "tắt ✗"))
        tvA11yStatus.text = t("Dịch vụ Trợ năng: ${if (granted) "ĐÃ BẬT ✓" else "CHƯA BẬT ✗"} · Tính năng: ${if (QuickToggle.flag(this)) "BẬT" else "TẮT"}" +
            (if (cand != null) "\nĐã thấy điểm đến: \"${cand.name}\" (${DestCapture.lastRule})" else ""))
        tvRouteInfo.text = t(Bus.routeStatus)
        paintSeg(rotSeg, BridgeService.rot)
        refreshAod()
        refreshBat()
        if (Bus.lyrCandsNew) showLyricCandidates()
        if (::tvLyr.isInitialized) setIfChanged(tvLyr, Bus.lyrStatus + "\nCache: " + LyricsFetcher.cacheCount(this) + " bài")
    }

    private fun addWidget() {
        val m = AppWidgetManager.getInstance(this)
        if (m.isRequestPinAppWidgetSupported) {
            m.requestPinAppWidget(ComponentName(this, QuickWidget::class.java), null, null)
        } else {
            toast("Nhấn giữ màn hình chính → Tiện ích (Widgets) → NaviMusic Bridge")
        }
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                val sbm = getSystemService(android.app.StatusBarManager::class.java)
                sbm.requestAddTileService(ComponentName(this, QuickTile::class.java), getString(R.string.tile_label),
                    Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor) { }
            } catch (t: Throwable) {
                toast("Không thêm tự động được: ${t.message}")
            }
        } else {
            toast("Kéo thanh thông báo xuống → biểu tượng bút chì → kéo ô \"Trợ năng NaviMusic\" vào")
        }
    }

    /** Mở Waze (Mod) dẫn đường tới đúng điểm đến của app => đường xanh trên ESP32 khớp điểm đến Waze. */
    private fun openWaze() {
        if (!RouteManager.hasDest()) { toast("Hãy chọn điểm đến trước"); return }
        val u = Uri.parse(String.format(java.util.Locale.US, "https://waze.com/ul?ll=%.6f,%.6f&navigate=yes", RouteManager.destLat, RouteManager.destLon))
        val pk = WazeLink.hosts(this).firstOrNull()
        RouteManager.destSource = "waze"
        try { startActivity(Intent(Intent.ACTION_VIEW, u).apply { if (pk != null) setPackage(pk) }) }
        catch (_: Exception) { try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { toast("Không mở được Waze: " + e.message) } }
    }

    private fun applyDestination(r: Triple<Double, Double, String>?, src: String = "manual") {
        if (r == null) {
            toast("Không đọc được điểm đến. Kiểm tra token/API key hoặc nhập tên/tọa độ khác.")
            return
        }
        RouteManager.setDestination(this, r.first, r.second, r.third, src)
        Prefs.putInt(this, "route_req", 1)
        Bus.routeStatus = "Đã chọn: ${r.third}"
        toast("Đã chọn điểm đến: ${r.third}")
        startForegroundService(Intent(this, BridgeService::class.java))
    }

    private fun searchDestination() {
        saveSettings()
        val q = etDest.text.toString().trim()
        if (q.isEmpty()) { toast("Hãy nhập điểm đến"); return }
        toast("Đang tìm…")
        Thread {
            val r = try { RouteManager.geocode(this, q, BridgeService.curLat, BridgeService.curLon) } catch (t: Throwable) { null }
            runOnUiThread { applyDestination(r) }
        }.start()
    }

    // =====================================================================================
    //                       MÀN HÌNH CHỜ AOD (ảnh / GIF / đồng hồ)
    // =====================================================================================
    private fun buildNotifCard(col: LinearLayout) {
        val c = foldCard(col, "Thông báo trên ESP32 (vuốt xuống)",
            "• Popup và từng thông báo trong bảng có thể VUỐT TRÁI/PHẢI để xóa ngay (nút XOA vẫn xóa tất cả). Tin nhắn của cùng 1 app gộp thành 1 dòng (hiện tin mới nhất kèm +N); chạm vào để xem 3 tin mới nhất, chạm lại để thu gọn. Bảng chỉ hiện 4 nút nhanh, vuốt trái/phải ở hàng nút để xem 4 nút còn lại (chọn 4 nút chính ở dưới). Vuốt xuống từ mép trên màn hình ESP32 (quãng 1/5 màn hình; khi xoay ngang thì vuốt ở nửa bên phải, chỗ tên bài + nút phát nhạc) để mở bảng thông báo, vuốt lên hoặc chạm ra ngoài để đóng. Cũng dùng được trong AOD.\n" +
            "• Bảng này gồm icon BLE/GPS (xanh = đã nối, đỏ = chưa), nút Xoay, Reset (chạm = reset nhanh, giữ 1,5 giây = khởi động lại), Tự động/AOD và danh sách thông báo (chạm 1 thông báo để xóa). Nội dung dài tự chạy chữ.\n" +
            "• Cần cấp quyền \"Truy cập thông báo\" cho NaviMusic Bridge (đã dùng cho dẫn đường). ESP32 chỉ hiển thị chữ không dấu nên tiếng Việt được bỏ dấu.\n" +
            "• Cần nạp firmware mới (có đặc tính thông báo 7a5c000b).")
        switchRow(c, "Chuyển thông báo sang ESP32", "Tắt: không gửi thông báo nào sang ESP32.", "notif_on", true)
        switchRow(c, "Xóa trên ESP32 thì xóa cả trên điện thoại", "Vuốt xóa / nút XOA trên ESP32 cũng xóa thông báo đó trên điện thoại. Thông báo mất trên điện thoại luôn tự mất trên ESP32 (đồng bộ 15 giây/lần).", "notif_del_phone", true)
        swPopup = switchRow(c, "Popup thông báo trên ESP32", "Bật: khi có thông báo mới, ESP32 hiện viên thuốc bo góc phía trên (giữa màn hình, cả dọc lẫn ngang) với icon app, tiêu đề, nội dung (dài thì chạy chữ). Chạm = đóng, vuốt lên = đóng, kéo xuống = mở bảng thông báo. Cũng bật/tắt được bằng nút chuông trong bảng vuốt xuống trên ESP32 (tự đồng bộ về đây).", "pop_on", true)
        tv(c, "Popup hiện trong", 13f, pal.text, true, 6)
        val popV = listOf(10, 30, 60, 120)
        var segPop: List<TextView> = emptyList()
        segPop = segmented(c, listOf("10 giây", "30 giây", "1 phút", "2 phút"), popV.indexOf(Prefs.int(this, "pop_sec", 30)).coerceAtLeast(0)) { i ->
            Prefs.putInt(this, "pop_sec", popV[i]); paintSeg(segPop, i)
        }
        tv(c, "Nút nhanh trên bảng thông báo ESP32", 13f, pal.text, true, 8)
        val tileNames = arrayOf("Bluetooth (BLE)", "GPS", "Chế độ (Tự động/Bản đồ/Nhạc)", "Xoay màn hình", "Reset", "AOD", "Chuông popup thông báo")
        val tvTiles = stat(c, "", 12f, pal.sub, false, 2)
        fun refreshTiles() {
            val m = Prefs.int(this, "tile_mask", 99)
            tvTiles.text = t("4 nút chính") + ": " + tileNames.indices.filter { (m shr it) and 1 == 1 }.joinToString(", ") { t(tileNames[it]) } +
                t("\nVuốt trái/phải ở hàng nút trên ESP32 để chuyển sang các nút còn lại.")
        }
        refreshTiles()
        button(c, "Chọn 4 nút chính") {
            val m = Prefs.int(this, "tile_mask", 99)
            val checked = BooleanArray(7) { (m shr it) and 1 == 1 }
            val dlg = AlertDialog.Builder(this).setTitle(t("Chọn đúng 4 nút hiển thị trang đầu"))
                .setMultiChoiceItems(Array(tileNames.size) { t(tileNames[it]) }, checked) { _, i, on -> checked[i] = on }
                .setPositiveButton(t("Lưu"), null).setNegativeButton(t("Hủy"), null).create()
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (checked.count { it } != 4) toast("Hãy chọn đúng 4 nút")
                else { var nm = 0; for (i in 0 until 7) if (checked[i]) nm = nm or (1 shl i); Prefs.putInt(this, "tile_mask", nm); refreshTiles(); dlg.dismiss() }
            }
        }
        val tvSel = stat(c, "", 12f, pal.sub, false, 4)
        fun refresh() { tvSel.text = t("Đang cho phép " + NotifForward.allowed(this).size + " ứng dụng") }
        refresh()
        val r = hrow(c)
        button(r, "Chọn ứng dụng được phép", true) {
            val apps = try { NotifForward.launchableApps(this) } catch (_: Throwable) { emptyList() }
            if (apps.isEmpty()) { toast("Không đọc được danh sách ứng dụng"); return@button }
            val allowed = NotifForward.allowed(this).toMutableSet()
            val labels = apps.map { it.label }.toTypedArray()
            val checked = BooleanArray(apps.size) { apps[it].pkg in allowed }
            AlertDialog.Builder(this).setTitle(t("Ứng dụng được gửi thông báo"))
                .setMultiChoiceItems(labels, checked) { _, i, on -> if (on) allowed.add(apps[i].pkg) else allowed.remove(apps[i].pkg) }
                .setPositiveButton(t("Lưu")) { _, _ -> NotifForward.setAllowed(this, allowed); refresh() }
                .setNegativeButton(t("Hủy"), null).show()
        }
        val r2 = hrow(c)
        button(r2, "Gửi thử") { Prefs.putStr(this, "notif_req", "test"); toast("Đang gửi thông báo thử…") }
        button(r2, "Xóa hết trên ESP32") { Prefs.putStr(this, "notif_req", "clear") }
    }

    private lateinit var tvLyr: TextView

    /** Danh sách nguồn lời: kéo ≡ để đổi thứ tự, công tắc để bật/tắt. */
    private fun buildSourceList(parent: LinearLayout) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        parent.addView(box, lp(MATCH, WRAP))
        fun save() {
            val ids = (0 until box.childCount).map { box.getChildAt(it).tag as String }
            LyricsFetcher.saveOrder(this, ids)
        }
        val dis = LyricsFetcher.disabled(this).toMutableSet()
        for (id in LyricsFetcher.order(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                tag = id; background = rounded(pal.cardAlt, 10); setPadding(dp(4), 0, dp(10), 0)
            }
            val handle = TextView(this).apply { text = "≡"; textSize = 24f; setTextColor(pal.sub); gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0) }
            row.addView(handle, lp(WRAP, dp(48)))
            val name = TextView(this).apply { text = LyricsFetcher.sourceName(id); textSize = 14f; setTextColor(pal.text) }
            row.addView(name, lp(0, WRAP, 1f))
            val sw = Switch(this).apply {
                isChecked = id !in dis
                setOnCheckedChangeListener { _, v -> if (v) dis.remove(id) else dis.add(id); LyricsFetcher.saveDisabled(this@MainActivity, dis) }
            }
            row.addView(sw)
            box.addView(row, lp(MATCH, dp(48)).apply { topMargin = dp(6) })
            var startY = 0f; var orig = 0; var target = 0
            handle.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startY = ev.rawY; orig = box.indexOfChild(row); target = orig; v.parent.requestDisallowInterceptTouchEvent(true); row.elevation = 12f; true }
                    MotionEvent.ACTION_MOVE -> {
                        val rh = (row.height + dp(6)).toFloat()
                        val dy = ev.rawY - startY
                        target = (orig + Math.round(dy / rh)).coerceIn(0, box.childCount - 1)
                        row.translationY = dy
                        for (i in 0 until box.childCount) {
                            if (i == orig) continue
                            box.getChildAt(i).translationY = when {
                                orig < target && i in (orig + 1)..target -> -rh
                                orig > target && i in target until orig -> rh
                                else -> 0f
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        for (i in 0 until box.childCount) box.getChildAt(i).translationY = 0f
                        row.elevation = 0f
                        val o = orig; val t = target
                        box.post { if (t != o) { box.removeViewAt(o); box.addView(row, t); save() } }
                        true
                    }
                    else -> false
                }
            }
        }
    }

    /** Hộp chọn lời thủ công (hiện khi dịch vụ đã tra xong các nguồn). */
    private fun showLyricCandidates() {
        val list = Bus.lyrCands ?: return
        Bus.lyrCandsNew = false
        val items = list.map { o -> t(o.src + " · khớp " + o.score + "% · " + o.lines.size + " dòng") + "\n“" + o.lines.first().text.take(48) + "”" }.toTypedArray()
        AlertDialog.Builder(this).setTitle(t("Chọn nguồn lời cho bài đang phát"))
            .setItems(items) { _, i -> Prefs.putInt(this, "lyr_pick", i); toast("Đang gửi lời sang ESP32…") }
            .setNegativeButton(t("Hủy"), null).show()
    }

    private fun buildLyricsCard(col: LinearLayout) {
        val c = foldCard(col, "Lời bài hát (Lyrics) trên ESP32",
            "• Khi bài đang phát có lời CÓ THỜI GIAN, màn hình nhạc trên ESP32 hiện chip nhỏ \"Lyrics\" ở góc trên bên phải ảnh bìa (không che các nút phát nhạc). Chạm chip: ảnh bìa mờ đi và lời chạy theo bài như YouTube Music; chạm lại để về ảnh bìa. Bài không có lời thì không hiện chip. Dùng được cả 4 hướng xoay; vuốt trái/phải đổi bài vẫn hoạt động.\n" +
            "• Nguồn lấy lời giống hệt ytm-rs và NaviMusic Desktop: Better Lyrics, Unison, BiniLyrics, QQ Music, KuGou, LRCLib (NetEase tắt sẵn). App hỏi mọi nguồn cùng lúc rồi dùng nguồn đầu tiên theo thứ tự bên dưới có lời. Nguồn \"syllable\" / \"word\" có thời gian từng chữ: câu đang hát trên ESP32 (firmware 8.40 trở lên) sáng dần đúng từng chữ; nguồn \"line\" thì sáng đều từ đầu câu.\n" +
            "• Kéo ≡ để đổi thứ tự nguồn, công tắc để bật/tắt nguồn. Chế độ \"Thủ công\": không tự tra; bấm \"Chọn lời thủ công\" để xem lời + điểm khớp của từng nguồn rồi chọn 1.\n" +
            "• Điện thoại cần có Internet. Lời được lưu cache trên điện thoại. ESP32 hiển thị được tiếng Việt có dấu và chữ Latin; chữ Hàn/Nhật/Trung/Thái… chưa hiển thị được (bị bỏ qua).\n" +
            "• Lời trễ/sớm so với nhạc: chỉnh \"Lệch thời gian\" (dương = lời hiện sớm hơn).")
        switchRow(c, "Bật tính năng lời bài hát", "Tắt: không tra và không gửi lời sang ESP32.", "lyr_on", true)
        tv(c, "Chế độ chọn lời", 13f, pal.text, true, 6)
        var segMode: List<TextView> = emptyList()
        segMode = segmented(c, listOf("Tự động", "Thủ công"), Prefs.int(this, "lyr_mode", 0).coerceIn(0, 1)) { i ->
            Prefs.putInt(this, "lyr_mode", i); paintSeg(segMode, i)
        }
        tv(c, "Thứ tự & bật/tắt nguồn (giữ ≡ rồi kéo lên/xuống)", 13f, pal.text, true, 8)
        buildSourceList(c)
        val rt = hrow(c)
        button(rt, "Chọn lời thủ công", true) { Prefs.putInt(this, "lyr_man_req", 1); toast("Đang tra các nguồn…") }
        tv(c, "Lệch thời gian lời", 13f, pal.text, true, 8)
        val offV = listOf(-1000, -500, 0, 500, 1000)
        var segOff: List<TextView> = emptyList()
        segOff = segmented(c, listOf("-1 s", "-0,5 s", "0", "+0,5 s", "+1 s"), offV.indexOf(Prefs.int(this, "lyr_off", 0)).coerceAtLeast(2)) { i ->
            Prefs.putInt(this, "lyr_off", offV[i]); paintSeg(segOff, i)
        }
        tvLyr = stat(c, "-", 12f, pal.sub, false, 8)
        val r = hrow(c)
        button(r, "Xóa cache & tra lại") { Prefs.putInt(this, "lyr_clear", 1); toast("Đã xóa cache và tra lại lời (cache bài cũ cũng tự xóa khi sang bài mới)") }
    }

    private fun buildBatteryCard(col: LinearLayout) {
        val c = foldCard(col, "Pin ESP32",
            "• Pin LiPo 1 cell (3,7 V) cắm vào cổng pin 2 chân 1,25 mm cạnh nút Battery switch. ESP32 đo điện áp qua GPIO5 (mạch chia áp có sẵn trên bo). Đầu cắm pin bán lẻ hay bị đảo cực: kiểm tra dây đỏ vào chân + trước khi cắm.\n" +
            "• Hệ số chia áp mặc định 1,87 (đo trên bo của bạn: 2245 mV ở chân ADC khi pin đầy 4,2 V). Nếu % sai: hiệu chuẩn bằng đồng hồ đo, hoặc sạc đầy rồi bấm \"Pin đã đầy\".\n" +
            "• Nguồn tự nhận 3 chế độ: chỉ pin (icon pin + %) · chỉ USB-C, không pin (icon phích cắm) · USB-C + pin (icon pin có tia sét: đang sạc hoặc đã đầy). Bo không có chân báo sạc nên ESP32 đoán từ điện áp: cắm/rút USB-C làm điện áp nhảy, nhận trong khoảng 5–10 giây; đang sạc chậm thì nhận sau ~1,5 phút. Nối máy tính (nạp firmware) thì nhận chắc chắn qua tín hiệu USB. Bật máy khi đã cắm sạc và pin đã đầy có thể hiện là \"chỉ pin\" cho đến khi rút/cắm lại.\n" +
            "• Khi đang sạc % có thể cao hơn thực tế; % chỉ giảm dần, chỉ tăng khi tăng từ 5% trở lên.\n" +
            "• Báo sạc: chip sạc trên bo tự ngắt khi đầy (ESP32 không điều khiển được). App báo 1 lần mỗi lần cắm sạc: khi đạt mức chọn (80/90%, rút sớm giúp pin bền) và khi đầy. \"Đầy\" là ESP32 đoán theo điện áp nên có thể lệch vài phút; cần hiệu chuẩn hệ số đúng.")
        val top = hrow(c)
        batView = BatView(this)
        top.addView(batView, lp(dp(50), dp(76)).apply { rightMargin = dp(14) })
        tvBat = TextView(this).apply { textSize = 13f; setTextColor(pal.text) }
        top.addView(tvBat, lp(0, WRAP, 1f))

        switchRow(c, "Đọc pin trên ESP32", "Tắt nếu chưa nối pin vào cổng pin (ESP32 sẽ ẩn icon pin).", "bat_on", true)
        switchRow(c, "Báo khi sạc đầy", "Bo tự ngắt sạc khi đầy; app báo trên điện thoại và hiện popup trên ESP32.", "chg_full", true)
        tv(c, "Báo khi sạc đạt mức", 13f, pal.text, true, 10)
        val lvV = listOf(0, 80, 90)
        var segLv: List<TextView> = emptyList()
        segLv = segmented(c, listOf("Tắt", "80%", "90%"), lvV.indexOf(Prefs.int(this, "chg_level", 0)).let { if (it < 0) 0 else it }) { i ->
            Prefs.putInt(this, "chg_level", lvV[i]); paintSeg(segLv, i)
        }
        tv(c, "Độ sáng màn hình ESP32", 13f, pal.text, true, 10)
        val brV = listOf(40, 60, 80, 100)
        var segBr: List<TextView> = emptyList()
        segBr = segmented(c, listOf("40%", "60%", "80%", "100%"), brV.indexOf(Prefs.int(this, "esp_bright", 100)).let { if (it < 0) 3 else it }) { i ->
            Prefs.putInt(this, "esp_bright", brV[i]); paintSeg(segBr, i)
        }
        fun numEdit(label: String, key: String, def: Int, lo: Int, hi: Int) {
            tv(c, label, 12f, pal.sub, false, 8)
            edit(c, "$def", Prefs.int(this, key, def).toString(), true) {}.also { e ->
                e.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, st: Int, cn: Int, a: Int) {}
                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, cn: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { s?.toString()?.toIntOrNull()?.let { if (it in lo..hi) Prefs.putInt(this@MainActivity, key, it) } }
                })
            }
        }
        numEdit("Dung lượng pin (mAh) – dùng để ước lượng mA tiêu thụ", "bat_cap", 1000, 100, 20000)
        numEdit("Điện áp CẠN mỗi cell (mV) – coi là 0%, mặc định 3300", "bat_empty", 3300, 2500, 3800)
        numEdit("Điện áp ĐẦY mỗi cell (mV) – coi là 100%, mặc định 4150", "bat_full", 4150, 3700, 4400)

        tv(c, "Hiệu chuẩn (đo pin bằng đồng hồ)", 13f, pal.text, true, 10)
        val etCal = edit(c, "Điện áp TỔNG đo bằng đồng hồ (mV), ví dụ 4012", "", true)
        button(c, "Hiệu chuẩn ngay") {
            val mv = etCal.text.toString().toIntOrNull()
            if (mv == null || mv < 2500) toast("Nhập điện áp pin thật (mV), ví dụ 3950 – không nhập số mV ở chân ADC")
            else if (!BridgeService.connected) toast("Chưa nối ESP32")
            else { Prefs.putInt(this, "bat_cal_req", mv); toast("Đã gửi – ESP32 tự tính lại hệ số chia áp") }
        }
        tv(c, "Không có đồng hồ đo: sạc đầy pin bằng USB-C (vài giờ, đến khi sạc xong) rồi bấm nút dưới. App coi pin đang ở 4,2 V để tính hệ số. Chỉ bấm khi pin đã đầy.", 12f, pal.sub, false, 8)
        button(c, "Pin đã đầy – hiệu chuẩn 4,2 V") {
            if (!BridgeService.connected) toast("Chưa nối ESP32")
            else if (BridgeService.batPinMv < 600) toast("ESP32 chưa thấy điện áp ở chân pin")
            else { Prefs.putInt(this, "bat_cal_req", 4200); toast("Đã gửi – ESP32 tự tính lại hệ số chia áp") }
        }
        refreshBat()
    }

    private var tvSleep: TextView? = null

    private fun buildSleepCard(col: LinearLayout) {
        val c = foldCard(col, "Ngủ nhẹ ESP32",
            "• Khi chạy BẰNG PIN: ESP32 tắt đèn nền, hạ CPU xuống 80 MHz và phát Bluetooth thưa lại (1–1,5 giây/lần) để tiết kiệm pin. Dữ liệu vẫn nhận được.\n" +
            "• Thức dậy khi chạm màn hình, khi điện thoại nối lại, hoặc khi cắm USB-C.\n" +
            "• Widget nút Kết nối: tắt = ESP32 tắt màn rồi mới ngắt kết nối; bật = tìm và nối lại, ESP32 tự sáng.\n" +
            "• Đang cắm USB-C thì không tự ngủ (nút Ngủ ngay / widget vẫn dùng được).")
        tvSleep = TextView(this).apply { textSize = 13f; setTextColor(pal.text) }
        c.addView(tvSleep)
        switchRow(c, "Tự ngủ khi chạy bằng pin", null, "sleep_on", true)
        tv(c, "Ngủ sau khi mất kết nối điện thoại", 13f, pal.text, true, 10)
        val dV = listOf(1, 3, 5, 10)
        var segD: List<TextView> = emptyList()
        segD = segmented(c, listOf("1 phút", "3 phút", "5 phút", "10 phút"), dV.indexOf(Prefs.int(this, "sleep_disc", 3)).let { if (it < 0) 1 else it }) { i ->
            Prefs.putInt(this, "sleep_disc", dV[i]); paintSeg(segD, i)
        }
        tv(c, "Ngủ khi không chạm màn hình", 13f, pal.text, true, 10)
        val iV = listOf(0, 5, 10, 30)
        var segI: List<TextView> = emptyList()
        segI = segmented(c, listOf("Tắt", "5 phút", "10 phút", "30 phút"), iV.indexOf(Prefs.int(this, "sleep_idle", 0)).let { if (it < 0) 0 else it }) { i ->
            Prefs.putInt(this, "sleep_idle", iV[i]); paintSeg(segI, i)
        }
        val r = hrow(c)
        button(r, "Ngủ ngay") {
            if (!BridgeService.connected) toast("Chưa nối ESP32") else { Prefs.putInt(this, "sleep_req", 1); toast("Đã gửi") }
        }
        button(r, "Đánh thức") {
            if (!BridgeService.connected) toast("Chưa nối ESP32") else { Prefs.putInt(this, "sleep_req", 2); toast("Đã gửi") }
        }
        refreshSleep()
    }

    private fun refreshSleep() {
        val v = tvSleep ?: return
        setIfChanged(v, if (!BridgeService.connected) "Chưa nối ESP32" else if (BridgeService.espSleep) "ESP32 đang ngủ (tắt màn)" else "ESP32 đang thức")
    }

    private var tvSpd: TextView? = null
    private fun refreshSpd() {
        val v = tvSpd ?: return
        val wz = if (Prefs.bool(this, "waze_link", false)) {
                     if (WazeLink.fresh()) (if (WazeLink.lim > 0) "Waze Mod: giới hạn ${WazeLink.lim} km/h" else "Waze Mod: đường chưa có biển")
                     else "Waze Mod: " + WazeLink.state
                 } else if (!BridgeService.connected || BridgeService.wazeLim < 0 || System.currentTimeMillis() - BridgeService.wazeAt > 15000) "Waze: chưa nối"
                 else if (BridgeService.wazeLim == 0) "Waze: đã nối, đường chưa có biển" else "Waze: đã nối, giới hạn ${BridgeService.wazeLim} km/h"
        setIfChanged(v, wz)
    }

    private fun buildSpeedCard(col: LinearLayout) {
        val c = foldCard(col, "Cảnh báo tốc độ",
            "• Khi tốc độ (GPS điện thoại) vượt giới hạn quá 2 giây: viền màn hình ESP32 nhấp nháy đỏ, số km/h chuyển đỏ. Hết khi chạy chậm lại dưới giới hạn 3 km/h.\n" +
            "• Giới hạn theo đường lấy từ Waze Mod (đang chạy, kể cả khi bạn chỉ đường bằng Google Maps). Đường chưa có biển hoặc không có Waze Mod thì dùng mức cố định bên dưới. ESP32 hiện biển tròn viền đỏ ghi số giới hạn.\n" +
            "• Xe máy: giới hạn theo đường không vượt quá mức xe máy bạn chọn.\n" +
            "• Waze cách 1 (khuyên dùng): Liên kết app. Bấm \"Cấp quyền liên kết Waze Mod\", đồng ý trong Waze Mod (V14+). App đọc chỉ đường + giới hạn từ Waze Mod và gửi qua kết nối sẵn có: chỉ đường bằng Waze Mod thì ESP32 hiện bản đồ + bảng rẽ như Google Maps. Waze Mod cần đang chạy.\n" +
            "• Tự bật/tắt Waze Mod: khi mở Google Maps mà Waze chưa chạy, app đánh thức Waze chạy nền (nếu cần sẽ mở Waze 1,5 giây rồi quay lại Google Maps). Google Maps dừng chỉ đường 20 giây thì app bấm nút Tắt của Waze (chỉ khi app đã mở nó). Cần bật Trợ năng NaviMusic + quyền hiển thị trên ứng dụng khác.\n" +
            "• Waze cách 2: HUD Link. Trong Waze vào Cài đặt Mod > Thiết bị > HUD Link, chọn kiểu BLE, chọn thiết bị ESP32-NaviMusic rồi bật.\n" +
            "• Cần bật bản đồ/GPS (ESP32 mới có tốc độ).")
        switchRow(c, "Giới hạn theo đường (Waze)", null, "spd_road", true)
        switchRow(c, "Liên kết Waze Mod (chỉ đường + giới hạn tốc độ)", null, "waze_link", false) { on -> if (on) WazeLink.granted() }
        switchRow(c, "Dùng Google Maps: nhắc chạy Waze kèm", "Waze không dẫn đường thì bị Android dừng khi chạy nền. Khi Google Maps dẫn đường, app hiện thông báo: chạm 1 lần để Waze dẫn đường kèm cùng điểm đến (chạy nền ổn định), rồi quay lại Google Maps. ESP32 vẫn theo Google Maps, chỉ lấy biển tốc độ từ Waze. Cần app biết điểm đến (Trợ năng tự nhận, hoặc chia sẻ từ Google Maps).", "waze_follow", true)
        switchRow(c, "Tự bật/tắt Waze Mod theo Google Maps", null, "waze_auto", false)
        tv(c, "Hiện trên ESP32 (cột bên phải bản đồ)", 13f, pal.text, true, 10)
        switchRow(c, "Biển giới hạn tốc độ", null, "hud_lim", true)
        switchRow(c, "Camera (tốc độ, đèn đỏ, phạt nguội)", null, "hud_cam", true)
        switchRow(c, "Cảnh sát giao thông", null, "hud_pol", true)
        switchRow(c, "Sự cố, nguy hiểm (tai nạn, kẹt xe, công trường...)", null, "hud_haz", true)
        switchRow(c, "Biển báo (đổi tốc độ, cấm rẽ, đường sắt, trạm thu phí...)", null, "hud_sign", true)
        switchRow(c, "Vùng cấm vượt", null, "hud_avg", true)
        button(c, "Cấp quyền hiển thị trên ứng dụng khác") {
            if (Settings.canDrawOverlays(this)) toast("Đã có quyền")
            else try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (e: Exception) { toast("Lỗi: " + e.message) }
        }
        button(c, "Cấp quyền liên kết Waze Mod") {
            val h = WazeLink.hosts(this).firstOrNull()
            if (h == null) toast("Không thấy Waze Mod (cần V14+)")
            else try { startActivityForResult(Intent(WazeLink.ACT_ACCESS).setPackage(h), 78) } catch (e: Exception) { toast("Lỗi: " + e.message) }
        }
        tvSpd = TextView(this).apply { textSize = 13f; setTextColor(pal.text) }
        c.addView(tvSpd)
        refreshSpd()
        tv(c, "Loại xe", 13f, pal.text, true, 4)
        val vV = listOf(0, 1, 2)
        var segV: List<TextView> = emptyList()
        segV = segmented(c, listOf("Tắt", "Xe máy", "Ô tô"), vV.indexOf(Prefs.int(this, "spd_veh", 0)).let { if (it < 0) 0 else it }) { i ->
            Prefs.putInt(this, "spd_veh", vV[i]); paintSeg(segV, i)
        }
        tv(c, "Giới hạn xe máy", 13f, pal.text, true, 10)
        val mV = listOf(40, 50, 60, 70)
        var segM: List<TextView> = emptyList()
        segM = segmented(c, mV.map { "$it km/h" }, mV.indexOf(Prefs.int(this, "spd_moto", 60)).let { if (it < 0) 2 else it }) { i ->
            Prefs.putInt(this, "spd_moto", mV[i]); paintSeg(segM, i)
        }
        tv(c, "Giới hạn ô tô", 13f, pal.text, true, 10)
        val cV = listOf(60, 80, 90, 100)
        var segC: List<TextView> = emptyList()
        segC = segmented(c, cV.map { "$it km/h" }, cV.indexOf(Prefs.int(this, "spd_car", 80)).let { if (it < 0) 1 else it }) { i ->
            Prefs.putInt(this, "spd_car", cV[i]); paintSeg(segC, i)
        }
    }

    private fun buildCallCard(col: LinearLayout) {
        val c = foldCard(col, "Cuộc gọi đến",
            "• Khi có cuộc gọi đến (điện thoại, Zalo, Messenger, Telegram…), ESP32 hiện thẻ nhỏ: tên người gọi + 2 nút Từ chối / Nghe. Thẻ tự ẩn khi bạn nghe trên điện thoại hoặc cuộc gọi kết thúc.\n" +
            "• App đọc thông báo cuộc gọi (cần quyền \"Truy cập thông báo\"). Nút Nghe/Từ chối bấm hộ nút trong thông báo đó; tùy app gọi, một số có thể không nhận lệnh. Cuộc gọi điện thoại thường có thể cần thêm quyền \"Quản lý cuộc gọi\" bên dưới.\n" +
            "• Tên người gọi hiện không dấu trên ESP32.")
        switchRow(c, "Hiện cuộc gọi đến trên ESP32", null, "call_on", true)
        button(c, "Cấp quyền nghe / từ chối cuộc gọi điện thoại") {
            requestPermissions(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS), 3)
        }
    }

    private fun refreshBat() {
        refreshSleep()
        refreshSpd()
        swPopup?.let { if (it.isChecked != Prefs.bool(this, "pop_on", true)) it.isChecked = Prefs.bool(this, "pop_on", true) }
        if (!::batView.isInitialized) return
        val fresh = BridgeService.connected && System.currentTimeMillis() - BridgeService.batAt < 40000
        val ok = fresh && BridgeService.batValid
        batView.set(if (ok) BridgeService.batPct else -1, if (pal.dark) Color.WHITE else Color.parseColor("#37474F"), ok && BridgeService.batCharging)
        val div = String.format(java.util.Locale.US, "%.2f", BridgeService.batDiv / 1000.0)
        val sb = StringBuilder()
        if (!BridgeService.connected) sb.append("Chưa nối ESP32")
        else if (!fresh) sb.append("Chưa nhận dữ liệu pin (firmware cũ?)")
        else if (!BridgeService.batValid) {
            sb.append(if (BridgeService.batSrc == 1) "Nguồn: USB-C (không thấy pin)" else "Chưa thấy pin ở cổng pin")
            if (BridgeService.usbHost) sb.append(" (nối máy tính)")
            sb.append("\n(ESP32 đo ${BridgeService.batPinMv} mV ở chân ADC · hệ số $div)")
        } else {
            sb.append(when (BridgeService.batSrc) { 2 -> "Nguồn: USB-C + pin · đang sạc"; 3 -> "Nguồn: USB-C + pin · đã đầy"; else -> "Nguồn: pin" })
            if (BridgeService.usbHost) sb.append(" (nối máy tính)")
            sb.append("\n${BridgeService.batPct}% · ${String.format(java.util.Locale.US, "%.2f", BridgeService.batMv / 1000.0)} V")
            if (BridgeService.batEst.isNotEmpty()) sb.append("\n").append(BridgeService.batEst)
            if (BridgeService.batPct <= 20 && !BridgeService.batCharging) sb.append("\nPin yếu")
            sb.append("\nHệ số chia áp $div · ADC ${BridgeService.batPinMv} mV")
        }
        setIfChanged(tvBat, sb.toString())
    }

    private fun buildAodCard(col: LinearLayout) {
        val c = foldCard(col, "Màn hình chờ AOD (ảnh · GIF · đồng hồ)",
            "• Thêm nhiều ảnh/GIF bằng link imgur/giphy/tenor/bài đăng, chọn từ thư viện, hoặc bấm Chia sẻ ảnh/GIF từ app khác sang NaviMusic Bridge. Ảnh được tải về và lưu trong app.\n" +
            "• ESP32 tự vào AOD sau thời gian chờ bạn chọn (không tự vào khi đang dẫn đường; khi đang phát nhạc dùng mốc riêng \"Khi chỉ nghe nhạc\"). AOD tự thoát về giao diện chính khi bạn bắt đầu dẫn đường/chọn điểm đến hoặc bấm phát nhạc. Bạn cũng có thể bật/tắt ngay bằng nút ở đây / ô AOD của widget.\n" +
            "• Trên ESP32: chạm 1 lần = ảnh/GIF kế tiếp (ngẫu nhiên hoặc tuần tự); chạm 2 lần nhanh = quay về giao diện NaviMusic chính; chip XOAY (góc trái trên) = xoay màn hình 4 hướng; chip GIO/ANH (góc phải trên) = đổi giữa ảnh động và đồng hồ (giờ lấy từ điện thoại qua Bluetooth, ngày dạng dd/mm/yy).\n" +
            "• GIF được lấy mẫu thành vài khung hình (BLE chậm, ESP32 chỉ có ~4 MB cho AOD), nên chuyển động thô hơn GIF gốc. Mỗi ảnh gửi cả bản ngang và dọc nên mất vài chục giây khi nạp lần đầu.\n" +
            "• ESP32 mất ảnh AOD khi tắt nguồn; app tự nạp lại khi nối lại.")
        tvAod = stat(c, "-", 12f, pal.sub, false, 6)
        val r0 = hrow(c)
        btnAodNow = button(r0, "Bật AOD ngay", true) {
            if (!BridgeService.connected) toast("Chưa nối ESP32")
            else { val on = !BridgeService.aodOn; Prefs.putInt(this, "aod_req", if (on) 1 else 0); BridgeService.aodOn = on; refreshAod() }
        }
        button(r0, "Gửi lại ảnh lên ESP32") { Prefs.putInt(this, "aod_force", 1); toast("Sẽ nạp lại ảnh AOD trong giây lát") }

        tv(c, "Sửa lỗi nhanh", 13f, pal.text, true, 10)
        val rf = hrow(c)
        button(rf, "Giải phóng bộ nhớ & nạp lại") {
            if (!BridgeService.connected) toast("Chưa nối ESP32")
            else { Prefs.putInt(this, "aod_fix", 1); toast("Đang giải phóng bộ nhớ AOD trên ESP32…") }
        }
        button(rf, "Reset AOD") {
            if (!BridgeService.connected) toast("Chưa nối ESP32")
            else { Prefs.putInt(this, "aod_fix", 2); toast("Reset AOD: xóa ESP32, gửi lại cài đặt và ảnh") }
        }
        switchRow(c, "Chế độ nhẹ (nạp nhanh)", "Ít khung hình hơn cho mỗi GIF và nén ảnh mạnh hơn: nạp nhanh hơn nhiều, tốn ít bộ nhớ ESP32 nhưng ảnh kém nét/GIF thô hơn. App cũng tự bật chế độ này khi ESP32 báo đầy bộ nhớ. Đổi mục này sẽ nạp lại ảnh.", "aod_light", false)
        tv(c, "Khi chờ hiển thị", 13f, pal.text, true, 10)
        var segMode: List<TextView> = emptyList()
        segMode = segmented(c, listOf("Ảnh / GIF", "Đồng hồ"), Prefs.int(this, "aod_mode", 0)) { i -> Prefs.putInt(this, "aod_mode", i); paintSeg(segMode, i) }

        tv(c, "Tự vào AOD sau khi không chạm", 13f, pal.text, true, 10)
        val idleV = listOf(0, 15, 30, 60, 120, 300)
        var segIdle: List<TextView> = emptyList()
        segIdle = segmented(c, listOf("Tắt", "15s", "30s", "1p", "2p", "5p"), idleV.indexOf(Prefs.int(this, "aod_idle", 0)).coerceAtLeast(0)) { i ->
            Prefs.putInt(this, "aod_idle", idleV[i]); paintSeg(segIdle, i)
        }

        tv(c, "Khi chỉ nghe nhạc (không dẫn đường), tự vào AOD sau", 13f, pal.text, true, 10)
        val musV = listOf(0, 30, 60, 120, 300, 600)
        var segMus: List<TextView> = emptyList()
        segMus = segmented(c, listOf("Tắt", "30s", "1p", "2p", "5p", "10p"), musV.indexOf(Prefs.int(this, "aod_music", 120)).coerceAtLeast(0)) { i ->
            Prefs.putInt(this, "aod_music", musV[i]); paintSeg(segMus, i)
        }

        tv(c, "Tự đổi ảnh/GIF mỗi", 13f, pal.text, true, 10)
        val swV = listOf(10, 30, 60, 300)
        var segSw: List<TextView> = emptyList()
        segSw = segmented(c, listOf("10s", "30s", "1p", "5p"), swV.indexOf(Prefs.int(this, "aod_sw", 30)).coerceAtLeast(1)) { i ->
            Prefs.putInt(this, "aod_sw", swV[i]); paintSeg(segSw, i)
        }
        switchRow(c, "Chuyển ngẫu nhiên", "Bật: ảnh/GIF kế tiếp được chọn ngẫu nhiên (khi chạm 1 lần hoặc hết thời gian). Tắt: lần lượt theo thứ tự danh sách.", "aod_rand", true)
        switchRow(c, "Lấp đầy màn hình (cắt ảnh)", "Bật: phóng ảnh phủ kín màn hình, phần thừa bị cắt. Tắt: giữ nguyên tỉ lệ, có viền đen. Đổi mục này sẽ nạp lại ảnh lên ESP32.", "aod_fill", true)
        tv(c, "Số khung hình mỗi GIF", 13f, pal.text, true, 6)
        val fV = listOf(6, 10, 16)
        var segF: List<TextView> = emptyList()
        segF = segmented(c, listOf("6 (nhanh)", "10", "16 (mượt)"), fV.indexOf(Prefs.int(this, "aod_gifframes", 10)).coerceAtLeast(1)) { i ->
            Prefs.putInt(this, "aod_gifframes", fV[i]); paintSeg(segF, i)
        }

        tv(c, "Danh sách ảnh / GIF", 13f, pal.text, true, 12)
        aodList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(aodList, lp(MATCH, WRAP))
        etAodUrl = edit(c, "Dán link imgur / giphy / tenor / link ảnh .gif .jpg", "")
        val r1 = hrow(c)
        button(r1, "＋ Thêm từ link", true) { addAodLink() }
        button(r1, "＋ Chọn từ máy") {
            try {
                val it = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
                startActivityForResult(Intent.createChooser(it, "Chọn ảnh/GIF"), 77)
            } catch (t: Throwable) { toast("Không mở được trình chọn ảnh") }
        }
        tv(c, "Mẹo: từ imgur / giphy / Facebook / Reddit… bấm Chia sẻ → NaviMusic Bridge để thêm thẳng.", 11f, pal.sub, false, 6)
    }

    private fun refreshAod() {
        if (!::tvAod.isInitialized) return
        val items = AodStore.list(this)
        val esp = if (!BridgeService.connected) "chưa nối ESP32" else if (BridgeService.aodOn) "ESP32 đang ở AOD" else "ESP32 đang ở giao diện chính"
        setIfChanged(tvAod, "$esp · ESP32 giữ ${BridgeService.aodFrames} khung\n${Bus.aodStatus}")
        btnAodNow.text = t(if (BridgeService.aodOn) "Tắt AOD (về giao diện chính)" else "Bật AOD ngay")
        val sig = items.joinToString(",") { it.id }
        if (sig == aodListSig) return
        aodListSig = sig
        aodList.removeAllViews()
        if (items.isEmpty()) { tv(aodList, "(chưa có ảnh/GIF nào – ESP32 sẽ chỉ hiện đồng hồ)", 12f, pal.sub); return }
        for (item in items) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(pal.cardAlt, 8) }
            AodStore.thumb(this, item)?.let { bm -> iv.setImageBitmap(bm) }
            row.addView(iv, lp(dp(56), dp(56)))
            val t = TextView(this).apply { text = item.name + if (item.gif) "  · GIF" else ""; textSize = 13f; setTextColor(pal.text); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
            row.addView(t, lp(0, WRAP, 1f).apply { leftMargin = dp(10) })
            val id = item.id
            val x = TextView(this).apply {
                text = t("Xóa"); textSize = 13f; setTextColor(pal.accent); setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { AodStore.remove(this@MainActivity, id); aodListSig = ""; refreshAod() }
            }
            row.addView(x)
            aodList.addView(row, lp(MATCH, WRAP))
        }
    }

    private fun addAodLink() {
        val q = etAodUrl.text.toString().trim()
        if (q.isEmpty()) { toast("Hãy dán link ảnh/GIF"); return }
        addAodTexts(listOf(q)); etAodUrl.setText("")
    }

    private fun addAodTexts(texts: List<String>) {
        toast("Đang tải ảnh/GIF…")
        Thread {
            for (q in texts) {
                val msg = try { AodStore.addUrl(this, q); null } catch (t: Throwable) { t.message ?: t.javaClass.simpleName }
                runOnUiThread { if (msg != null) toast("Lỗi: $msg") else { toast("Đã thêm ✓"); aodListSig = ""; refreshAod() } }
            }
        }.start()
    }

    private fun addAodUris(uris: List<Uri>) {
        toast("Đang đọc ${uris.size} ảnh/GIF…")
        Thread {
            for (u in uris) {
                val msg = try { AodStore.addUri(this, u); null } catch (t: Throwable) { t.message ?: t.javaClass.simpleName }
                runOnUiThread { if (msg != null) toast("Lỗi: $msg") else { aodListSig = ""; refreshAod() } }
            }
            runOnUiThread { toast("Xong ✓ – ảnh sẽ được nạp lên ESP32") }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 78) {
            if (resultCode == Activity.RESULT_OK) { Prefs.putBool(this, "waze_link", true); WazeLink.granted(); toast("Đã liên kết Waze Mod"); recreate() }
            else toast("Chưa cấp quyền")
            return
        }
        if (requestCode != 77 || resultCode != Activity.RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { cd -> for (k in 0 until cd.itemCount) cd.getItemAt(k).uri?.let { uris.add(it) } }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isNotEmpty()) addAodUris(uris)
    }

    /** Nhận nội dung "Chia sẻ": ảnh/GIF (làm ảnh AOD) hoặc địa điểm từ Google Maps. */
    @Suppress("DEPRECATION")
    // ------------------------- CẬP NHẬT -------------------------
    private var tvUpd: TextView? = null
    private val updIcons = ArrayList<NIconView>()
    private var badgeShown = false

    private fun refreshUpd() {
        val avail = Updater.anyAvail(this)
        if (avail != badgeShown) {
            badgeShown = avail; NIcons.updateBadge = avail
            updIcons.forEach { it.invalidate() }; tabIcons.forEach { it.invalidate() }
        }
        val v = tvUpd ?: return
        val sb = StringBuilder()
        val at = Updater.appAvail(this); val ft = Updater.fwAvail(this)
        val la = Prefs.str(this, "upd_app_tag"); val lf = Prefs.str(this, "upd_fw_tag")
        sb.append(t("App") + ": " + Updater.appVersion(this) + (if (la.isNotEmpty()) "  ·  " + t("mới nhất") + " " + la else "") + (if (at) "  (" + t("có bản mới") + ")" else "")).append('\n')
        sb.append("ESP32: " + BridgeService.espVer.ifEmpty { t(if (BridgeService.connected) "chưa rõ" else "chưa kết nối") } + (if (lf.isNotEmpty()) "  ·  " + t("mới nhất") + " " + lf else "") + (if (ft) "  (" + t("có bản mới") + ")" else ""))
        if (at) Prefs.str(this, "upd_app_notes").takeIf { it.isNotBlank() }?.let { sb.append("\n\n" + t("App mới") + ": " + it.take(300)) }
        if (ft) Prefs.str(this, "upd_fw_notes").takeIf { it.isNotBlank() }?.let { sb.append("\n\n" + t("ESP32 mới") + ": " + it.take(300)) }
        val err = Prefs.str(this, "upd_err"); val tAt = Prefs.long(this, "upd_at")
        if (err.isNotEmpty()) sb.append("\n\n" + t(err))
        else if (tAt > 0) sb.append("\n\n" + t("Kiểm tra lúc") + " " + SimpleDateFormat("HH:mm dd/MM", Locale.US).format(Date(tAt)))
        if (Updater.progress.isNotEmpty()) sb.append("\n" + t(Updater.progress))
        if (BridgeService.fwOtaState.isNotEmpty()) sb.append("\n" + t(BridgeService.fwOtaState))
        setIfChanged(v, sb.toString())
    }

    private fun installApp() {
        if (!Updater.appAvail(this)) { toast(t("App đang là bản mới nhất")); return }
        Thread {
            try {
                val f = Updater.fetchApk(this)
                runOnUiThread {
                    if (!packageManager.canRequestPackageInstalls()) {
                        toast(t("Cho phép NaviMusic cài ứng dụng, rồi bấm Cập nhật app lại"))
                        try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
                    } else try { Updater.install(this, f) } catch (e: Exception) { toast("Lỗi: " + e.message) }
                }
            } catch (e: Throwable) { Updater.progress = "Lỗi tải app: ${e.message}"; runOnUiThread { toast(Updater.progress) } }
        }.start()
    }

    private fun updateEsp() {
        if (BridgeService.fwOtaBusy) { toast(t("Đang gửi firmware…")); return }
        if (!Updater.fwAvail(this)) { toast(t(if (BridgeService.espVer.isEmpty()) "ESP32 chưa kết nối hoặc firmware chưa hỗ trợ cập nhật qua Bluetooth" else "ESP32 đang là bản mới nhất")); return }
        Thread {
            try {
                val f = Updater.fetchFw(this)
                runOnUiThread { if (!BridgeService.startFwUpdate(f)) toast(t("Cầu nối chưa chạy")) }
            } catch (e: Throwable) { Updater.progress = "Lỗi tải firmware: ${e.message}"; runOnUiThread { toast(Updater.progress) } }
        }.start()
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.getBooleanExtra("open_update", false)) {
            val inst = i.getBooleanExtra("do_install", false)
            i.removeExtra("open_update"); i.removeExtra("do_install")
            selectTab(3)
            settingsApps.firstOrNull { it.title == "Cập nhật" }?.let { openApp(it) }
            if (inst) installApp()
            return
        }
        if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            val l = i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            i.action = null
            if (!l.isNullOrEmpty()) { selectTab(2); addAodUris(l) }
            return
        }
        if (i.action != Intent.ACTION_SEND) return
        val stream = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (stream != null) { i.action = null; selectTab(2); addAodUris(listOf(stream)); return }
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        if (AodStore.looksLikeMedia(text)) { i.action = null; selectTab(2); addAodTexts(listOf(text)); return }
        i.action = null
        selectTab(2)
        val fromWaze = text.contains("waze", ignoreCase = true)
        toast(if (fromWaze) "Đang đọc điểm đến từ Waze…" else "Đang đọc điểm đến từ Google Maps…")
        Thread {
            val r = try { RouteManager.resolveShared(text) } catch (t: Throwable) { null }
            runOnUiThread { applyDestination(r, if (fromWaze) "waze" else "manual") }
        }.start()
    }

    // =====================================================================================
    //                                   TAB 4: DEBUG
    // =====================================================================================
    private fun mono(parent: LinearLayout, size: Float = 11f): TextView {
        val t = TextView(this).apply {
            textSize = size
            typeface = Typeface.MONOSPACE
            setTextColor(pal.text)
            setTextIsSelectable(true)
        }
        parent.addView(t, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        return t
    }

    private fun buildDevPage(): ScrollView {
        val (sv, col) = newPage()
        val c0 = card(col)
        val r0 = hrow(c0)
        button(r0, "Sao chép") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("NaviMusic log", report()))
            toast("Đã sao chép báo cáo")
        }
        button(r0, "Chia sẻ", true) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, report())
            }, "Chia sẻ báo cáo"))
        }
        button(r0, "Xóa nhật ký") {
            AppLog.clear()
            Prefs.putStr(this, "last_crash", "")
            refreshDev()
        }
        for (name in listOf("Thiết lập", "API", "Chính", "Cài đặt")) {
            val c = card(col)
            cardTitle(c, name, null)
            tvDev.add(mono(c, 10.5f))
        }
        return sv
    }

    private fun devBlocks(): List<String> {
        fun k(b: Boolean) = if (b) "✓" else "✗"
        val ctx = this
        val setup = "BT ${k(btPermOk())}${k(btOn())} · Loc ${k(locPermOk())}${k(gpsOn())} · Notif ${k(notifPermOk())}\n" +
            "Listener ${k(listenerOn())} · Battery ${k(battOk())} · A11y ${k(QuickToggle.serviceGranted(ctx))}"
        val apiLog = AppLog.text(400).lines().filter { it.contains("[API]") }.take(4).joinToString("\n")
        val api = "provider=" + Prefs.str(ctx, "provider", "mapbox") +
            " · mapbox ${k(Prefs.str(ctx, "mbtoken").isNotBlank())} · google ${k(Prefs.str(ctx, "gkey").isNotBlank())}\n" +
            "ảnh tháng: ${monthUsage()}/${Prefs.int(ctx, "limit", 45000)}" + (if (apiLog.isNotEmpty()) "\n$apiLog" else "")
        val main = statusBlock() + "\n" + a11yBlock().take(300) + "\n" + Bus.navDebug.take(300) + "\n" +
            AppLog.text(10).ifEmpty { "(trống)" }
        val set = "lang=${Prefs.str(ctx, "lang", "vi")} · theme=${Prefs.str(ctx, "theme", "system")} · dev=${k(devOn)}\n" +
            "widget: AOD ${k(Prefs.bool(ctx, "w_aod", true))} · Reset ${k(Prefs.bool(ctx, "w_reset", true))}\n" +
            "v${try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Throwable) { "?" }} · Android ${Build.VERSION.RELEASE}\n" +
            "crash: " + crashText()
        return listOf(setup, api, main, set)
    }

    private fun refreshDev() {
        val b = devBlocks()
        for (i in tvDev.indices) if (i < b.size) setIfChanged(tvDev[i], b[i])
    }

    private fun statusBlock(): String = buildString {
        append("ESP32: ").append(BridgeService.status).append('\n')
        append("Đang chạy: ").append(BridgeService.isRunning)
        append(" · xoay ").append(BridgeService.rot * 90).append("° · màn hình ").append(BridgeService.view).append('\n')
        append("GPS: ").append(Bus.gpsStatus).append('\n')
        append("Bản đồ: ").append(Bus.mapStatus).append('\n')
        append("Nhạc: ").append(Bus.musicStatus).append('\n')
        append("Ảnh bìa: ").append(Bus.coverStatus).append('\n')
        append("Đường đi: ").append(Bus.routeStatus).append('\n')
        append("Chọn tuyến: ").append(RouteManager.matchInfo.ifEmpty { "-" }).append('\n')
        append("Nguồn bản đồ: ").append(Prefs.str(this@MainActivity, "provider", "mapbox"))
        append(" · ảnh tháng này: ").append(monthUsage()).append('\n')
        append("Quyền: BT=").append(yn(btPermOk())).append(" btOn=").append(yn(btOn()))
        append(" vịtrí=").append(yn(locPermOk())).append(" gps=").append(yn(gpsOn()))
        append(" thôngbáo=").append(yn(notifPermOk())).append(" đọcTB=").append(yn(listenerOn()))
        append(" pin=").append(yn(battOk())).append(" trợnăng=").append(yn(QuickToggle.serviceGranted(this@MainActivity))).append('\n')
    }

    private fun a11yBlock(): String {
        val cand = DestCapture.candidate
        return "Dịch vụ: ${if (MapsA11yService.running) "đang chạy" else "chưa chạy"}\n" +
            "Điểm đến thấy: ${cand?.name ?: "(chưa)"} · quy tắc: ${DestCapture.lastRule}\n" +
            "Màn hình đọc được: ${DestCapture.lastDump}"
    }

    private fun crashText(): String = Prefs.str(this, "last_crash").ifEmpty { "(không có)" }

    private fun setIfChanged(v: TextView, s: String) { val x = t(s); if (v.text.toString() != x) v.text = x }

    private fun report(): String = buildString {
        append("NaviMusic Bridge – báo cáo gỡ lỗi\n")
        append("Thời điểm: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT)
        append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("\n\n")
        append("== TRẠNG THÁI ==\n").append(statusBlock()).append('\n')
        append("== THÔNG BÁO GOOGLE MAPS ==\n").append(Bus.navDebug).append("\n\n")
        append("== TRỢ NĂNG ==\n").append(a11yBlock()).append("\n\n")
        append("== NHẬT KÝ ==\n").append(AppLog.text(300)).append("\n\n")
        append("== CRASH GẦN NHẤT ==\n").append(crashText()).append('\n')
    }
}
