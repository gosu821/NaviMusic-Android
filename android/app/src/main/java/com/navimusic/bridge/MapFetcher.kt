package com.navimusic.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Tải ảnh Static Map (Mapbox / Google) có vẽ sẵn đường đi xanh + ghim điểm đến, giải mã rồi nén lại
 * thành JPEG baseline nhỏ gọn (mục tiêu <= 40 KB) cho ESP32 (JPEGDec) và BLE.
 */
object MapFetcher {
    class Overlay(val encoded: String?, val destLat: Double, val destLon: Double, val hasDest: Boolean)
    class Result(val jpeg: ByteArray?, val error: String?, val downloadMs: Long = 0)

    private const val TARGET_BYTES = 40000

    fun fetch(ctx: Context, lat: Double, lon: Double, zoom: Double, requestBearing: Int,
              landscape: Boolean, overlay: Overlay?): Result {
        val w = if (landscape) 480 else 320
        val h = if (landscape) 320 else 480
        val size = if (landscape) "240x160" else "160x240"      // css px; @2x/scale=2 => gấp đôi
        val provider = Prefs.str(ctx, "provider", "mapbox")
        val enc = overlay?.encoded
        val urls = ArrayList<String>()

        if (provider == "google") {
            val key = Prefs.str(ctx, "gkey")
            if (key.isBlank()) return Result(null, "Chưa nhập Google API key")
            val sb = StringBuilder(String.format(Locale.US,
                "https://maps.googleapis.com/maps/api/staticmap?center=%.6f,%.6f&zoom=%d&size=%s&scale=2" +
                    "&maptype=roadmap&format=jpg", lat, lon, Math.floor(zoom).toInt(), size))
            sb.append("&style=feature:poi%7Cvisibility:off&style=feature:transit%7Cvisibility:off")   // ít chi tiết => ảnh nhẹ hơn
            if (enc != null) sb.append("&path=color:0x2563ebff%7Cweight:6%7Cenc:").append(URLEncoder.encode(enc, "UTF-8"))
            if (overlay != null && overlay.hasDest) {
                sb.append(String.format(Locale.US, "&markers=color:red%%7C%.6f,%.6f", overlay.destLat, overlay.destLon))
            }
            sb.append("&key=").append(key)
            urls += sb.toString()
        } else {
            val tok = Prefs.str(ctx, "mbtoken")
            if (tok.isBlank()) return Result(null, "Chưa nhập Mapbox token")
            val style = Prefs.str(ctx, "mbstyle", "streets-v12").ifBlank { "streets-v12" }
            val ov = StringBuilder()
            if (enc != null) ov.append("path-7+2563eb-0.95(").append(URLEncoder.encode(enc, "UTF-8")).append(")")
            if (overlay != null && overlay.hasDest) {
                if (ov.isNotEmpty()) ov.append(",")
                ov.append(String.format(Locale.US, "pin-s+d93025(%.6f,%.6f)", overlay.destLon, overlay.destLat))
            }
            val base = "https://api.mapbox.com/styles/v1/mapbox/$style/static/" +
                (if (ov.isNotEmpty()) "$ov/" else "") +
                String.format(Locale.US, "%.6f,%.6f,%.2f,%d/%s@2x", lon, lat, zoom, requestBearing, size)
            urls += "$base.jpeg?access_token=$tok"      // nhẹ hơn
            urls += "$base?access_token=$tok"           // dự phòng nếu .jpeg bị từ chối
        }

        var lastErr = "Lỗi không rõ"
        for (u in urls) {
            try {
                val t0 = System.currentTimeMillis()
                val conn = URL(u).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 12000
                val code = conn.responseCode
                if (code != 200) {
                    lastErr = "HTTP $code" + when (code) {
                        401 -> " (token/key sai)"
                        403 -> " (bị từ chối: kiểm tra quyền/billing)"
                        414 -> " (URL quá dài)"
                        else -> ""
                    }
                    conn.disconnect()
                    if (code == 401 || code == 403) break
                    continue
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                val dl = System.currentTimeMillis() - t0
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: return Result(null, "Không giải mã được ảnh bản đồ")
                val scaled = if (bmp.width == w && bmp.height == h) bmp
                else Bitmap.createScaledBitmap(bmp, w, h, true)
                var q = 50
                while (true) {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, q, out)
                    val b = out.toByteArray()
                    if (b.size <= TARGET_BYTES || q <= 25) return Result(b, null, dl)
                    q -= 8
                }
            } catch (e: Exception) {
                lastErr = "Lỗi mạng: ${e.message}"
            }
        }
        return Result(null, lastErr)
    }
}
