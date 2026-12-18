package com.navimusic.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Kho ảnh/GIF cho màn hình chờ AOD của ESP32.
 *  - Mỗi mục được TẢI VỀ và lưu trong bộ nhớ app (nên link imgur/giphy hỏng sau này vẫn không mất).
 *  - Khi gửi: ảnh được cắt/khớp thành JPEG 480x320 (ngang) và 320x480 (dọc); GIF được lấy mẫu thành tối đa N khung hình.
 */
object AodStore {
    class Item(val id: String, val name: String, val url: String, val gif: Boolean)
    class FrameData(val item: Int, val orient: Int, val delay: Int, val jpeg: ByteArray)
    class Built(val frames: List<FrameData>, val skipped: Int, val bytes: Int)

    const val MAX_FRAMES = 64               // phải khớp AOD_MAX_FRAMES trên ESP32
    private fun maxBytes(ctx: Context): Int = (Prefs.int(ctx, "aod_cap_kb", 4096) * 1024L * 0.9).toInt()   // theo pool ESP32 báo về
    private const val MAX_DOWNLOAD = 15_000_000

    private fun dir(ctx: Context) = File(ctx.filesDir, "aod").apply { mkdirs() }
    fun file(ctx: Context, id: String) = File(dir(ctx), "$id.bin")

    // ---------------------------------------------------------------- danh sách
    fun list(ctx: Context): List<Item> {
        val out = ArrayList<Item>()
        try {
            val a = JSONArray(Prefs.str(ctx, "aod_items", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (file(ctx, o.getString("id")).exists())
                    out.add(Item(o.getString("id"), o.optString("name", "ảnh"), o.optString("url", ""), o.optBoolean("gif", false)))
            }
        } catch (_: Throwable) {}
        return out
    }

    private fun save(ctx: Context, l: List<Item>) {
        val a = JSONArray()
        for (it in l) a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("gif", it.gif))
        Prefs.putStr(ctx, "aod_items", a.toString())
    }

    fun remove(ctx: Context, id: String) {
        file(ctx, id).delete()
        save(ctx, list(ctx).filter { it.id != id })
    }

    fun clear(ctx: Context) {
        for (it in list(ctx)) file(ctx, it.id).delete()
        save(ctx, emptyList())
    }

    /** Chữ ký nội dung: đổi khi thêm/xóa mục hoặc đổi cách hiển thị => app gửi lại lên ESP32. */
    fun signature(ctx: Context): String {
        val l = list(ctx)
        if (l.isEmpty()) return ""
        return l.joinToString(",") { it.id } + "|" + Prefs.bool(ctx, "aod_fill", true) + "|" + Prefs.int(ctx, "aod_gifframes", 10) + "|" + Prefs.bool(ctx, "aod_light", false)
    }

    // ---------------------------------------------------------------- thêm mục
    private fun isImage(b: ByteArray): Boolean {
        if (b.size < 12) return false
        val s = String(b, 0, 4, Charsets.ISO_8859_1)
        return s.startsWith("GIF8") || (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) ||
            (b[0] == 0x89.toByte() && s.substring(1).startsWith("PNG")) ||
            (s == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP")
    }

    private fun isGif(b: ByteArray) = b.size > 6 && String(b, 0, 4, Charsets.ISO_8859_1) == "GIF8"

    private fun addBytes(ctx: Context, bytes: ByteArray, name: String, url: String): Item {
        if (!isImage(bytes)) throw IllegalStateException("Không phải ảnh/GIF hợp lệ")
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
        if (opt.outWidth <= 0 && !isGif(bytes)) throw IllegalStateException("Không đọc được ảnh")
        val id = java.lang.Long.toString(System.currentTimeMillis(), 36) + (Math.random() * 1000).toInt()
        file(ctx, id).writeBytes(bytes)
        val it = Item(id, name.take(40), url, isGif(bytes))
        save(ctx, list(ctx) + it)
        AppLog.add("AOD", "Đã thêm ${it.name} (${bytes.size / 1024} KB${if (it.gif) ", GIF" else ""})")
        return it
    }

    /** Bản 8.45 bỏ chế độ Bàn: xóa "ảnh trong ngày" (Bing) còn sót trong danh sách. */
    fun removeDaily(ctx: Context) {
        val l = list(ctx)
        if (l.none { it.id.startsWith("daily") }) return
        for (o in l) if (o.id.startsWith("daily")) file(ctx, o.id).delete()
        save(ctx, l.filter { !it.id.startsWith("daily") })
    }

    fun addUri(ctx: Context, uri: Uri): Item {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { readCapped(it) } ?: throw IllegalStateException("Không mở được tệp")
        var name = "ảnh"
        try {
            ctx.contentResolver.query(uri, arrayOf("_display_name"), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
        } catch (_: Throwable) {}
        return addBytes(ctx, bytes, name, "")
    }

    fun addUrl(ctx: Context, text: String): Item {
        val u = extractUrl(text) ?: throw IllegalStateException("Không thấy đường link trong nội dung")
        val (bytes, finalUrl) = resolve(u)
        val nm = finalUrl.substringBefore('?').substringAfterLast('/').ifEmpty { URL(finalUrl).host }
        return addBytes(ctx, bytes, nm, u)
    }

    /** Link/nội dung chia sẻ này có phải ảnh/GIF không (để phân biệt với link Google Maps)? */
    fun looksLikeMedia(text: String): Boolean {
        val u = extractUrl(text)?.lowercase(Locale.ROOT) ?: return false
        if (u.contains("maps") || u.contains("goo.gl")) return false
        return Regex("imgur\\.com|giphy\\.com|tenor\\.com|gfycat|redd\\.it|\\.(gif|jpe?g|png|webp)(\\?|#|$)").containsMatchIn(u)
    }

    private fun extractUrl(t: String): String? = Regex("https?://[^\\s\"'<>]+").find(t)?.value?.trimEnd('.', ',', ')')

    private fun readCapped(ins: java.io.InputStream): ByteArray {
        val bo = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            bo.write(buf, 0, n)
            if (bo.size() > MAX_DOWNLOAD) throw IllegalStateException("Tệp quá lớn (> 15 MB)")
        }
        return bo.toByteArray()
    }

    private fun http(u: String): ByteArray {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        c.setRequestProperty("Accept", "image/gif,image/*,text/html;q=0.8,*/*;q=0.5")
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode} khi tải $u")
            return c.inputStream.use { readCapped(it) }
        } finally { c.disconnect() }
    }

    /** Chuyển link trang (imgur, giphy, tenor, bài đăng…) thành tệp ảnh/GIF thật. Trả về (dữ liệu, link cuối). */
    private fun resolve(start: String): Pair<ByteArray, String> {
        var u = start
        val cands = ArrayList<String>()
        Regex("imgur\\.com/(?:gallery/|a/)?([A-Za-z0-9]{5,8})(?:\\.[a-z0-9]+)?(?:[?#].*)?$").find(u)?.let { m ->
            if (!u.contains("/a/") && !u.contains("/gallery/")) {
                val id = m.groupValues[1]
                cands += listOf("https://i.imgur.com/$id.gif", "https://i.imgur.com/$id.jpg", "https://i.imgur.com/$id.png")
            }
        }
        Regex("giphy\\.com/(?:gifs|stickers|embed|media)/(?:[^/?#]*-)?([A-Za-z0-9]{8,})(?:/|\\?|#|$)").find(u)?.let { m ->
            cands += "https://media.giphy.com/media/${m.groupValues[1]}/giphy.gif"
        }
        cands += u
        var lastErr: Throwable? = null
        for (c in cands) {
            try {
                var cur = c
                for (hop in 0 until 3) {
                    val b = http(cur)
                    if (isImage(b)) return b to cur
                    val html = String(b, Charsets.UTF_8)
                    val next = ogImage(html) ?: break
                    cur = if (next.startsWith("//")) "https:$next" else next
                }
            } catch (t: Throwable) { lastErr = t }
        }
        throw IllegalStateException("Không lấy được ảnh/GIF từ link này" + (lastErr?.message?.let { " ($it)" } ?: ""))
    }

    private fun ogImage(html: String): String? {
        val keys = listOf("og:image:secure_url", "og:image", "twitter:image", "twitter:image:src")
        for (k in keys) {
            Regex("<meta[^>]+(?:property|name)=[\"']$k[\"'][^>]*content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.let {
                return it.groupValues[1].replace("&amp;", "&")
            }
            Regex("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]*(?:property|name)=[\"']$k[\"']", RegexOption.IGNORE_CASE).find(html)?.let {
                return it.groupValues[1].replace("&amp;", "&")
            }
        }
        return null
    }

    // ---------------------------------------------------------------- ảnh thu nhỏ
    fun thumb(ctx: Context, it: Item): Bitmap? = try {
        val f = file(ctx, it.id)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / s > 240) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (_: Throwable) { null }

    // ---------------------------------------------------------------- tạo khung hình để gửi
    private fun fit(src: Bitmap, w: Int, h: Int, fill: Boolean): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        val sc = if (fill) maxOf(w.toFloat() / src.width, h.toFloat() / src.height) else minOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val dw = src.width * sc
        val dh = src.height * sc
        val l = ((w - dw) / 2f).toInt(); val t = ((h - dh) / 2f).toInt()
        c.drawBitmap(src, null, Rect(l, t, l + dw.toInt(), t + dh.toInt()), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun jpeg(b: Bitmap, q0: Int): ByteArray {
        var q = q0
        while (true) {
            val bo = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.JPEG, q, bo)
            if (bo.size() < 60_000 || q <= 35) return bo.toByteArray()
            q -= 12
        }
    }

    private class Src(val bmp: Bitmap, val delay: Int)

    private fun decode(bytes: ByteArray, maxFrames: Int): List<Src> {
        if (isGif(bytes)) {
            try {
                val mv = Movie.decodeByteArray(bytes, 0, bytes.size)
                val dur = mv?.duration() ?: 0
                if (mv != null && dur > 0 && mv.width() > 0 && mv.height() > 0) {
                    val n = minOf(maxFrames, maxOf(2, dur / 100))
                    val step = dur / n
                    val out = ArrayList<Src>()
                    for (i in 0 until n) {
                        mv.setTime(i * step)
                        val bm = Bitmap.createBitmap(mv.width(), mv.height(), Bitmap.Config.ARGB_8888)
                        val cv = Canvas(bm)
                        cv.drawColor(Color.BLACK)
                        mv.draw(cv, 0f, 0f)
                        out.add(Src(bm, maxOf(80, step)))
                    }
                    return out
                }
            } catch (_: Throwable) {}
        }
        val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return emptyList()
        return listOf(Src(bm, 1000))
    }

    /**
     * Dựng toàn bộ khung hình cho mọi mục. Tự giảm chất lượng/số khung theo từng bậc cho tới khi VỪA bộ nhớ ESP32
     * (thay vì bỏ ảnh). Khung của hướng màn hình đang dùng được gửi TRƯỚC (hướng kia gửi sau) nên AOD chạy sớm hơn.
     */
    fun build(ctx: Context, landscapeFirst: Boolean): Built {
        val fill = Prefs.bool(ctx, "aod_fill", true)
        val maxF = Prefs.int(ctx, "aod_gifframes", 10).coerceIn(2, 24)
        val steps = if (Prefs.bool(ctx, "aod_light", false)) listOf(6 to 55, 4 to 45, 3 to 38)
        else listOf(maxF to 70, maxF to 55, (maxF / 2).coerceAtLeast(3) to 50, 4 to 42, 3 to 36)
        var last: Built? = null
        for ((f, q) in steps) {
            val b = buildOnce(ctx, minOf(f, maxF), q, fill, landscapeFirst)
            last = b
            if (b.skipped == 0) return b
        }
        return last!!
    }

    private fun buildOnce(ctx: Context, maxF: Int, q: Int, fill: Boolean, landscapeFirst: Boolean): Built {
        val cap = maxBytes(ctx)
        val first = ArrayList<FrameData>(); val second = ArrayList<FrameData>()
        var total = 0
        var skipped = 0
        var idx = 0
        for (item in list(ctx)) {
            val bytes = try { file(ctx, item.id).readBytes() } catch (_: Throwable) { skipped++; continue }
            val srcs = try { decode(bytes, maxF) } catch (_: Throwable) { emptyList() }
            if (srcs.isEmpty()) { skipped++; continue }
            val l = ArrayList<FrameData>(); val p = ArrayList<FrameData>()
            var sz = 0
            for (s in srcs) {
                val bl = fit(s.bmp, 480, 320, fill); val jl = jpeg(bl, q); bl.recycle()
                val bp = fit(s.bmp, 320, 480, fill); val jp = jpeg(bp, q); bp.recycle()
                s.bmp.recycle()
                l.add(FrameData(idx, 0, s.delay, jl)); p.add(FrameData(idx, 1, s.delay, jp))
                sz += jl.size + jp.size
            }
            if (first.size + second.size + l.size + p.size > MAX_FRAMES || total + sz > cap) { skipped++; continue }
            if (landscapeFirst) { first.addAll(l); second.addAll(p) } else { first.addAll(p); second.addAll(l) }
            total += sz; idx++
        }
        return Built(first + second, skipped, total)
    }
}
