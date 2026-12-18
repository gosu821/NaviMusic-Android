package com.navimusic.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import java.text.Normalizer

/**
 * Tách thông tin rẽ từ thông báo dẫn đường của Google Maps.
 * Google Maps dùng giao diện tùy biến (RemoteViews) nên có máy điền sẵn title/text/subText,
 * có máy không. App thử cả hai cách; chuỗi gốc được lưu vào Bus.navDebug để bạn kiểm tra.
 */
object NavExtractor {
    private val distRe = Regex("^\\s*\\d+([.,]\\d+)?\\s*(m|km|ft|mi|yd|mét)\\b", RegexOption.IGNORE_CASE)

    @Suppress("DEPRECATION")
    fun extract(ctx: Context, sbn: StatusBarNotification): NavInfo? {
        val n = sbn.notification
        val ex = n.extras
        val title = ex.getCharSequence("android.title")?.toString()?.trim().orEmpty()
        val text = ex.getCharSequence("android.text")?.toString()?.trim().orEmpty()
        val sub = ex.getCharSequence("android.subText")?.toString()?.trim().orEmpty()

        var bmp: Bitmap? = null
        try {
            n.getLargeIcon()?.let { ic -> bmp = drawableToBitmap(ic.loadDrawable(ctx)) }
        } catch (_: Exception) {}

        val texts = ArrayList<String>()
        if (title.isEmpty() && text.isEmpty()) {
            val rv = n.bigContentView ?: n.contentView
            if (rv != null) {
                try {
                    val root = rv.apply(ctx, FrameLayout(ctx))
                    walk(root, texts) { b -> if (bmp == null) bmp = b }
                } catch (_: Exception) {}
            }
        }

        var dist: String
        var instr: String
        var extra: String
        if (title.isNotEmpty() || text.isNotEmpty()) {
            dist = title; instr = text; extra = sub
            if (!distRe.containsMatchIn(dist) && distRe.containsMatchIn(instr)) {   // có bản để ngược
                val t = dist; dist = instr; instr = t
            }
        } else {
            dist = texts.firstOrNull { distRe.containsMatchIn(it) } ?: ""
            val others = texts.filter { it != dist }
            instr = others.firstOrNull() ?: ""
            extra = others.drop(1).joinToString(" ")
        }

        val big = ex.getCharSequence("android.bigText")?.toString()?.trim().orEmpty()
        val infoT = ex.getCharSequence("android.infoText")?.toString()?.trim().orEmpty()
        Bus.navDebug = "title=[$title]\ntext=[$text]\nsub=[$sub]\nbig=[$big]\ninfo=[$infoT]\nviews=${texts}\nicon=${bmp != null}"
        if (dist.isEmpty() && instr.isEmpty() && extra.isEmpty() && bmp == null) return null

        val code = detectManeuver("$instr $dist $title")
        val icon = bmp?.let { toMono40(it) }
        return NavInfo(code, instr, dist, extra, icon)
    }

    private fun walk(v: View, texts: MutableList<String>, onBmp: (Bitmap) -> Unit) {
        when (v) {
            is TextView -> v.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { texts.add(it) }
            is ImageView -> drawableToBitmap(v.drawable)?.let(onBmp)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), texts, onBmp)
    }

    fun drawableToBitmap(d: Drawable?): Bitmap? {
        if (d == null) return null
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val w = d.intrinsicWidth.coerceIn(1, 256)
        val h = d.intrinsicHeight.coerceIn(1, 256)
        return try {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            d.setBounds(0, 0, w, h)
            d.draw(c)
            b
        } catch (_: Exception) { null }
    }

    /** Bitmap 40x40, 1 bit/pixel (MSB trước), điểm sáng + đục = 1. Tự đảo nếu "nền" chiếm thiểu số. */
    private fun toMono40(src: Bitmap): ByteArray {
        val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val b = Bitmap.createScaledBitmap(soft, 40, 40, true)
        val px = IntArray(40 * 40)
        b.getPixels(px, 0, 40, 0, 0, 40, 40)
        val v = FloatArray(1600)
        for (i in px.indices) {
            val p = px[i]
            val a = (p ushr 24) / 255f
            val r = (p shr 16 and 0xFF) / 255f
            val g = (p shr 8 and 0xFF) / 255f
            val bl = (p and 0xFF) / 255f
            v[i] = a * (0.299f * r + 0.587f * g + 0.114f * bl)
        }
        var ones = v.count { it > 0.5f }
        val invert = ones > 800                       // mũi tên luôn chiếm ít diện tích hơn nền
        val out = ByteArray(200)
        for (i in 0 until 1600) {
            val on = (v[i] > 0.5f) != invert
            if (on) out[i shr 3] = (out[i shr 3].toInt() or (0x80 shr (i and 7))).toByte()
        }
        return out
    }

    private fun ascii(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd').replace('Đ', 'D').lowercase()

    /** 0 thẳng, 1 trái, 2 phải, 3 quay đầu, 4 vòng xuyến, 5 nhẹ trái, 6 nhẹ phải, 7 đến nơi, 9 không rõ */
    fun detectManeuver(s: String): Int {
        val t = ascii(s)
        return when {
            Regex("u-turn|quay dau|retour").containsMatchIn(t) -> 3
            Regex("roundabout|vong xuyen|vong xoay|rotary").containsMatchIn(t) -> 4
            Regex("slight left|nhe sang trai|keep left|giu ben trai|hoi trai").containsMatchIn(t) -> 5
            Regex("slight right|nhe sang phai|keep right|giu ben phai|hoi phai").containsMatchIn(t) -> 6
            Regex("\\bleft\\b|\\btrai\\b").containsMatchIn(t) -> 1
            Regex("\\bright\\b|\\bphai\\b").containsMatchIn(t) -> 2
            Regex("arrive|destination|den noi|diem den|dich den").containsMatchIn(t) -> 7
            Regex("straight|continue|di thang|tiep tuc|head").containsMatchIn(t) -> 0
            else -> 9
        }
    }
}
