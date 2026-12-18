package com.navimusic.bridge

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Tự bật/tắt Waze Mod theo Google Maps (để Waze chạy nền gửi giới hạn tốc độ):
 * - Mở Google Maps: Waze chưa chạy => đánh thức ngầm (liên kết app); 3 s vẫn chưa chạy => mở Waze ~1,5 s rồi đưa Google Maps lên lại.
 * - Google Maps dừng chỉ đường 20 s (hoặc mở Maps mà 10 phút không chỉ đường) => bấm nút "Tắt" trên thông báo Waze.
 * Chỉ tắt Waze nếu chính app đã mở nó. "Waze đang chạy" = có thông báo đang chạy của Waze.
 */
object WazeAuto {
    private const val MAPS = "com.google.android.apps.maps"
    private val OFF = listOf("tắt", "turn off", "thoát", "exit", "stop", "dừng", "close", "đóng", "quit")
    private val h = Handler(Looper.getMainLooper())

    @Volatile var launchedByUs = false
    private var launchedAt = 0L
    private var lastTry = 0L
    private var busy = false
    private var navSeen = false          // đã thấy Google Maps chỉ đường sau khi mở Waze
    private var navEndAt = 0L

    fun enabled(ctx: Context) = Prefs.bool(ctx, "waze_auto", false) && Prefs.bool(ctx, "waze_link", false)

    private fun log(m: String) = AppLog.add("WAZE", m)

    private fun pkg(ctx: Context): String? = WazeLink.hosts(ctx).firstOrNull()

    /** Waze đang chạy nền: có thông báo "đang chạy" (ongoing) của gói Waze. */
    fun running(ctx: Context): Boolean {
        val p = pkg(ctx) ?: return false
        val nl = NotifListener.inst ?: return WazeLink.fresh()
        return try {
            nl.activeNotifications?.any { it.packageName == p && (it.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 } == true
        } catch (_: Throwable) { WazeLink.fresh() }
    }

    /** Gọi từ dịch vụ Trợ năng khi màn hình Google Maps hiện lên. ctx = dịch vụ Trợ năng (được phép mở app khác). */
    fun onMapsOpened(ctx: Context) {
        if (!enabled(ctx) || busy) return
        val now = System.currentTimeMillis()
        if (now - lastTry < 60000) return
        if (running(ctx)) return
        val p = pkg(ctx)
        if (p == null) { log("Không thấy Waze Mod"); return }
        lastTry = now; busy = true
        log("Mở Google Maps: đánh thức Waze ngầm")
        WazeLink.granted(); WazeLink.tick(ctx.applicationContext, true)
        h.postDelayed({
            if (running(ctx)) { busy = false; log("Waze đã chạy ngầm (không nháy màn)"); markLaunched(); return@postDelayed }
            val li = ctx.packageManager.getLaunchIntentForPackage(p)
            if (li == null) { busy = false; log("Không mở được Waze"); return@postDelayed }
            try {
                ctx.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                markLaunched()
                log("Mở Waze 1,5 s")
            } catch (t: Throwable) { busy = false; log("Không mở được Waze: ${t.message}"); return@postDelayed }
            h.postDelayed({
                busy = false
                val mi = ctx.packageManager.getLaunchIntentForPackage(MAPS)
                try { if (mi != null) ctx.startActivity(mi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) ; log("Quay lại Google Maps") }
                catch (t: Throwable) { log("Không quay lại được Google Maps: ${t.message}") }
            }, 1500)
        }, 3000)
    }

    private fun markLaunched() { launchedByUs = true; launchedAt = System.currentTimeMillis(); navSeen = false; navEndAt = 0L }

    /** Gọi mỗi giây từ BridgeService với trạng thái chỉ đường Google Maps. */
    fun tick(ctx: Context, googleNav: Boolean) {
        if (!launchedByUs) return
        val now = System.currentTimeMillis()
        if (googleNav) { navSeen = true; navEndAt = 0L; return }
        if (navSeen && navEndAt == 0L) navEndAt = now
        val stop = (navSeen && now - navEndAt > 20000) || (!navSeen && now - launchedAt > 10 * 60000L)
        if (!stop || !enabled(ctx)) return
        launchedByUs = false
        log(if (navSeen) "Google Maps dừng chỉ đường: tắt Waze" else "10 phút không chỉ đường: tắt Waze")
        turnOff(ctx)
    }

    /** Bấm nút "Tắt" trên thông báo của Waze. */
    fun turnOff(ctx: Context) {
        val p = pkg(ctx) ?: return
        val nl = NotifListener.inst ?: run { log("Chưa có quyền đọc thông báo: không tắt được Waze"); return }
        try {
            for (sbn in nl.activeNotifications.orEmpty()) {
                if (sbn.packageName != p) continue
                val a = sbn.notification.actions?.firstOrNull { x -> val t = x.title?.toString()?.lowercase().orEmpty(); OFF.any { t.contains(it) } } ?: continue
                a.actionIntent.send()
                log("Đã bấm \"${a.title}\" trên thông báo Waze")
                return
            }
            log("Không thấy nút Tắt trên thông báo Waze")
        } catch (t: Throwable) { log("Lỗi tắt Waze: ${t.message}") }
    }
}
