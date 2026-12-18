package com.navimusic.bridge

import com.navimusic.ytm.R
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.RectF
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.provider.Settings
import android.service.quicksettings.TileService
import android.widget.Toast

/** Bật/tắt nhanh tính năng Trợ năng (tự nhận điểm đến) từ widget màn hình chính và ô cài đặt nhanh. */
object QuickToggle {
    fun flag(ctx: Context) = Prefs.bool(ctx, "autodest", true)

    /** Dịch vụ Trợ năng của app đã được cấp trong Cài đặt hệ thống chưa. */
    fun serviceGranted(ctx: Context): Boolean {
        val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(ctx.packageName) && s.contains("MapsA11yService")
    }

    /** Xanh lá chỉ khi tính năng BẬT và hệ thống đã cấp dịch vụ Trợ năng. */
    fun effectiveOn(ctx: Context) = flag(ctx) && serviceGranted(ctx)

    const val ADB_CMD = "adb shell pm grant com.navimusic.bridge android.permission.WRITE_SECURE_SETTINGS"

    /** Đã cấp quyền đặc biệt WRITE_SECURE_SETTINGS (cấp 1 lần bằng adb) → app tự bật/tắt được dịch vụ Trợ năng. */
    fun canWriteSecure(ctx: Context) =
        ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** Bật/tắt dịch vụ Trợ năng của chính app trong cài đặt hệ thống. Cần canWriteSecure(). */
    fun setServiceEnabled(ctx: Context, on: Boolean): Boolean {
        return try {
            val cr = ctx.contentResolver
            val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val list = cur.split(':').filter { it.isNotBlank() }.toMutableList()
            val mine = list.filter { it.contains(ctx.packageName) && it.contains("MapsA11yService") }
            list.removeAll(mine.toSet())
            if (on) list.add(ComponentName(ctx, MapsA11yService::class.java).flattenToString())
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, if (list.isEmpty()) 0 else 1)
            true
        } catch (t: Throwable) {
            AppLog.add("TRỢ NĂNG", "Không đổi được dịch vụ Trợ năng: ${t.message}")
            false
        }
    }

    fun toggle(ctx: Context) {
        if (canWriteSecure(ctx)) {
            // Có quyền đặc biệt: bật/tắt THẬT dịch vụ Trợ năng của hệ thống
            val target = !effectiveOn(ctx)
            Prefs.putBool(ctx, "autodest", target)
            val ok = setServiceEnabled(ctx, target)
            AppLog.add("TRỢ NĂNG", "Widget: " + (if (target) "BẬT" else "TẮT") + " dịch vụ Trợ năng" + if (ok) "" else " (lỗi)")
            Toast.makeText(ctx, I18n.tr(ctx, "Trợ năng: " + (if (target) "BẬT" else "TẮT")), Toast.LENGTH_SHORT).show()
            refreshAll(ctx)
            return
        }
        val now = !flag(ctx)
        Prefs.putBool(ctx, "autodest", now)
        AppLog.add("TRỢ NĂNG", "Bật/tắt nhanh: " + if (now) "BẬT" else "TẮT")
        if (now && !serviceGranted(ctx)) {
            Toast.makeText(ctx, I18n.tr(ctx, "Chưa cấp quyền Trợ năng: mở NaviMusic Bridge → tab Thiết lập → Trợ năng"), Toast.LENGTH_LONG).show()
        }
        refreshAll(ctx)
    }

    /** Icon nút kết nối: vòng tròn màu + ký hiệu nguồn (⏻). xanh = đã nối ESP32, vàng = đang tìm, đỏ = đã dừng. */
    fun powerIcon(color: Int, size: Int = 160): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val R = size * 0.46f
        c.drawCircle(cx, cy, R, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE
            strokeWidth = size * 0.065f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val r = R * 0.5f
        c.drawArc(RectF(cx - r, cy - r + size * 0.02f, cx + r, cy + r + size * 0.02f), 300f, 300f, false, p)
        c.drawLine(cx, cy - R * 0.6f, cx, cy - R * 0.05f, p)
        return bmp
    }

    fun refreshAll(ctx: Context) {
        try { QuickWidget.updateAll(ctx) } catch (_: Throwable) {}
        try { TileService.requestListeningState(ctx, ComponentName(ctx, QuickTile::class.java)) } catch (_: Throwable) {}
    }

    /** Icon ứng dụng + huy hiệu tròn: xanh lá có dấu tích (BẬT) hoặc đỏ có dấu X (TẮT). */
    fun badgedIcon(ctx: Context, on: Boolean, size: Int = 160): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        try {
            val d = ctx.resources.getDrawable(R.mipmap.ic_launcher, null)
            d.setBounds(0, 0, size, size)
            d.draw(c)
        } catch (_: Throwable) {}
        val r = size * 0.21f
        val cx = size - r - size * 0.055f
        val cy = size - r - size * 0.055f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) 0xFF22C55E.toInt() else 0xFFEF4444.toInt() }
        c.drawCircle(cx, cy, r + size * 0.03f, ring)
        c.drawCircle(cx, cy, r, fill)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = size * 0.045f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        if (on) {
            c.drawLine(cx - r * 0.45f, cy, cx - r * 0.1f, cy + r * 0.38f, p)
            c.drawLine(cx - r * 0.1f, cy + r * 0.38f, cx + r * 0.5f, cy - r * 0.38f, p)
        } else {
            c.drawLine(cx - r * 0.38f, cy - r * 0.38f, cx + r * 0.38f, cy + r * 0.38f, p)
            c.drawLine(cx + r * 0.38f, cy - r * 0.38f, cx - r * 0.38f, cy + r * 0.38f, p)
        }
        return bmp
    }
}
