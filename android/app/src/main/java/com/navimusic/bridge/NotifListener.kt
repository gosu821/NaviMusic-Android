package com.navimusic.bridge

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Đọc thông báo dẫn đường của Google Maps và đẩy sang BridgeService. Đồng thời cấp quyền đọc MediaSession. */
class NotifListener : NotificationListenerService() {
    companion object { @Volatile var inst: NotifListener? = null }

    /** Id (như gửi sang ESP32) của các thông báo còn trên điện thoại. */
    fun forwardedIds(): List<Int> = try {
        activeNotifications?.mapNotNull { NotifForward.extract(applicationContext, it)?.id }.orEmpty()
    } catch (_: Throwable) { emptyList() }

    /** Các thông báo đang còn (đã lọc) để gửi lại sang ESP32 sau khi nối lại. */
    fun activeMsgs(): List<NotifForward.Msg> = try {
        activeNotifications?.mapNotNull { NotifForward.extract(applicationContext, it) }.orEmpty()
    } catch (_: Throwable) { emptyList() }

    /** Xóa trên điện thoại các thông báo có id này (null = mọi thông báo đã gửi sang ESP32). */
    fun cancelIds(ids: Set<Int>?) {
        try {
            activeNotifications?.forEach { sbn ->
                if (!sbn.isClearable) return@forEach
                val m = NotifForward.extract(applicationContext, sbn) ?: return@forEach
                if (ids == null || m.id in ids) cancelNotification(sbn.key)
            }
        } catch (_: Throwable) {}
    }
    private val main = Handler(Looper.getMainLooper())
    private val MAPS = "com.google.android.apps.maps"

    private fun isNav(sbn: StatusBarNotification) =
        sbn.packageName == MAPS && (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

    private fun handle(sbn: StatusBarNotification) {
        if (!isNav(sbn)) return
        try {
            val info = NavExtractor.extract(applicationContext, sbn)
            if (info != null) Bus.onNav?.invoke(info)
        } catch (e: Exception) {
            Bus.navDebug = "Lỗi đọc thông báo: ${e.message}"
        }
    }

    @Suppress("DEPRECATION")
    private fun captureMediaArt(sbn: StatusBarNotification) {
        val n = sbn.notification
        val isMedia = n.category == Notification.CATEGORY_TRANSPORT || n.extras.containsKey("android.mediaSession")
        if (!isMedia) return
        try {
            var bmp = n.getLargeIcon()?.let { NavExtractor.drawableToBitmap(it.loadDrawable(applicationContext)) }
            if (bmp == null) bmp = n.extras.get("android.largeIcon") as? android.graphics.Bitmap
            if (bmp != null) {
                val title = n.extras.getCharSequence("android.title")?.toString()?.trim().orEmpty()
                Bus.notifArt[sbn.packageName] = ArtEntry(title, bmp)
                Bus.onArt?.invoke()                    // báo service thử gửi lại ảnh bìa ngay
            }
        } catch (_: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try { if (Calls.onPosted(applicationContext, sbn)) Bus.onCall?.invoke() } catch (_: Throwable) {}
        if (isNav(sbn)) main.post { handle(sbn) } else { captureMediaArt(sbn); forward(sbn) }
    }

    private fun forward(sbn: StatusBarNotification) {
        try {
            val m = NotifForward.extract(applicationContext, sbn) ?: return
            Bus.onNotif?.invoke(m)
        } catch (_: Throwable) {}
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (Calls.onRemoved(sbn)) Bus.onCall?.invoke()
        if (isNav(sbn)) main.post { Bus.onNav?.invoke(null) }
        else if (sbn.packageName in NotifForward.allowed(applicationContext)) Bus.onNotifGone?.invoke(NotifForward.idOf(sbn))
    }

    override fun onListenerDisconnected() { if (inst === this) inst = null }

    override fun onListenerConnected() {
        inst = this
        Bus.onListener?.invoke()
        try {
            activeNotifications?.forEach { if (isNav(it)) main.post { handle(it) } else captureMediaArt(it) }
        } catch (_: Exception) {}
    }
}
