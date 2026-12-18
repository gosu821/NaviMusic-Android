package com.navimusic.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bộ icon nét mảnh đơn sắc kiểu Nothing, tự vẽ bằng Canvas (lưới 24×24) – không cần tải gói icon ngoài.
 * Dùng chung cho app (NIconView), tab bar, widget (bitmap) và header.
 */
object NIcons {
    /** Có bản cập nhật app / firmware: icon "update" có chấm đỏ, icon "gear" (tab Cài đặt) có chấm đỏ. */
    @Volatile var updateBadge = false
    private const val BADGE = 0xFFE0222B.toInt()

    fun draw(c: Canvas, key: String, size: Float, color: Int, stroke: Float = 1.7f) {
        val u = size / 24f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; style = Paint.Style.STROKE; strokeWidth = stroke * u
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        fun line(a: Float, b: Float, x: Float, y: Float) = c.drawLine(a * u, b * u, x * u, y * u, p)
        fun circ(x: Float, y: Float, r: Float) = c.drawCircle(x * u, y * u, r * u, p)
        fun dot(x: Float, y: Float, r: Float = 1.3f) = c.drawCircle(x * u, y * u, r * u, f)
        fun arc(x: Float, y: Float, r: Float, st: Float, sw: Float) =
            c.drawArc(RectF((x - r) * u, (y - r) * u, (x + r) * u, (y + r) * u), st, sw, false, p)
        fun poly(vararg v: Float, close: Boolean = false) {
            val pa = Path(); pa.moveTo(v[0] * u, v[1] * u)
            var i = 2
            while (i < v.size) { pa.lineTo(v[i] * u, v[i + 1] * u); i += 2 }
            if (close) pa.close()
            c.drawPath(pa, p)
        }
        fun head(x: Float, y: Float, r: Float, endDeg: Float) {          // mũi tên cuối cung tròn (chiều kim đồng hồ)
            val th = endDeg * PI.toFloat() / 180f
            val px = x + r * cos(th); val py = y + r * sin(th)
            val dx = -sin(th); val dy = cos(th)
            for (s in floatArrayOf(0.55f, -0.55f)) {
                val bx = -dx; val by = -dy
                val rx = bx * cos(s) - by * sin(s); val ry = bx * sin(s) + by * cos(s)
                line(px, py, px + rx * 4.2f, py + ry * 4.2f)
            }
        }
        fun rrect(l: Float, t: Float, r: Float, b: Float, rad: Float) =
            c.drawRoundRect(RectF(l * u, t * u, r * u, b * u), rad * u, rad * u, p)

        when (key) {
            "bluetooth" -> poly(7f, 8f, 17f, 16f, 12f, 21f, 12f, 3f, 17f, 8f, 7f, 16f)
            "pin", "gmap" -> {
                val pa = Path(); pa.moveTo(6.8f * u, 13f * u)
                pa.arcTo(RectF(6f * u, 4f * u, 18f * u, 16f * u), 150f, 240f); pa.lineTo(12f * u, 21f * u); pa.close()
                c.drawPath(pa, p); dot(12f, 10f, 1.9f)
            }
            "bell" -> {
                val pa = Path(); pa.moveTo(6f * u, 17f * u); pa.lineTo(6f * u, 10f * u)
                pa.arcTo(RectF(6f * u, 4f * u, 18f * u, 16f * u), 180f, 180f); pa.lineTo(18f * u, 17f * u); pa.close()
                c.drawPath(pa, p); line(4.5f, 17f, 19.5f, 17f); line(10.2f, 20.3f, 13.8f, 20.3f)
            }
            "inbox" -> { rrect(3f, 5f, 21f, 19f, 3f); poly(3.5f, 6.5f, 12f, 13f, 20.5f, 6.5f) }
            "bolt" -> poly(13f, 3f, 6f, 13f, 12f, 13f, 11f, 21f, 18f, 10f, 12f, 10f, close = true)
            "person" -> {
                circ(12f, 12f, 9f); dot(12f, 7.6f, 1.4f)
                line(7.2f, 11f, 16.8f, 11f); line(12f, 11f, 12f, 15.5f); line(12f, 15.5f, 9.6f, 19f); line(12f, 15.5f, 14.4f, 19f)
            }
            "info" -> { circ(12f, 12f, 9f); dot(12f, 7.8f); line(12f, 11f, 12f, 16.5f) }
            "check" -> poly(5f, 12.5f, 10f, 17.5f, 19f, 7f)
            "cross" -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            "ok" -> { circ(12f, 12f, 9f); poly(7.8f, 12.4f, 10.8f, 15.4f, 16.4f, 9f) }
            "power" -> { arc(12f, 13f, 7.5f, 300f, 300f); line(12f, 3.5f, 12f, 12f) }
            "play" -> poly(8f, 5f, 19f, 12f, 8f, 19f, close = true)
            "music" -> { poly(10f, 17.5f, 10f, 6f, 19f, 4f, 19f, 15f); circ(7.7f, 17.8f, 2.4f); circ(16.7f, 15.3f, 2.4f) }
            "hello" -> { circ(12f, 12f, 9f); dot(9f, 10f); dot(15f, 10f); arc(12f, 11f, 5f, 35f, 110f) }
            "crosshair" -> { circ(12f, 12f, 5.5f); line(12f, 2.5f, 12f, 6.5f); line(12f, 17.5f, 12f, 21.5f); line(2.5f, 12f, 6.5f, 12f); line(17.5f, 12f, 21.5f, 12f); dot(12f, 12f, 1.1f) }
            "toggle" -> { rrect(3f, 7f, 21f, 17f, 5f); dot(16f, 12f, 2.6f) }
            "reset" -> { arc(12f, 12f, 8f, 300f, 290f); head(12f, 12f, 8f, 230f); dot(12f, 12f, 1.6f) }
            "sync" -> { arc(12f, 12f, 8f, 200f, 120f); head(12f, 12f, 8f, 320f); arc(12f, 12f, 8f, 20f, 120f); head(12f, 12f, 8f, 140f) }
            "rotate" -> { rrect(8f, 7f, 16f, 17f, 2f); arc(12f, 12f, 10f, 330f, 70f); head(12f, 12f, 10f, 40f) }
            "flag" -> { line(6f, 3f, 6f, 21f); poly(6f, 4f, 18f, 7.5f, 6f, 11f) }
            "lyrics" -> { line(4f, 7f, 20f, 7f); line(4f, 12f, 15f, 12f); line(4f, 17f, 18f, 17f) }
            "battery" -> { rrect(2.5f, 8f, 19f, 16f, 2.2f); line(21.3f, 10.5f, 21.3f, 13.5f); line(6f, 12f, 12.5f, 12f) }
            "moon" -> { val a = Path().apply { addCircle(12f * u, 12f * u, 8.5f * u, Path.Direction.CW) }; val b = Path().apply { addCircle(16.5f * u, 8f * u, 7f * u, Path.Direction.CW) }; a.op(b, Path.Op.DIFFERENCE); c.drawPath(a, p) }
            "phone" -> { val pp = Path().apply { moveTo(6.5f * u, 3.5f * u); lineTo(9.5f * u, 3.5f * u); lineTo(11f * u, 8f * u); lineTo(8.8f * u, 9.8f * u); quadTo(10.6f * u, 13.4f * u, 14.2f * u, 15.2f * u); lineTo(16f * u, 13f * u); lineTo(20.5f * u, 14.5f * u); lineTo(20.5f * u, 17.5f * u); quadTo(20.5f * u, 20.5f * u, 17.5f * u, 20.5f * u); quadTo(5.5f * u, 19.5f * u, 3.5f * u, 6.5f * u); quadTo(3.5f * u, 3.5f * u, 6.5f * u, 3.5f * u); close() }; c.drawPath(pp, p) }
            "update" -> {                                  // ô vuông góc dưới-trái + mũi tên tải xuống; chấm "!" riêng ở góc trên-phải (đỏ khi có bản mới)
                rrect(3f, 7f, 16.5f, 21f, 4f)
                line(9.75f, 10.5f, 9.75f, 17f); line(6.9f, 14.2f, 9.75f, 17f); line(12.6f, 14.2f, 9.75f, 17f); line(6.8f, 18.9f, 12.7f, 18.9f)
                val q = Paint(p).apply { strokeWidth = 1.5f * u }
                if (updateBadge) { f.color = BADGE; c.drawCircle(19f * u, 5f * u, 4.3f * u, f); q.color = 0xFFFFFFFF.toInt() }
                else c.drawCircle(19f * u, 5f * u, 3.8f * u, q)
                c.drawLine(19f * u, 3.2f * u, 19f * u, 5.4f * u, q)
                c.drawCircle(19f * u, 6.9f * u, 0.8f * u, Paint(f).apply { this.color = q.color })
                f.color = color
            }
            "desk" -> { rrect(3f, 4.5f, 21f, 16f, 2f); line(12f, 16f, 12f, 19.5f); line(8f, 19.5f, 16f, 19.5f); dot(17.5f, 7.8f, 1.2f) }
            "aod" -> { circ(12f, 12f, 9f); line(12f, 12f, 12f, 6.5f); line(12f, 12f, 16f, 14.3f) }
            "sun" -> {
                circ(12f, 12f, 4f)
                for (i in 0 until 8) {
                    val a = i * PI.toFloat() / 4f
                    line(12f + 7f * cos(a), 12f + 7f * sin(a), 12f + 9.5f * cos(a), 12f + 9.5f * sin(a))
                }
            }
            "globe" -> { circ(12f, 12f, 9f); c.drawOval(RectF(8f * u, 3f * u, 16f * u, 21f * u), p); line(3f, 12f, 21f, 12f) }
            "half" -> {
                circ(12f, 12f, 9f)
                c.save(); c.clipRect(12f * u, 0f, 24f * u, 24f * u); c.drawCircle(12f * u, 12f * u, 9f * u, f); c.restore()
            }
            "grid4" -> { rrect(4f, 4f, 10.5f, 10.5f, 2f); rrect(13.5f, 4f, 20f, 10.5f, 2f); rrect(4f, 13.5f, 10.5f, 20f, 2f); rrect(13.5f, 13.5f, 20f, 20f, 2f) }
            "code" -> { poly(8f, 7f, 3f, 12f, 8f, 17f); poly(16f, 7f, 21f, 12f, 16f, 17f); line(13.5f, 5f, 10.5f, 19f) }
            "mapbox" -> { circ(12f, 12f, 9f); poly(16.2f, 7.8f, 13.6f, 13.6f, 7.8f, 16.2f, 10.4f, 10.4f, close = true) }
            "gauge" -> { arc(12f, 15f, 9f, 180f, 180f); line(12f, 15f, 16.5f, 9.5f); dot(12f, 15f, 1.4f) }
            "key" -> { circ(7.5f, 12f, 3.6f); line(11.1f, 12f, 21f, 12f); line(18f, 12f, 18f, 15.5f); line(21f, 12f, 21f, 14.5f) }
            "gear" -> {
                circ(12f, 12f, 3f); circ(12f, 12f, 6.8f)
                for (i in 0 until 8) {
                    val a = i * PI.toFloat() / 4f
                    line(12f + 6.8f * cos(a), 12f + 6.8f * sin(a), 12f + 9.6f * cos(a), 12f + 9.6f * sin(a))
                }
                if (updateBadge) { f.color = BADGE; c.drawCircle(20f * u, 4f * u, 3.4f * u, f); f.color = color }
            }
            "log" -> { rrect(5f, 3f, 19f, 21f, 3f); line(8.5f, 8f, 15.5f, 8f); line(8.5f, 12f, 15.5f, 12f); line(8.5f, 16f, 12.5f, 16f) }
            "link" -> { rrect(3f, 9f, 12f, 15f, 3f); rrect(12f, 9f, 21f, 15f, 3f) }
            "dots" -> { dot(6f, 12f, 1.6f); dot(12f, 12f, 1.6f); dot(18f, 12f, 1.6f) }
            else -> circ(12f, 12f, 8f)
        }
    }

    fun bitmap(key: String, px: Int, color: Int, stroke: Float = 1.7f): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        draw(Canvas(b), key, px.toFloat(), color, stroke)
        return b
    }
}

/** View hiển thị 1 icon Nothing. */
class NIconView(ctx: Context, var key: String, var color: Int, private val stroke: Float = 1.7f) : View(ctx) {
    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height).toFloat()
        canvas.save()
        canvas.translate((width - s) / 2f, (height - s) / 2f)
        NIcons.draw(canvas, key, s, color, stroke)
        canvas.restore()
    }
    fun set(k: String, col: Int) { key = k; color = col; invalidate() }
}

/** Chấm trạng thái có hoạt ảnh: 0 chờ (rỗng xám), 1 tốt (xanh + vòng lan), 2 đang xử lý (nhấp nháy), 3 lỗi (đỏ). */
class StatusDot(ctx: Context) : View(ctx) {
    var state = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var phase = 0f
    var good = 0xFF2BD36B.toInt()
    var bad = 0xFFE0222B.toInt()
    var warn = 0xFFF5A623.toInt()
    var idle = 0xFF8C8C8C.toInt()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = minOf(width, height) * 0.24f
        when (state) {
            1 -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.35f; p.color = good
                p.alpha = ((1f - phase) * 150).toInt()
                c.drawCircle(cx, cy, r + phase * r * 1.2f, p)
                p.style = Paint.Style.FILL; p.alpha = 255; c.drawCircle(cx, cy, r, p)
            }
            2 -> {
                p.style = Paint.Style.FILL; p.color = warn
                p.alpha = (90 + 165 * (0.5f + 0.5f * sin(phase * 2f * PI.toFloat()))).toInt()
                c.drawCircle(cx, cy, r, p)
            }
            3 -> { p.style = Paint.Style.FILL; p.color = bad; p.alpha = 255; c.drawCircle(cx, cy, r, p) }
            else -> { p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.3f; p.color = idle; p.alpha = 255; c.drawCircle(cx, cy, r * 0.85f, p) }
        }
    }
}
