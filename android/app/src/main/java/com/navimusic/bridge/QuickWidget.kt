package com.navimusic.bridge

import com.navimusic.ytm.R
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast

/**
 * Widget 2–4 nút (không chữ; icon đổi màu theo trạng thái; ô AOD và Reset bật/tắt trong tab Cài đặt):
 *  1) Trợ năng — icon app + huy hiệu xanh lá (BẬT) / đỏ (TẮT). Có quyền WRITE_SECURE_SETTINGS: chạm là bật/tắt thật;
 *     chưa có: chạm mở Cài đặt Trợ năng (Android không cho app tự cấp dịch vụ Trợ năng).
 *  2) Kết nối — chạm để DỪNG / BẮT ĐẦU dịch vụ cầu nối. Xanh = đã nối ESP32, vàng = đang tìm, đỏ = đã dừng.
 *  4) AOD — bật/tắt nhanh màn hình chờ (ảnh/GIF/đồng hồ) trên ESP32, không phụ thuộc thời gian chờ. Xanh = đang AOD.
 *  3) Reset — chạm 1 lần = reset nhanh (nối lại BLE, nạp lại nhạc/bản đồ); chạm lại trong 2,5 giây = reset toàn bộ (khởi động lại ESP32).
 */
class QuickWidget : AppWidgetProvider() {
    companion object {
        const val ACTION_TOGGLE = "com.navimusic.bridge.TOGGLE_A11Y"
        const val ACTION_CONN = "com.navimusic.bridge.TOGGLE_CONN"
        const val ACTION_RESET = "com.navimusic.bridge.WIDGET_RESET"
        const val ACTION_AOD = "com.navimusic.bridge.WIDGET_AOD"
        private const val DOUBLE_MS = 2500L

        fun updateAll(ctx: Context) {
            try {
                val m = AppWidgetManager.getInstance(ctx)
                val ids = m.getAppWidgetIds(ComponentName(ctx, QuickWidget::class.java))
                if (ids.isNotEmpty()) update(ctx, m, ids)
            } catch (_: Throwable) {}
        }

        private fun bc(ctx: Context, code: Int, action: String) = PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, QuickWidget::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0x80FFFFFF.toInt()
        private const val GOOD = 0xFF2BD36B.toInt()
        private const val WARN = 0xFFF5A623.toInt()
        private const val BAD = 0xFFFF453A.toInt()

        private fun update(ctx: Context, m: AppWidgetManager, ids: IntArray) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_quick)
            val px = 144

            // --- Bật tính năng (Trợ năng): icon trắng = bật, xám = tắt ---
            val on = QuickToggle.effectiveOn(ctx)
            val granted = QuickToggle.serviceGranted(ctx)
            val canWrite = QuickToggle.canWriteSecure(ctx)
            v.setImageViewBitmap(R.id.w_img_a, NIcons.bitmap("person", px, if (on) GOOD else GREY))
            v.setContentDescription(R.id.w_img_a, I18n.tr(ctx, if (on) "Trợ năng BẬT" else if (!granted && !canWrite) "Cấp quyền" else "Trợ năng TẮT"))
            val pa = if (!canWrite && !granted)
                PendingIntent.getActivity(ctx, 10, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            else bc(ctx, 11, ACTION_TOGGLE)
            v.setOnClickPendingIntent(R.id.w_cell_a, pa)

            // --- Kết nối: xanh = đã nối, vàng = đang tìm, đỏ = đã dừng ---
            val running = BridgeService.isRunning
            val linked = BridgeService.connected
            val col = when { !running -> BAD; linked -> GOOD; else -> WARN }
            v.setImageViewBitmap(R.id.w_img_b, NIcons.bitmap("power", px, col))
            v.setContentDescription(R.id.w_img_b, I18n.tr(ctx, if (!running) "Đã dừng" else if (linked) "Đã nối ESP32" else "Đang tìm…"))
            val pb = if (running) bc(ctx, 21, ACTION_CONN)
            else if (Build.VERSION.SDK_INT >= 26)
                PendingIntent.getForegroundService(ctx, 22, Intent(ctx, BridgeService::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            else bc(ctx, 21, ACTION_CONN)
            v.setOnClickPendingIntent(R.id.w_cell_b, pb)

            // --- Tùy chọn: Reset (icon reset Nothing; đỏ = đang chờ chạm lần 2 để reset toàn bộ) ---
            val showReset = Prefs.bool(ctx, "w_reset", true)
            val armed = System.currentTimeMillis() - lastResetTap(ctx) < DOUBLE_MS
            v.setViewVisibility(R.id.w_cell_c, if (showReset) View.VISIBLE else View.GONE)
            v.setImageViewBitmap(R.id.w_img_c, NIcons.bitmap("reset", px, if (armed) BAD else WHITE))
            v.setContentDescription(R.id.w_img_c, I18n.tr(ctx, if (armed) "Chạm lại = TOÀN BỘ" else "Reset"))
            v.setOnClickPendingIntent(R.id.w_cell_c, bc(ctx, 31, ACTION_RESET))

            // --- Tùy chọn: AOD ---
            val showAod = Prefs.bool(ctx, "w_aod", true)
            val aod = BridgeService.aodOn
            v.setViewVisibility(R.id.w_cell_d, if (showAod) View.VISIBLE else View.GONE)
            v.setImageViewBitmap(R.id.w_img_d, NIcons.bitmap("aod", px, if (aod) GOOD else GREY))
            v.setContentDescription(R.id.w_img_d, I18n.tr(ctx, if (aod) "AOD BẬT" else "AOD"))
            v.setOnClickPendingIntent(R.id.w_cell_d, bc(ctx, 41, ACTION_AOD))

            for (id in ids) m.updateAppWidget(id, v)
        }

        private fun lastResetTap(ctx: Context) = Prefs.str(ctx, "w_reset_at", "0").toLongOrNull() ?: 0L
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        update(context, appWidgetManager, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE -> QuickToggle.toggle(context)
            ACTION_CONN -> BridgeService.sleepThenStop(context)   // tắt: ESP32 tắt màn (ngủ nhẹ) rồi ngắt kết nối; bật: tìm + nối, ESP32 tự thức
            ACTION_RESET -> handleReset(context)
            ACTION_AOD -> {
                if (!BridgeService.isRunning || !BridgeService.connected) {
                    Toast.makeText(context, I18n.tr(context, "Chưa nối ESP32 – hãy bắt đầu cầu nối trước"), Toast.LENGTH_SHORT).show()
                } else {
                    val on = !BridgeService.aodOn
                    Prefs.putInt(context, "aod_req", if (on) 1 else 0)
                    BridgeService.aodOn = on          // hiện trạng thái ngay, ESP32 sẽ xác nhận lại bằng AODS
                    updateAll(context)
                }
            }
        }
    }

    private fun handleReset(ctx: Context) {
        if (!BridgeService.isRunning) {
            Toast.makeText(ctx, I18n.tr(ctx, "Dịch vụ đang dừng – bấm nút giữa để bắt đầu"), Toast.LENGTH_SHORT).show()
            return
        }
        val now = System.currentTimeMillis()
        val full = now - lastResetTap(ctx) < DOUBLE_MS
        Prefs.putInt(ctx, "reset_req", if (full) 2 else 1)     // 1 = reset nhanh, 2 = khởi động lại ESP32
        Prefs.putInt(ctx, "music_req", 1)
        Prefs.putStr(ctx, "w_reset_at", if (full) "0" else now.toString())
        AppLog.add("RESET", "Widget: " + if (full) "reset TOÀN BỘ" else "reset nhanh")
        Toast.makeText(ctx, I18n.tr(ctx, if (full) "Reset toàn bộ: khởi động lại ESP32" else "Reset nhanh – chạm lại trong 2,5 giây để reset toàn bộ"), Toast.LENGTH_SHORT).show()
        updateAll(ctx)
        if (!full) {
            val pr = goAsync()
            Handler(Looper.getMainLooper()).postDelayed({ updateAll(ctx); pr.finish() }, DOUBLE_MS + 200)
        }
    }
}
