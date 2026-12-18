package com.navimusic.bridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Icon pin dọc 4 ngăn giống trên ESP32: xanh lá (>75%), xanh nhạt (>50%), cam (>25%), đỏ (còn lại). % làm tròn 10 ở giữa. */
class BatView(ctx: Context) : View(ctx) {
    var pct = -1
    var outline = Color.WHITE
    var charging = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density

    fun set(newPct: Int, line: Int, chg: Boolean = false) {
        if (newPct != pct || line != outline || chg != charging) { pct = newPct; outline = line; charging = chg && newPct >= 0; invalidate() }
    }

    private fun col(n: Int) = when { n >= 4 -> Color.rgb(112, 205, 0); n == 3 -> Color.rgb(213, 224, 28); n == 2 -> Color.rgb(255, 165, 0); else -> Color.rgb(237, 50, 50) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val nubH = h * 0.07f
        val body = RectF(w * 0.08f, nubH, w * 0.92f, h)
        val nn = if (pct <= 0) 0 else Math.min(4, (pct + 24) / 25)
        val n = if (charging) Math.max(1, nn) else nn
        p.style = Paint.Style.FILL; p.color = if (charging) col(n) else outline
        c.drawRoundRect(RectF(w * 0.33f, 0f, w * 0.67f, nubH + 2 * d), 3 * d, 3 * d, p)
        c.drawRoundRect(body, 8 * d, 8 * d, p)
        p.color = Color.BLACK
        val inner = RectF(body.left + 2.5f * d, body.top + 2.5f * d, body.right - 2.5f * d, body.bottom - 2.5f * d)
        c.drawRoundRect(inner, 6 * d, 6 * d, p)
        val gap = 4 * d
        val barH = (inner.height() - gap * 5) / 4
        for (i in 0 until 4) {
            val top = inner.top + gap + (3 - i) * (barH + gap)
            p.color = if (i < n) col(n) else Color.rgb(32, 32, 32)
            c.drawRoundRect(RectF(inner.left + gap, top, inner.right - gap, top + barH), 3 * d, 3 * d, p)
        }
        if (charging) {                                                   // tia sét ở giữa
            val cx = w / 2; val cy = h / 2 + nubH / 2
            val bolt = android.graphics.Path().apply {
                moveTo(cx + 4 * d, cy - 15 * d); lineTo(cx - 9 * d, cy + 2 * d); lineTo(cx - 1 * d, cy + 2 * d)
                lineTo(cx - 4 * d, cy + 15 * d); lineTo(cx + 9 * d, cy - 2 * d); lineTo(cx + 1 * d, cy - 2 * d); close()
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 3.5f * d; p.strokeJoin = Paint.Join.ROUND; p.color = Color.BLACK
            c.drawPath(bolt, p)
            p.style = Paint.Style.FILL; p.color = Color.WHITE
            c.drawPath(bolt, p)
            return
        }
        val s = if (pct < 0) "?" else "${((pct + 5) / 10) * 10}"
        p.textSize = 17 * d; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
        val y = h / 2 + 6 * d
        p.style = Paint.Style.STROKE; p.strokeWidth = 4 * d; p.color = Color.BLACK
        c.drawText(s, w / 2, y, p)
        p.style = Paint.Style.FILL; p.color = Color.WHITE
        c.drawText(s, w / 2, y, p)
    }
}
