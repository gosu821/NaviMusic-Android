package com.navimusic.bridge

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.os.Bundle
import android.service.notification.StatusBarNotification
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Chọn lọc thông báo của điện thoại (Messenger, Zalo, SMS…) để gửi sang ESP32 và hiện khi vuốt xuống.
 * ESP32 chỉ hiển thị chữ không dấu (ASCII) nên nội dung được bỏ dấu ở đây.
 */
object NotifForward {
    class Msg(val id: Int, val key: Int, val pkg: String, val app: String, val title: String, val text: String)

    /** Ứng dụng nhắn tin phổ biến được bật sẵn lần đầu. */
    val DEFAULT_APPS = setOf(
        "com.facebook.orca", "com.zing.zalo", "org.telegram.messenger", "com.whatsapp", "com.viber.voip",
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.google.android.dialer",
        "com.google.android.gm", "com.instagram.android"
    )

    const val BG_R = 24; const val BG_G = 32; const val BG_B = 32      // = 0x1904 (RGB565) = nền 1 thông báo trên ESP32

    private val icons = ConcurrentHashMap<Int, ByteArray>()
    fun iconByKey(key: Int): ByteArray? = icons[key]

    fun enabled(ctx: Context) = Prefs.bool(ctx, "notif_on", true)

    fun allowed(ctx: Context): Set<String> {
        val s = Prefs.str(ctx, "notif_apps", "\u0000")
        if (s == "\u0000") return DEFAULT_APPS
        return s.split(",").filter { it.isNotBlank() }.toSet()
    }

    fun setAllowed(ctx: Context, set: Set<String>) = Prefs.putStr(ctx, "notif_apps", set.joinToString(","))

    fun keyOf(pkg: String) = pkg.hashCode() and 0xFFFF
    fun idOf(sbn: StatusBarNotification) = sbn.key.hashCode() and 0xFFFF

    fun ascii(s: String?, max: Int): String {
        if (s.isNullOrBlank()) return ""
        val n = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd').replace('Đ', 'D')
        return n.map { if (it == '\n' || it == '\r' || it == '\t') ' ' else it }
            .filter { it.code in 32..126 && it != '|' }.joinToString("").replace(Regex("\\s+"), " ").trim().take(max)
    }

    private fun appLabel(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg.substringAfterLast('.') }

    /** Trả về null nếu thông báo này không nên gửi sang ESP32. */
    @Suppress("DEPRECATION")
    fun extract(ctx: Context, sbn: StatusBarNotification): Msg? {
        if (!enabled(ctx)) return null
        val pkg = sbn.packageName
        if (pkg == ctx.packageName) return null
        if (pkg !in allowed(ctx)) return null
        val n = sbn.notification
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0 || (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS) return null
        val ex = n.extras
        var title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        var text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (text.isBlank()) {            // kiểu hội thoại (MessagingStyle): lấy tin cuối cùng
            try {
                val arr = ex.getParcelableArray("android.messages")
                val last = arr?.lastOrNull() as? Bundle
                if (last != null) {
                    val t = last.getCharSequence("text")?.toString().orEmpty()
                    val sender = last.getCharSequence("sender")?.toString().orEmpty()
                    text = if (sender.isNotBlank() && sender != title) "$sender: $t" else t
                }
            } catch (_: Throwable) {}
        }
        title = ascii(title, 40); text = ascii(text, 120)
        if (title.isEmpty() && text.isEmpty()) return null
        if (title.isEmpty()) { title = ascii(appLabel(ctx, pkg), 40) }
        val key = keyOf(pkg)
        ensureIcon(ctx, pkg, key)
        return Msg(idOf(sbn), key, pkg, ascii(appLabel(ctx, pkg), 12).ifEmpty { "App" }, title, text)
    }

    /** Dựng icon ứng dụng 32x32 RGB565 (little-endian) trên nền thông báo của ESP32, cắt tròn. */
    fun ensureIcon(ctx: Context, pkg: String, key: Int) {
        if (icons.containsKey(key)) return
        try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.rgb(BG_R, BG_G, BG_B))
            val p = Path().apply { addCircle(16f, 16f, 16f, Path.Direction.CW) }
            c.clipPath(p)
            d.setBounds(0, 0, 32, 32)
            d.draw(c)
            val out = ByteArray(2048)
            var o = 0
            for (y in 0 until 32) for (x in 0 until 32) {
                val px = bmp.getPixel(x, y)
                val v = ((Color.red(px) shr 3) shl 11) or ((Color.green(px) shr 2) shl 5) or (Color.blue(px) shr 3)
                out[o++] = (v and 0xFF).toByte(); out[o++] = ((v shr 8) and 0xFF).toByte()
            }
            bmp.recycle()
            icons[key] = out
        } catch (_: Throwable) {}
    }

    data class AppInfo(val pkg: String, val label: String)

    fun launchableApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(i, PackageManager.MATCH_ALL)
        return list.map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }
}
