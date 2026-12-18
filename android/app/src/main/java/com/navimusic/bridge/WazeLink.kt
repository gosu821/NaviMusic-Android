package com.navimusic.bridge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import com.wazemod.api.IWazeModData
import com.wazemod.api.IWazeModListener

/**
 * Liên kết ứng dụng với Waze Mod (Data API, AIDL, Waze Mod V14+): đọc giới hạn tốc độ ngay trên điện thoại
 * rồi gửi sang ESP32 qua kết nối BLE sẵn có (không cần bật HUD Link trong Waze).
 * Cấp quyền một lần bằng nút trong app (REQUEST_ACCESS). Waze Mod phải đang chạy.
 */
object WazeLink {
    const val ACT_BIND = "com.wazemod.api.action.BIND"
    const val ACT_ACCESS = "com.wazemod.api.action.REQUEST_ACCESS"

    @Volatile var lim = 0              // km/h, 0 = đường chưa có biển
    @Volatile var spd = 0
    @Volatile var nav = false
    @Volatile var turn = 0             // mã rẽ Waze Mod (0 không, 1 thẳng, 2 trái, 3 phải, 4/5 chếch, 6/7 gắt, 8 quay đầu, 10-12/19/20 vòng xuyến, 13/14 giữ làn, 15/16 ra nhánh, 17 đến nơi)
    @Volatile var turnM = -1           // mét tới chỗ rẽ (-1 = không có)
    @Volatile var exitNo = 0
    @Volatile var street = ""          // đường đang đi
    @Volatile var nextStreet = ""      // đường sẽ rẽ vào
    @Volatile var eta = ""             // giờ đến
    @Volatile var etaMin = -1
    @Volatile var remainM = -1
    @Volatile var alerts: List<IntArray> = emptyList()   // [loại, mét, giá trị], gần -> xa (tối đa 3)
    @Volatile var avgZone = false
    @Volatile var avgRemainM = 0
    @Volatile var at = 0L              // lần cuối nhận dữ liệu
    @Volatile var state = "Chưa liên kết"
    @Volatile var noAccess = false     // Waze Mod từ chối (chưa cấp quyền / đã thu hồi)

    private var svc: IWazeModData? = null
    private var bound = false
    private var appCtx: Context? = null
    private var lastTry = 0L

    /** Các gói trả lời BIND (Waze Mod có thể dùng tên gói com.waze hoặc com.chisadin.wazemod). */
    fun hosts(ctx: Context): List<String> = try {
        ctx.packageManager.queryIntentServices(Intent(ACT_BIND), 0).mapNotNull { it.serviceInfo?.packageName }.distinct()
    } catch (_: Throwable) { emptyList() }

    fun fresh() = svc != null && System.currentTimeMillis() - at < 10000

    private val listener = object : IWazeModListener.Stub() {
        override fun onUpdate(snapshot: Bundle?) { if (snapshot != null) take(snapshot) }
        override fun onRevoked() { noAccess = true; state = "Waze Mod đã thu hồi quyền"; appCtx?.let { stop(it) } }
    }

    private fun take(b: Bundle) {
        lim = b.getInt("speed_limit", 0).let { if (it in 1..150) it else 0 }
        spd = b.getInt("speed", 0)
        nav = b.getBoolean("navigating", false)
        turn = b.getInt("turn", 0)
        turnM = if (b.containsKey("turn_distance_m")) b.getInt("turn_distance_m", -1) else -1
        exitNo = b.getInt("roundabout_exit", 0)
        street = b.getString("current_street") ?: ""
        nextStreet = b.getString("next_street") ?: ""
        eta = b.getString("eta_clock") ?: ""
        etaMin = if (b.containsKey("eta_minutes")) b.getInt("eta_minutes", -1) else -1
        remainM = if (b.containsKey("remaining_m")) b.getInt("remaining_m", -1) else -1
        alerts = try {
            @Suppress("DEPRECATION")
            (b.getParcelableArray("alerts") ?: emptyArray()).mapNotNull { p ->
                val a = p as? Bundle ?: return@mapNotNull null
                val k = a.getInt("type", 0)
                if (k <= 0) null else intArrayOf(k, if (a.containsKey("distance_m")) a.getInt("distance_m", -1) else -1, a.getInt("value", 0))
            }.take(3)
        } catch (_: Throwable) { emptyList() }
        avgZone = b.getBoolean("avg_zone", false)
        avgRemainM = if (avgZone) b.getInt("avg_remaining_m", 0) else 0
        at = System.currentTimeMillis()
        state = "Đã liên kết"
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
            val s = IWazeModData.Stub.asInterface(b)
            try {
                if (s.apiVersion < 1) { state = "Waze Mod quá cũ (cần V14+)"; appCtx?.let { stop(it) }; return }
                svc = s
                s.snapshot?.let { take(it) }
                s.registerListener(listener)
                noAccess = false
                state = "Đã liên kết"
            } catch (e: SecurityException) {
                noAccess = true; state = "Chưa cấp quyền cho NaviMusic trong Waze Mod"; appCtx?.let { stop(it) }
            } catch (e: RemoteException) {
                state = "Mất kết nối Waze Mod"; appCtx?.let { stop(it) }
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) { svc = null; state = "Mất kết nối Waze Mod" }
        override fun onBindingDied(name: ComponentName?) { appCtx?.let { stop(it) }; state = "Mất kết nối Waze Mod" }
    }

    /** Gọi mỗi giây từ BridgeService: tự nối lại khi Waze Mod mở lại (thử lại mỗi 15 s). */
    fun tick(ctx: Context, want: Boolean) {
        if (!want) { if (bound) stop(ctx); state = "Đang tắt"; return }
        if (bound || noAccess) return
        val now = System.currentTimeMillis()
        if (now - lastTry < 15000) return
        lastTry = now
        val h = hosts(ctx).firstOrNull()
        if (h == null) { state = "Không thấy Waze Mod (cần V14+ và đang chạy)"; return }
        appCtx = ctx.applicationContext
        bound = try {
            ctx.applicationContext.bindService(Intent(ACT_BIND).setPackage(h), conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        } catch (e: SecurityException) { noAccess = true; state = "Chưa cấp quyền cho NaviMusic trong Waze Mod"; false }
        catch (_: Throwable) { false }
        if (!bound && !noAccess) state = "Không nối được Waze Mod"
    }

    fun stop(ctx: Context) {
        val s = svc
        svc = null
        try { s?.unregisterListener(listener) } catch (_: Throwable) {}
        if (bound) { try { ctx.applicationContext.unbindService(conn) } catch (_: Throwable) {} }
        bound = false
        lim = 0; at = 0; nav = false
    }

    /** Lệnh gửi ESP32. Khoảng cách làm tròn 10 m để không gửi liên tục khi chỉ lệch vài mét. */
    fun alertCmd(): String {
        fun r(m: Int) = if (m < 0) -1 else (m + 5) / 10 * 10
        return "WA" + alerts.joinToString(";") { "${it[0]},${r(it[1])},${it[2]}" } + "|" + (if (avgZone) 1 else 0) + "," + r(avgRemainM)
    }

    private fun dist(m: Int): String = when {
        m < 0 -> ""
        m < 1000 -> "${if (m < 100) m else (m + 5) / 10 * 10} m"
        else -> String.format(java.util.Locale.US, "%.1f km", m / 1000.0)
    }

    /** Bảng chỉ đường cho ESP32 khi đang dẫn đường bằng Waze Mod (null nếu không dẫn đường). */
    fun navInfo(en: Boolean): NavInfo? {
        if (!fresh() || !nav) return null
        // Mã mũi tên ESP32: 0 thẳng, 1 trái, 2 phải, 3 quay đầu, 4 vòng xuyến, 5 chếch trái, 6 chếch phải, 7 đến nơi, 9 không rõ
        val code = when (turn) {
            1 -> 0; 2, 6 -> 1; 3, 7 -> 2; 8, 9 -> 3; 10, 11, 12, 19, 20 -> 4
            4, 13, 15 -> 5; 5, 14, 16 -> 6; 17 -> 7; else -> 9
        }
        val act = if (en) when (turn) {
            1 -> "Continue straight"; 2 -> "Turn left"; 3 -> "Turn right"; 4 -> "Slight left"; 5 -> "Slight right"
            6 -> "Sharp left"; 7 -> "Sharp right"; 8, 9 -> "Make a U-turn"
            10, 11, 12, 19, 20 -> if (exitNo > 0) "Roundabout, exit $exitNo" else "Enter the roundabout"
            13 -> "Keep left"; 14 -> "Keep right"; 15 -> "Exit left"; 16 -> "Exit right"; 17 -> "Arrive at destination"
            else -> "Continue"
        } else when (turn) {
            1 -> "Đi thẳng"; 2 -> "Rẽ trái"; 3 -> "Rẽ phải"; 4 -> "Chếch trái"; 5 -> "Chếch phải"
            6 -> "Rẽ gắt trái"; 7 -> "Rẽ gắt phải"; 8, 9 -> "Quay đầu"
            10, 11, 12, 19, 20 -> if (exitNo > 0) "Vòng xuyến, lối ra $exitNo" else "Vào vòng xuyến"
            13 -> "Giữ làn trái"; 14 -> "Giữ làn phải"; 15 -> "Ra nhánh trái"; 16 -> "Ra nhánh phải"; 17 -> "Đến nơi"
            else -> "Tiếp tục"
        }
        val text = if (nextStreet.isNotEmpty() && turn != 17) "$act ${if (en) "onto" else "vào"} $nextStreet" else act
        val parts = ArrayList<String>()
        if (eta.isNotEmpty()) parts.add((if (en) "Arrive " else "Đến ") + eta)
        if (remainM >= 0) parts.add(dist(remainM))
        if (etaMin >= 0) parts.add("$etaMin " + (if (en) "min" else "phút"))
        val d = dist(turnM)
        return NavInfo(code, text, if (d.isNotEmpty()) d else act, parts.joinToString(" - "), null)
    }

    /** Sau khi người dùng cấp quyền: cho phép thử lại ngay. */
    fun granted() { noAccess = false; lastTry = 0 }
}
