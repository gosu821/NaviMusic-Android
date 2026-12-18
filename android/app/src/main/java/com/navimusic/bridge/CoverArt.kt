package com.navimusic.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.min

/** Lấy ảnh bìa bài đang phát (dạng audio: ảnh vuông album/bài hát), cắt vuông giữa và nén JPEG 320x320. */
object CoverArt {
    const val SIZE = 320

    /** Trả về (bitmap, tên nguồn). Chạy trên luồng nền. */
    fun load(ctx: Context, md: MediaMetadata?, pkg: String): Pair<Bitmap?, String> {
        if (md != null) {
            val bmpKeys = listOf(
                MediaMetadata.METADATA_KEY_ALBUM_ART to "metadata:ALBUM_ART",
                MediaMetadata.METADATA_KEY_ART to "metadata:ART",
                MediaMetadata.METADATA_KEY_DISPLAY_ICON to "metadata:DISPLAY_ICON"
            )
            for ((k, label) in bmpKeys) md.getBitmap(k)?.let { return it to label }
            val uriKeys = listOf(
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI to "uri:ALBUM_ART_URI",
                MediaMetadata.METADATA_KEY_ART_URI to "uri:ART_URI",
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI to "uri:DISPLAY_ICON_URI"
            )
            for ((k, label) in uriKeys) {
                val s = md.getString(k)
                if (!s.isNullOrBlank()) fromUri(ctx, s)?.let { return it to label }
            }
        }
        // Ảnh trong thông báo chỉ dùng khi đúng bài đang phát (tránh gửi nhầm ảnh bài trước khi next bài)
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val e = Bus.notifArt[pkg]
        if (e != null && title.isNotEmpty() && e.title.equals(title, ignoreCase = true)) return e.bmp to "thông báo trình phát"
        return null to (if (e != null) "ảnh trong thông báo là của bài khác, chờ cập nhật" else "không có ảnh bìa")
    }

    private fun fromUri(ctx: Context, s: String): Bitmap? = try {
        val uri = Uri.parse(s)
        when (uri.scheme?.lowercase()) {
            "http", "https" -> {
                val c = URL(s).openConnection() as HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 8000
                try {
                    if (c.responseCode == 200) c.inputStream.use { BitmapFactory.decodeStream(it) } else null
                } finally { c.disconnect() }
            }
            "content", "file", "android.resource" ->
                ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            else -> null
        }
    } catch (_: Exception) { null }

    /** Cắt vuông ở giữa (bỏ phần viền nếu là ảnh 16:9), co về 320x320, nén JPEG baseline. */
    fun toJpeg(src0: Bitmap, size: Int = SIZE): ByteArray? = try {
        val src = if (src0.config == Bitmap.Config.HARDWARE) src0.copy(Bitmap.Config.ARGB_8888, false) else src0
        val side = min(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val sc = if (side == size) sq else Bitmap.createScaledBitmap(sq, size, size, true)
        var q = 72
        var out: ByteArray
        while (true) {
            val bo = ByteArrayOutputStream()
            sc.compress(Bitmap.CompressFormat.JPEG, q, bo)
            out = bo.toByteArray()
            if (out.size <= 80000 || q <= 30) break
            q -= 10
        }
        out
    } catch (_: Exception) { null }
}
