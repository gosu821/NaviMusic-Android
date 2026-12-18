package com.navimusic.bridge

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager

/**
 * Cuộc gọi đến (điện thoại, Zalo, Messenger, Telegram…): đọc từ thông báo cuộc gọi đang đổ chuông.
 * - Android 14+: thông báo kiểu CallStyle có loại cuộc gọi + intent Nghe / Từ chối.
 * - Còn lại: thông báo loại CALL (hoặc toàn màn hình) có nút Nghe + Từ chối (nhận theo chữ trên nút).
 * - Dự phòng cho cuộc gọi điện thoại thường: TelecomManager (cần quyền ANSWER_PHONE_CALLS).
 */
object Calls {
    class Info(val key: String, val pkg: String, val app: String, val name: String)

    @Volatile var ringing: Info? = null
    @Volatile private var ringSbn: StatusBarNotification? = null

    fun enabled(ctx: Context) = Prefs.bool(ctx, "call_on", true)

    private val ANS = listOf("answer", "accept", "trả lời", "tra loi", "nghe", "chấp nhận", "bắt máy", "pick up")
    private val DEC = listOf("decline", "reject", "từ chối", "tu choi", "dismiss", "bỏ qua", "hang up", "gác máy", "ignore")

    private fun action(n: Notification, words: List<String>): PendingIntent? =
        n.actions?.firstOrNull { a -> val t = a.title?.toString()?.lowercase().orEmpty(); words.any { t.contains(it) } }?.actionIntent

    @Suppress("DEPRECATION")
    private fun styleIntent(n: Notification, answer: Boolean): PendingIntent? {
        if (Build.VERSION.SDK_INT < 34) return null
        val ex = n.extras
        return if (answer) ex.getParcelable(Notification.EXTRA_ANSWER_INTENT) as? PendingIntent
        else (ex.getParcelable(Notification.EXTRA_DECLINE_INTENT) as? PendingIntent) ?: (ex.getParcelable(Notification.EXTRA_HANG_UP_INTENT) as? PendingIntent)
    }

    /** Thông báo này có phải cuộc gọi ĐANG ĐỔ CHUÔNG không. */
    fun isRinging(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (Build.VERSION.SDK_INT >= 34) {
            val ct = n.extras.getInt(Notification.EXTRA_CALL_TYPE, 0)
            if (ct == 1) return true                     // CallStyle.CALL_TYPE_INCOMING
            if (ct != 0) return false                    // đang gọi / sàng lọc
        }
        val isCall = n.category == Notification.CATEGORY_CALL || n.fullScreenIntent != null
        return isCall && action(n, ANS) != null && action(n, DEC) != null
    }

    private fun nameOf(n: Notification): String {
        val ex = n.extras
        if (Build.VERSION.SDK_INT >= 28) {
            @Suppress("DEPRECATION")
            val p = if (Build.VERSION.SDK_INT >= 34) ex.getParcelable(Notification.EXTRA_CALL_PERSON) as? android.app.Person else null
            p?.name?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return (ex.getCharSequence(Notification.EXTRA_TITLE) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
    }

    /** Gọi từ NotifListener mỗi khi có thông báo mới/đổi. Trả về true nếu trạng thái đổ chuông thay đổi. */
    fun onPosted(ctx: Context, sbn: StatusBarNotification): Boolean {
        if (sbn.packageName == ctx.packageName) return false
        val cur = ringing
        if (!enabled(ctx) || !isRinging(sbn)) {
            if (cur != null && cur.key == sbn.key) { ringing = null; ringSbn = null; return true }   // đã nghe / hết đổ chuông
            return false
        }
        val app = try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { sbn.packageName.substringAfterLast('.') }
        val info = Info(sbn.key, sbn.packageName, NotifForward.ascii(app, 14).ifEmpty { "App" }, NotifForward.ascii(nameOf(sbn.notification), 40))
        ringSbn = sbn
        if (cur != null && cur.key == info.key && cur.name == info.name) return false
        ringing = info
        return true
    }

    fun onRemoved(sbn: StatusBarNotification): Boolean {
        val cur = ringing ?: return false
        if (cur.key != sbn.key) return false
        ringing = null; ringSbn = null
        return true
    }

    /** Nghe (answer = true) / Từ chối. Trả về mô tả cho nhật ký. */
    @Suppress("DEPRECATION")
    fun act(ctx: Context, answer: Boolean): String {
        val sbn = ringSbn ?: return "Không còn cuộc gọi đang đổ chuông"
        val n = sbn.notification
        val pi = styleIntent(n, answer) ?: action(n, if (answer) ANS else DEC)
        if (pi != null) {
            return try { pi.send(); if (answer) "Đã bấm Nghe" else "Đã bấm Từ chối" } catch (t: Throwable) { "Lỗi gửi lệnh: ${t.message}" }
        }
        val tm = ctx.getSystemService(TelecomManager::class.java)
        if (tm != null && sbn.packageName == tm.defaultDialerPackage &&
            ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            return try {
                if (answer) { tm.acceptRingingCall(); "Đã nghe (Telecom)" }
                else if (Build.VERSION.SDK_INT >= 28) { tm.endCall(); "Đã từ chối (Telecom)" }
                else "Android quá cũ để từ chối"
            } catch (t: Throwable) { "Lỗi Telecom: ${t.message}" }
        }
        return "Không tìm thấy nút Nghe/Từ chối trong thông báo cuộc gọi"
    }
}
