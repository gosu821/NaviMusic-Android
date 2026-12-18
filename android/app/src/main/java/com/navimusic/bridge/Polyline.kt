package com.navimusic.bridge

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Mã hóa/giải mã polyline (Google/Mapbox), làm đơn giản đường (Douglas-Peucker), khoảng cách tới tuyến. */
object Polyline {
    class Near(val index: Int, val t: Double, val dist: Double)

    fun decode(s: String, precision: Int = 5): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var idx = 0
        var lat = 0
        var lon = 0
        val f = 10.0.pow(precision)
        while (idx < s.length) {
            var shift = 0
            var result = 0
            var b: Int
            do {
                b = s[idx++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && idx < s.length)
            lat += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            shift = 0
            result = 0
            do {
                b = s[idx++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && idx < s.length)
            lon += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            out.add(doubleArrayOf(lat / f, lon / f))
        }
        return out
    }

    fun encode(pts: List<DoubleArray>, precision: Int = 5): String {
        val f = 10.0.pow(precision)
        val sb = StringBuilder()
        var pl = 0
        var pn = 0
        for (p in pts) {
            val la = (p[0] * f).roundToInt()
            val lo = (p[1] * f).roundToInt()
            put(la - pl, sb)
            put(lo - pn, sb)
            pl = la
            pn = lo
        }
        return sb.toString()
    }

    private fun put(v: Int, sb: StringBuilder) {
        var x = if (v < 0) (v shl 1).inv() else (v shl 1)
        while (x >= 0x20) {
            sb.append((((x and 0x1f) or 0x20) + 63).toChar())
            x = x shr 5
        }
        sb.append((x + 63).toChar())
    }

    fun dist(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(bLat - aLat)
        val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(min(1.0, sqrt(h)))
    }

    /** Điểm gần nhất trên tuyến: chỉ số đoạn, tham số t (0..1) trên đoạn, khoảng cách (m). */
    fun nearest(route: List<DoubleArray>, lat: Double, lon: Double): Near? {
        if (route.size < 2) return null
        var best: Near? = null
        val k = cos(Math.toRadians(lat)) * 111320.0
        for (i in 0 until route.size - 1) {
            val ax = (route[i][1] - lon) * k
            val ay = (route[i][0] - lat) * 110540.0
            val bx = (route[i + 1][1] - lon) * k
            val by = (route[i + 1][0] - lat) * 110540.0
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            var t = if (len2 > 1e-9) -(ax * dx + ay * dy) / len2 else 0.0
            t = t.coerceIn(0.0, 1.0)
            val cx = ax + t * dx
            val cy = ay + t * dy
            val d = sqrt(cx * cx + cy * cy)
            val b = best
            if (b == null || d < b.dist) best = Near(i, t, d)
        }
        return best
    }

    fun simplify(pts: List<DoubleArray>, tol: Double): List<DoubleArray> {
        val n = pts.size
        if (n < 3) return pts
        val k = cos(Math.toRadians(pts[0][0])) * 111320.0
        val xs = DoubleArray(n) { pts[it][1] * k }
        val ys = DoubleArray(n) { pts[it][0] * 110540.0 }
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = java.util.ArrayDeque<IntArray>()
        stack.push(intArrayOf(0, n - 1))
        while (stack.isNotEmpty()) {
            val seg = stack.pop()
            val s = seg[0]
            val e = seg[1]
            var maxD = -1.0
            var idx = -1
            val dx = xs[e] - xs[s]
            val dy = ys[e] - ys[s]
            val len2 = dx * dx + dy * dy
            for (i in s + 1 until e) {
                val px = xs[i] - xs[s]
                val py = ys[i] - ys[s]
                val d = if (len2 < 1e-9) sqrt(px * px + py * py) else {
                    val t = ((px * dx + py * dy) / len2).coerceIn(0.0, 1.0)
                    val cx = px - t * dx
                    val cy = py - t * dy
                    sqrt(cx * cx + cy * cy)
                }
                if (d > maxD) { maxD = d; idx = i }
            }
            if (idx >= 0 && maxD > tol) {
                keep[idx] = true
                stack.push(intArrayOf(s, idx))
                stack.push(intArrayOf(idx, e))
            }
        }
        val out = ArrayList<DoubleArray>()
        for (i in 0 until n) if (keep[i]) out.add(pts[i])
        return out
    }
}
