package com.navimusic.bridge

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.view.KeyEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class BridgeService : Service() {

    companion object {
        @Volatile var status: String = "Chưa chạy"
            set(v) { if (field != v) { field = v; AppLog.add("KẾT NỐI", v) } }
        @Volatile var isRunning: Boolean = false
        @Volatile var connected: Boolean = false      // đã nối ESP32 (cho widget)
        @Volatile var rot: Int = 0                // hướng màn hình ESP32: 0..3 (x90°)
        @Volatile var view: String = "-"          // màn hình ESP32 đang hiện: MAP / MUSIC / MAPSD
        @Volatile var aodOn: Boolean = false      // ESP32 đang ở màn hình chờ AOD (cho widget)
        @Volatile var aodFrames: Int = 0          // số khung hình AOD ESP32 đang giữ
        @Volatile var espPopup: Boolean = true    // ESP32 đang bật popup thông báo
        @Volatile var batPct: Int = -1            // % pin ESP32 (-1 = chưa biết / chưa thấy pin)
        @Volatile var batMv: Int = 0              // điện áp pin (mV)
        @Volatile var batValid: Boolean = false
        @Volatile var batCharging: Boolean = false   // ESP32 đang cắm USB-C khi có pin
        @Volatile var batSrc: Int = 0             // nguồn: 0 chỉ pin · 1 chỉ USB-C · 2 USB-C + pin đang sạc · 3 USB-C + pin đầy
        @Volatile var usbHost: Boolean = false    // USB-C nối máy tính
        @Volatile var espSleep: Boolean = false   // ESP32 đang ngủ nhẹ (tắt màn)

        /** Widget/app: cho ESP32 ngủ (tắt màn) rồi mới ngắt kết nối, để màn không sáng mãi khi không dùng. */
        fun sleepThenStop(ctx: android.content.Context) {
            if (isRunning && connected) {
                Prefs.putInt(ctx, "sleep_req", 1)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    ctx.stopService(android.content.Intent(ctx, BridgeService::class.java))
                    QuickWidget.updateAll(ctx)
                }, 2500)
            } else {
                ctx.stopService(android.content.Intent(ctx, BridgeService::class.java))
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ QuickWidget.updateAll(ctx) }, 700)
            }
        }
        @Volatile var batDiv: Int = 1870          // hệ số chia áp x1000 (ESP32 báo)
        @Volatile var batPinMv: Int = 0           // mV đo ở chân ADC (để hiệu chuẩn)
        @Volatile var batAt: Long = 0L            // lần cuối nhận tin BAT
        @Volatile var batEst: String = ""         // ước lượng mức tiêu thụ / thời gian còn lại
        @Volatile var wazeLim: Int = -1           // ESP32 báo: -1 Waze chưa nối, 0 nối nhưng đường chưa có biển, >0 giới hạn
        @Volatile var wazeAt: Long = 0L
        @Volatile var curLat: Double = Double.NaN
        @Volatile var curLon: Double = Double.NaN
        private fun u(n: String) = UUID.fromString("7a5c000$n-6d1e-4f3a-9b52-0c3d8e1f2a10")
        val SVC: UUID = u("1")
        val HLP_SVC: UUID = UUID.fromString("8a7e0001-4d6e-4c48-9a9d-484c504c0001")   // Waze HUD Link (HLP/1)
        val GPS: UUID = u("2")
        val MEDIA: UUID = u("3")
        val CTRL: UUID = u("4")
        val IMG: UUID = u("5")
        val NAV: UUID = u("6")
        val NAVICON: UUID = u("7")
        val COVER: UUID = u("8")
        val CFG: UUID = u("9")
        val AOD: UUID = u("a")
        val NOTIF: UUID = u("b")
        val LYR: UUID = u("c")
        val OTA: UUID = u("d")                        // cập nhật firmware qua BLE
        @Volatile var pcOn: Boolean = false            // laptop (NaviMusic Desktop) đang nối ESP32: nhạc / ảnh bìa / lời / ảnh chờ do laptop gửi
        @Volatile var espFw: String = ""              // phiên bản firmware ESP32 đang chạy (CTRL FWV:)
        @Volatile var espOta: Boolean = false          // ESP32 có kênh cập nhật qua BLE (từ 8.36)
        /** Phiên bản ESP32 để hiện / so bản mới (8.36 im lặng vẫn nhận ra nhờ kênh OTA). */
        val espVer: String get() = Ver.espVersion(espFw, connected, espOta)
        @Volatile var fwOtaState: String = ""         // trạng thái gửi firmware
        @Volatile var fwOtaBusy = false
        @Volatile private var self: BridgeService? = null
        /** Gửi file firmware sang ESP32 (gọi từ màn hình Cập nhật). */
        fun startFwUpdate(f: java.io.File): Boolean { val s = self ?: return false; s.h.post { s.startFwOta(f) }; return true }
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    /** Một ảnh đang gửi, chờ ESP32 xác nhận (ACK). Nếu không có ACK hoặc sai checksum thì gửi lại. */
    private class Pending(val ch: BluetoothGattCharacteristic, val jpeg: ByteArray?, val lat: Double, val lon: Double,
                          val bearing: Int, val zoom: Int, val mpp: Float, val tag: Char, var note: String) {
        var frame = 0
        var sentAt = 0L
        var tries = 0
    }

    private val h = Handler(Looper.getMainLooper())
    private var running = false
    private var scanning = false

    // ---- BLE ----
    private var gatt: BluetoothGatt? = null
    private var gpsCh: BluetoothGattCharacteristic? = null
    private var mediaCh: BluetoothGattCharacteristic? = null
    private var imgCh: BluetoothGattCharacteristic? = null
    private var navCh: BluetoothGattCharacteristic? = null
    private var navIconCh: BluetoothGattCharacteristic? = null
    private var coverCh: BluetoothGattCharacteristic? = null
    private var cfgCh: BluetoothGattCharacteristic? = null
    private var aodCh: BluetoothGattCharacteristic? = null
    private var notifCh: BluetoothGattCharacteristic? = null
    private var lyrCh: BluetoothGattCharacteristic? = null
    private var otaCh: BluetoothGattCharacteristic? = null
    private val otaQ = java.util.ArrayDeque<ByteArray>()          // gói firmware (ưu tiên, các ảnh khác tạm dừng)
    private var otaBin: ByteArray? = null
    private var otaSent = 0
    private var otaAcked = 0
    private var otaAckAt = 0L
    @Volatile private var ready = false
    @Volatile private var mtu = 23
    private var connectedAt = 0L

    // Hàng đợi ghi: mỗi characteristic nhỏ chỉ giữ bản mới nhất (ưu tiên), ảnh gửi từng gói một
    private val lock = Any()
    private val ctrlQ = LinkedHashMap<BluetoothGattCharacteristic, ByteArray>()
    private val imgQ = java.util.ArrayDeque<Pair<BluetoothGattCharacteristic, ByteArray>>()
    private val cfgQueue = java.util.ArrayDeque<String>()
    private val notifQ = java.util.ArrayDeque<ByteArray>()        // thông báo + icon app sang ESP32 (nhỏ, ưu tiên trên ảnh)
    private val lyrQ = java.util.ArrayDeque<ByteArray>()          // lời bài hát (từng dòng, theo thứ tự)
    private val aodQ = java.util.ArrayDeque<ByteArray>()          // gói AOD (ưu tiên thấp nhất, không đụng hàng đợi ảnh bản đồ)
    private var busy = false
    private var busySince = 0L

    // ---- Trạng thái ESP32 ----
    @Volatile private var espView = "MUSIC"
    @Volatile private var espRot = 0
    private var rotKnown = false
    private val landscape get() = (espRot and 1) == 1
    private var lastCfg = ""
    private var lastNames = ""
    private var lastMusicPoll = 0L
    private var lastRouteFlag = ""
    private var ctrlCh: BluetoothGattCharacteristic? = null
    private var lastNotifyMs = 0L           // lần cuối nhận thông báo từ ESP32 (ESP32 gửi VIEW/ROT mỗi 5 giây)
    private var lastViewMs = 0L
    private var healthRecoveries = 0
    private var descRetries = 0
    private var connectDeadline = 0L

    // ---- Tự nhận điểm đến từ Google Maps ----
    private var navStartAt = 0L
    private var navEndAt = 0L
    private var lastCapId = 0L
    private var autoBusy = false
    private var autoValidated = false
    private var lastAutoCapName = ""
    private val rejectedNames = HashSet<String>()

    // ---- GPS ----
    private lateinit var lm: LocationManager
    private lateinit var audio: AudioManager
    private var loc: Location? = null
    private var lastBearing = 0f
    private var locActive = false

    // ---- Bản đồ ----
    private var haveMap = false
    private var mapLat = 0.0
    private var mapLon = 0.0
    private var mapZoom = -1
    private var mapBearingEff = 0
    private var mapMpp = 1f
    private var mapIsOverview = false
    private var routeVerSent = -1
    private var fetching = false
    private var lastFetchMs = 0L
    private var wantZoom = -1
    private var forceFetch = false
    private var noOverviewUntil = 0L
    private var frameId = 0
    private var pendMap: Pending? = null
    private var pendCover: Pending? = null

    // ---- Đường đi ----
    private var routeCalculating = false
    private var lastRouteCalc = 0L
    private var offCount = 0
    private var recalcCount = 0

    // ---- Dẫn đường (thông báo Google Maps) ----
    private var curNav: NavInfo? = null
    private var googleNav: NavInfo? = null      // chỉ đường từ thông báo Google Maps (ưu tiên)
    private var lastNavStr = ""
    private var lastIconHash = 0
    private var lastNavSentMs = 0L

    // ---- Nhạc / ảnh bìa ----
    private var lastMedia = ""
    private var controller: MediaController? = null
    private var msm: MediaSessionManager? = null
    private var sessListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var coverKey = ""
    private var coverSentKey = ""
    private var coverFetching = false
    private var coverTries = 0
    private var lastCoverTry = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        self = this
        if (running) return START_STICKY
        running = true
        isRunning = true

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("navi", "NaviMusic", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "navi")
            .setContentTitle("NaviMusic Bridge")
            .setContentText(I18n.tr(this, "Đang gửi bản đồ, dẫn đường & nhạc tới ESP32"))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else startForeground(1, n)
        } catch (e: Exception) {
            status = "Thiếu quyền, hãy cấp quyền ở tab Thiết lập rồi thử lại"
            running = false
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        lm = getSystemService(LocationManager::class.java)
        audio = getSystemService(AudioManager::class.java)
        status = "Đang khởi động…"

        wantZoom = Prefs.int(this, "zoom", -1)
        if (wantZoom !in zoomRange()) wantZoom = defaultZoom()

        RouteManager.load(this)
        Bus.onNav = { info -> h.post { googleNav = info; pickNav() } }
        Bus.onArt = { h.post { if (coverSentKey != coverKey) { lastCoverTry = 0; if (coverTries >= 10) coverTries = 5 } } }
        Bus.onListener = { h.post { setupMedia() } }
        Bus.onNotif = { m -> h.post { sendNotif(m) } }
        Bus.onNotifGone = { id -> h.post { queueNotifText("R|$id") } }
        Bus.onCall = { h.post { sendCall() } }

        applyFlags()
        setupMedia()
        startScan()
        h.post(watchdog)
        h.post(ticker)
        QuickWidget.updateAll(this)
        return START_STICKY
    }

    override fun onDestroy() {
        self = null
        running = false
        isRunning = false
        connected = false
        QuickWidget.updateAll(this)
        Bus.onNav = null
        Bus.onArt = null
        Bus.onListener = null
        Bus.onNotif = null
        Bus.onNotifGone = null
        Bus.onCall = null
        h.removeCallbacksAndMessages(null)
        stopLocation()
        stopScan()
        try { gatt?.disconnect() } catch (_: Exception) {}      // ngắt hẳn để ESP32 không giữ kết nối "ma"
        try { Thread.sleep(250) } catch (_: Exception) {}
        try { gatt?.close() } catch (_: Exception) {}
        gatt = null
        try { controller?.unregisterCallback(mcb) } catch (_: Exception) {}
        try { sessListener?.let { msm?.removeOnActiveSessionsChangedListener(it) } } catch (_: Exception) {}
        status = "Đã dừng"
        super.onDestroy()
    }

    // ------------------------- tiện ích -------------------------
    private fun provider() = Prefs.str(this, "provider", "mapbox")
    private fun zoomRange(): IntRange = if (provider() == "google") 12..19 else 11..18
    private fun defaultZoom() = if (provider() == "google") 16 else 15
    private fun mapEnabled() = Prefs.bool(this, "mapenabled", true)

    private fun angDiff(a: Float, b: Float): Float {
        var d = abs(a - b) % 360f
        if (d > 180f) d = 360f - d
        return d
    }

    private fun monthKey() = "cnt_" + SimpleDateFormat("yyyyMM", Locale.US).format(Date())
    private fun monthCount() = Prefs.int(this, monthKey(), 0)

    private fun ascii(s: String?, max: Int, dash: Boolean): String {
        if (s.isNullOrBlank()) return if (dash) "-" else ""
        val n = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd').replace('Đ', 'D')
        val o = n.filter { it.code in 32..126 && it != '|' }.trim().take(max)
        return if (o.isEmpty() && dash) "-" else o
    }

    // ------------------------- GPS -------------------------
    private var lastGpsFixMs = 0L          // lần cuối nhận fix từ chip GPS thật
    private var lastLocMs = 0L             // lần cuối nhận vị trí từ bất kỳ nguồn nào
    private var locSource = "-"
    private var gpsSent = 0
    private var testUntil = 0L
    private var regProviders = ""

    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val now = System.currentTimeMillis()
            val isGps = l.provider == LocationManager.GPS_PROVIDER
            // Ưu tiên GPS thật; chỉ dùng mạng/passive khi GPS im >15 s (trong nhà, mới mở máy…)
            if (!isGps && now - lastGpsFixMs < 15000) return
            if (isGps) lastGpsFixMs = now
            lastLocMs = now
            locSource = (l.provider ?: "?") + (if (l.hasAccuracy()) " ±${l.accuracy.toInt()}m" else "")
            loc = l
            curLat = l.latitude
            curLon = l.longitude
            // Chỉ nhận hướng khi đang chạy thật và GPS đủ chính xác (tránh bản đồ tự quay khi đứng yên / trong nhà)
            if (l.hasBearing() && l.speed > 2.2f && (!l.hasAccuracy() || l.accuracy < 30f)) lastBearing = l.bearing
        }
        @Deprecated("old API") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) { h.post { if (running && mapEnabled()) { stopLocation(); startLocation() } } }
        override fun onProviderDisabled(p: String) {}
    }

    /** Đăng ký TẤT CẢ nguồn vị trí (GPS, mạng, passive). Chỉ có GPS_PROVIDER thì trong nhà / quyền "vị trí gần đúng" sẽ không bao giờ có tọa độ. */
    private fun startLocation() {
        val got = StringBuilder()
        var secErr = false
        for ((prov, minMs) in listOf(LocationManager.GPS_PROVIDER to 1000L, LocationManager.NETWORK_PROVIDER to 3000L, LocationManager.PASSIVE_PROVIDER to 1000L)) {
            try {
                if (!lm.allProviders.contains(prov)) continue
                if (prov != LocationManager.PASSIVE_PROVIDER && !lm.isProviderEnabled(prov)) continue
                lm.requestLocationUpdates(prov, minMs, 0f, locListener, Looper.getMainLooper())
                got.append(prov).append(' ')
                if (loc == null) {
                    try { lm.getLastKnownLocation(prov)?.let { locListener.onLocationChanged(it) } } catch (_: SecurityException) {}
                }
            } catch (e: SecurityException) { secErr = true } catch (_: Exception) {}
        }
        regProviders = got.toString().trim()
        locActive = regProviders.isNotEmpty()
        if (!locActive) {
            Bus.gpsStatus = if (secErr) "Thiếu quyền vị trí – cấp quyền \"Vị trí chính xác\" cho app"
                            else "Vị trí điện thoại đang TẮT – hãy bật GPS (Vị trí) trong Cài đặt"
        }
    }

    private fun stopLocation() {
        try { lm.removeUpdates(locListener) } catch (_: Exception) {}
        locActive = false
    }

    /** Bật/tắt GPS theo cài đặt "Dùng bản đồ": tắt bản đồ thì không bật GPS để tiết kiệm pin. */
    private fun applyFlags() {
        val on = mapEnabled()
        if (on && !locActive) startLocation()
        if (!on && locActive) { stopLocation(); loc = null }
    }

    /** Yêu cầu từ tab Chính: 1 = khởi động lại GPS, 2 = gửi tọa độ thử sang ESP32 trong 60 giây. */
    private fun handleGpsReq() {
        val rq = Prefs.int(this, "gps_req", 0)
        if (rq == 0) return
        Prefs.putInt(this, "gps_req", 0)
        when (rq) {
            1 -> {
                stopLocation(); loc = null; lastGpsFixMs = 0; lastLocMs = 0
                startLocation()
                val ch = cfgCh
                if (ready && ch != null) { cfgQueue.add("M1"); cfgQueue.add("P") }
                Bus.gpsStatus = "Đã khởi động lại GPS (" + (if (regProviders.isEmpty()) "chưa có nguồn nào" else regProviders) + ")"
            }
            2 -> { testUntil = System.currentTimeMillis() + 60000; Bus.gpsStatus = "Đang gửi tọa độ THỬ (Hà Nội) 60 giây – icon GPS trên ESP32 phải xanh" }
        }
    }

    private fun updateGpsStatus() {
        if (!mapEnabled()) { Bus.gpsStatus = "Bản đồ đang tắt → không dùng GPS"; return }
        if (System.currentTimeMillis() < testUntil) return
        if (!locActive) return                                   // startLocation đã ghi lý do
        val l = loc
        val age = if (lastLocMs == 0L) -1 else (System.currentTimeMillis() - lastLocMs) / 1000
        Bus.gpsStatus = when {
            l == null -> "Đang chờ vị trí… (nguồn: $regProviders). Ra chỗ thoáng hoặc bấm \"Sửa GPS\". Chưa có tọa độ nên chưa gửi gì cho ESP32."
            !ready -> "Có vị trí ($locSource) nhưng chưa kết nối ESP32 nên chưa gửi"
            age > 20 -> "Vị trí cũ ${age}s ($locSource) – GPS mất tín hiệu, đang gửi lại tọa độ cuối"
            else -> "OK • $locSource • đã gửi $gpsSent lần"
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                applyFlags()
                sendCfg()
                checkRoute()
                handleGpsReq()
                handleMusicReq()
                sendGps()
                updateGpsStatus()
                maybeFetchMap()
                maybeSendCover()
                checkPending()
                checkAod()
                checkNotifReq()
                checkNotifSync()
                checkLink()
                handleResetReq()
                autoDestination()
                pickNav()
                WazeAuto.tick(this@BridgeService, googleNav != null)
                updTick()
                val cn = curNav
                if (cn != null && ready && System.currentTimeMillis() - lastNavSentMs > 60000) {
                    lastNavStr = ""; onNav(cn)          // gửi lại định kỳ để ESP32 không ẩn banner
                }
            } catch (t: Throwable) {
                Bus.mapStatus = "Lỗi nội bộ: " + (t.message ?: t.javaClass.simpleName)
            }
            h.postDelayed(this, 1000)
        }
    }

    private fun sendGps() {
        if (!mapEnabled()) return
        val ch = gpsCh ?: return
        if (!ready) return
        val testing = System.currentTimeMillis() < testUntil
        val s = if (testing) "21.028500,105.854200,0.0,0"
        else {
            val l = loc ?: return
            String.format(Locale.US, "%.6f,%.6f,%.1f,%.0f", l.latitude, l.longitude, l.speed * 3.6f, lastBearing)
        }
        gpsSent++
        enqueueCtrl(ch, s.toByteArray())
    }

    /** Gửi cấu hình sang ESP32, mỗi lần tối đa 1 tin (M0/M1, D0/D1, R0..R3, P). */
    private fun sendCfg() {
        val ch = cfgCh ?: return
        if (!ready) return
        val m = if (mapEnabled()) "M1" else "M0"
        if (m != lastCfg) { lastCfg = m; cfgQueue.add(m); cfgQueue.add("P") }
        val d = if (RouteManager.hasDest()) "D1" else "D0"
        if (d != lastRouteFlag) { lastRouteFlag = d; cfgQueue.add(d) }
        val nm = "N" + ascii(Prefs.str(this, "uname", ""), 16, false) + "|" + ascii(Prefs.str(this, "f1", "BAN DO"), 10, false).ifEmpty { "BAN DO" } +
            "|" + ascii(Prefs.str(this, "f2", "NHAC"), 10, false).ifEmpty { "NHAC" }
        if (nm != lastNames) { lastNames = nm; cfgQueue.add(nm) }
        if (Prefs.int(this, "intro_req", 0) == 1) { Prefs.putInt(this, "intro_req", 0); cfgQueue.add("I") }
        val rq = Prefs.int(this, "rot_req", -1)
        if (rq in 0..3) { Prefs.putInt(this, "rot_req", -1); cfgQueue.add("R$rq") }
        sendAodCfg()
        sendPopCfg()
        val next = cfgQueue.poll() ?: return
        enqueueCtrl(ch, next.toByteArray())
    }

    // ------------------------- THÔNG BÁO sang ESP32 -------------------------
    private val notifIconSent = HashSet<Int>()

    // ------------------------- CẤU HÌNH POPUP / ĐỘ SÁNG -------------------------
    private val cfgLast = HashMap<String, String>()
    private var popSeen = false                              // đã nhận tin POP đầu tiên sau khi nối

    /** Gửi cấu hình popup / độ sáng / nút nhanh khi đổi. Công tắc popup do ESP32 làm chuẩn (đổi được ngay trên ESP32) nên chỉ gửi sau khi đã nhận POP đầu tiên. */
    private fun sendPopCfg() {
        if (!ready) return
        fun put(k: String, v: String) { if (cfgLast[k] != v) { cfgLast[k] = v; cfgQueue.add(v) } }
        put("LG", "G" + (if (Prefs.str(this, "lang", "vi") == "en") "1" else "0"))   // ngôn ngữ ESP32 theo app
        put("QD", "QD" + Prefs.int(this, "pop_sec", 30))
        put("QB", "QB" + Prefs.int(this, "esp_bright", 100))
        put("QT", "QT" + Prefs.int(this, "tile_mask", 99))
        if (popSeen) put("QP", "QP" + (if (Prefs.bool(this, "pop_on", true)) "1" else "0"))
        val veh = Prefs.int(this, "spd_veh", 0)                           // cảnh báo tốc độ: 0 tắt, 1 xe máy, 2 ô tô
        put("L", "L" + when (veh) { 1 -> Prefs.int(this, "spd_moto", 60); 2 -> Prefs.int(this, "spd_car", 80); else -> 0 })
        val road = Prefs.bool(this, "spd_road", true)                     // dùng giới hạn theo đường (Waze)
        put("LR", "LR" + (if (road && veh != 0) "1" else "0"))
        put("LM", "LM" + (if (veh == 1) "1" else "0"))                    // xe máy: không vượt mức xe máy bạn chọn
        WazeLink.tick(this, Prefs.bool(this, "waze_link", false))      // Waze Mod liên kết app (AIDL): chỉ đường + giới hạn tốc độ
        put("LW", "LW" + (if (road && WazeLink.fresh()) WazeLink.lim else 0))
        put("LH", "LH" + hudMask())
        sendWazeAlerts()
        put("BE", "BE" + (if (Prefs.bool(this, "bat_on", true)) "1" else "0"))
        put("BC", "BC" + Prefs.int(this, "bat_cells", 1))
        put("BL", "BL" + Prefs.int(this, "bat_empty", 3300))
        put("BH", "BH" + Prefs.int(this, "bat_full", 4150))
        put("ZE", "ZE" + (if (Prefs.bool(this, "sleep_on", true)) "1" else "0"))
        put("ZD", "ZD" + Prefs.int(this, "sleep_disc", 3))
        put("ZI", "ZI" + Prefs.int(this, "sleep_idle", 0))
        when (Prefs.int(this, "sleep_req", 0)) {                 // 1 = ngủ ngay, 2 = đánh thức (gửi trước mọi tin khác)
            1 -> { Prefs.putInt(this, "sleep_req", 0); cfgQueue.addFirst("ZS") }
            2 -> { Prefs.putInt(this, "sleep_req", 0); cfgQueue.addFirst("ZW") }
        }
        val k = Prefs.int(this, "bat_cal_req", 0)
        if (k > 0) { Prefs.putInt(this, "bat_cal_req", 0); cfgQueue.add("BK$k") }
    }

    private val batHist = ArrayList<Pair<Long, Int>>()       // (thời điểm, %) để ước lượng mức tiêu thụ

    /** BAT:<%>:<mV>:<hợp lệ>:<hệ số x1000>:<mV chân ADC>:<đang sạc> */
    private fun batState(c: String) {
        val p = c.split(":")
        if (p.size < 4) return
        val pct = p[1].toIntOrNull() ?: -1
        val valid = p[3] == "1" && pct >= 0
        batPct = pct; batMv = p[2].toIntOrNull() ?: 0; batValid = valid
        batDiv = p.getOrNull(4)?.toIntOrNull() ?: batDiv
        batPinMv = p.getOrNull(5)?.toIntOrNull() ?: 0
        batCharging = valid && p.getOrNull(6) == "1"
        batSrc = p.getOrNull(7)?.toIntOrNull() ?: (if (batCharging) 2 else if (valid) 0 else 1)
        usbHost = p.getOrNull(8) == "1"
        batAt = System.currentTimeMillis()
        chargeAlerts()
        if (!valid || batCharging) { batHist.clear(); batEst = ""; return }
        val now = batAt
        if (batHist.isNotEmpty() && pct > batHist.last().second + 4) batHist.clear()          // vừa sạc → đo lại
        if (batHist.isEmpty() || pct != batHist.last().second) batHist.add(now to pct)
        if (batHist.size > 40) batHist.removeAt(0)
        val f = batHist.first(); val l = batHist.last()
        val hrs = (l.first - f.first) / 3600000.0
        val drop = f.second - l.second
        batEst = if (hrs >= 0.08 && drop >= 2) {
            val rate = drop / hrs                                      // %/giờ
            val ma = (rate / 100.0 * Prefs.int(this, "bat_cap", 1000)).roundToInt()
            val m = (pct / rate * 60).roundToInt()
            "Tiêu thụ ≈ $ma mA · còn khoảng " + (if (m >= 60) "${m / 60} giờ ${m % 60} phút" else "$m phút")
        } else "Đang đo mức tiêu thụ… (cần vài phút khi pin đang giảm)"
    }

    /**
     * Báo sạc: board tự ngắt sạc khi đầy (chip sạc), app chỉ BÁO. Mỗi lần cắm sạc báo tối đa 1 lần cho mỗi loại:
     *  - đạt mức chọn (80% / 90%) khi đang sạc: nên rút sớm để pin bền
     *  - đầy (ESP32 báo nguồn 3 = USB-C + pin đầy)
     * Cờ "đã báo" lưu trong Prefs, chỉ xóa khi ESP32 chạy lại BẰNG PIN (đã rút sạc).
     */
    private fun chargeAlerts() {
        if (batSrc == 0) {
            if (Prefs.bool(this, "chg_full_sent", false) || Prefs.bool(this, "chg_lv_sent", false)) {
                Prefs.putBool(this, "chg_full_sent", false); Prefs.putBool(this, "chg_lv_sent", false)
            }
            return
        }
        if (!batValid || (batSrc != 2 && batSrc != 3)) return
        I18n.init(this)
        val en = I18n.en
        if (batSrc == 3 && !Prefs.bool(this, "chg_full_sent", false)) {
            Prefs.putBool(this, "chg_full_sent", true); Prefs.putBool(this, "chg_lv_sent", true)
            if (Prefs.bool(this, "chg_full", true))
                chargeNotify(if (en) "ESP32 battery fully charged" else "Pin ESP32 đã sạc đầy",
                    if (en) "Charging has stopped. You can unplug the USB-C cable." else "Đã tự ngắt sạc. Có thể rút cáp USB-C.")
            return
        }
        val lv = Prefs.int(this, "chg_level", 0)
        if (lv > 0 && batSrc == 2 && batPct >= lv && !Prefs.bool(this, "chg_lv_sent", false)) {
            Prefs.putBool(this, "chg_lv_sent", true)
            chargeNotify(if (en) "ESP32 battery at $lv%" else "Pin ESP32 đã đạt $lv%",
                if (en) "Unplugging around this level helps the battery last longer." else "Rút sạc ở mức này giúp pin bền hơn.")
        }
    }

    /** Thông báo Android (kênh "Pin ESP32") + popup trên màn ESP32 (qua đường thông báo sẵn có, chữ không dấu). */
    /**
     * Google Maps đang dẫn đường, có điểm đến, nhưng Waze Mod chưa dẫn đường (Waze không dẫn đường thì bị Android dừng khi chạy nền):
     * hiện thông báo, chạm 1 lần => Waze dẫn đường kèm tới CÙNG điểm đến (chạy nền ổn định) => có biển tốc độ của đường đang đi.
     */
    private var wazeAskKey = ""
    private fun wazeCompanion() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val want = googleNav != null && Prefs.bool(this, "waze_link", false) && Prefs.bool(this, "waze_follow", true) &&
            RouteManager.hasDest() && !(WazeLink.fresh() && WazeLink.nav)
        val key = if (want) String.format(Locale.US, "%.4f,%.4f", RouteManager.destLat, RouteManager.destLon) else ""
        if (key == wazeAskKey) return
        wazeAskKey = key
        if (!want) { try { nm.cancel(2002) } catch (_: Throwable) {}; return }
        try {
            val en = Prefs.str(this, "lang", "vi") == "en"
            nm.createNotificationChannel(NotificationChannel("waze", "Waze Mod", NotificationManager.IMPORTANCE_HIGH))
            val u = android.net.Uri.parse("https://waze.com/ul?ll=$key&navigate=yes")
            val pk = WazeLink.hosts(this).firstOrNull()
            val wi = Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (pk != null) setPackage(pk) }
            val pi = android.app.PendingIntent.getActivity(this, 21, wi,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            val title = if (en) "Tap: run Waze along for speed limits" else "Chạm: chạy Waze kèm để có biển tốc độ"
            val text = if (en) "Waze navigates to the same destination in the background (mute Waze). Then switch back to Google Maps."
                       else "Waze dẫn đường cùng điểm đến, chạy nền (nên tắt tiếng Waze). Xong quay lại Google Maps."
            nm.notify(2002, Notification.Builder(this, "waze")
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_map)
                .setContentIntent(pi).setAutoCancel(true)
                .build())
        } catch (t: Throwable) { AppLog.add("Waze", "Không đăng được thông báo: ${t.message}") }
    }

    private fun chargeNotify(title: String, text: String) {
        AppLog.add("Pin", "$title. $text")
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("battery", I18n.tr(this, "Pin ESP32"), NotificationManager.IMPORTANCE_DEFAULT))
            val pi = android.app.PendingIntent.getActivity(this, 20,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                android.app.PendingIntent.FLAG_IMMUTABLE)
            nm.notify(2001, Notification.Builder(this, "battery")
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi).setAutoCancel(true)
                .build())
        } catch (t: Throwable) { AppLog.add("Pin", "Không đăng được thông báo: ${t.message}") }
        queueNotifText("A|65001|0|NaviMusic|${ascii(title, 60, false)}|${ascii(text, 120, false)}")
    }

    /** POP:<popup 0|1> */
    private fun popState(c: String) {
        val po = c.substringAfter(":").trim() == "1"
        if (!popSeen || po != espPopup) { Prefs.putBool(this, "pop_on", po); cfgLast["QP"] = "QP" + (if (po) 1 else 0) }
        popSeen = true; espPopup = po
    }
    private var notifMsgId = 0
    private val notifLast = HashMap<Int, String>()

    private fun sendNotif(m: NotifForward.Msg) {
        if (!ready || notifCh == null) return
        val body = "${m.title}|${m.text}"
        if (notifLast[m.id] == body) return                       // thông báo cập nhật y hệt: bỏ qua
        notifLast[m.id] = body
        if (notifLast.size > 64) notifLast.clear()
        if (m.key !in notifIconSent) NotifForward.iconByKey(m.key)?.let { queueNotifIcon(m.key, it) }
        queueNotifText("A|${m.id}|${m.key}|${m.app}|${m.title}|${m.text}")
    }

    // ---- Đồng bộ danh sách thông báo với điện thoại + cuộc gọi đến ----
    private var notifSyncAt = 0L
    private var notifResend = false

    /** Mỗi 15 giây (và ngay sau khi nối): gửi danh sách id còn trên điện thoại => ESP32 bỏ thông báo đã mất. */
    private fun checkNotifSync() {
        if (!ready || notifCh == null) return
        val now = System.currentTimeMillis()
        if (now - notifSyncAt < 15000) return
        notifSyncAt = now
        val nl = NotifListener.inst ?: return
        if (notifResend) {                                         // vừa nối lại: gửi lại thông báo còn trên điện thoại
            notifResend = false
            if (NotifForward.enabled(this)) nl.activeMsgs().takeLast(8).forEach { sendNotif(it) }
            sendCall()
        }
        val ids = if (NotifForward.enabled(this)) nl.forwardedIds().distinct().take(40) else emptyList()
        queueNotifText("S|" + ids.joinToString(","))
    }

    private fun sendCall() {
        if (!ready || notifCh == null) return
        val r = if (Prefs.bool(this, "call_on", true)) Calls.ringing else null
        if (r != null) { AppLog.add("CUỘC GỌI", "Đổ chuông: ${r.name} (${r.app})"); queueNotifText("K|${r.app}|${r.name}") }
        else queueNotifText("KX")
    }

    private fun queueNotifText(s: String) {
        if (!ready || notifCh == null) return
        val b = s.toByteArray(Charsets.US_ASCII)
        val chunk = (mtu - 3 - 4).coerceIn(10, 200)
        val parts = (b.size + chunk - 1) / chunk
        if (parts > 15) return
        notifMsgId = (notifMsgId + 1) and 0xFF
        val list = ArrayList<ByteArray>()
        for (i in 0 until parts) {
            val n = min(chunk, b.size - i * chunk)
            val pk = ByteArray(4 + n)
            pk[0] = 0x30; pk[1] = notifMsgId.toByte(); pk[2] = i.toByte(); pk[3] = parts.toByte()
            System.arraycopy(b, i * chunk, pk, 4, n)
            list.add(pk)
        }
        synchronized(lock) { notifQ.addAll(list) }
        pump()
    }

    private fun queueNotifIcon(key: Int, data: ByteArray) {
        if (!ready || notifCh == null) return
        notifIconSent.add(key)
        val chunk = (mtu - 3 - 5).coerceIn(10, 230)
        val list = ArrayList<ByteArray>()
        var off = 0
        while (off < data.size) {
            val n = min(chunk, data.size - off)
            val pk = ByteArray(5 + n)
            pk[0] = 0x32; pk[1] = (key and 0xFF).toByte(); pk[2] = ((key shr 8) and 0xFF).toByte()
            pk[3] = (off and 0xFF).toByte(); pk[4] = ((off shr 8) and 0xFF).toByte()
            System.arraycopy(data, off, pk, 5, n)
            list.add(pk)
            off += n
        }
        synchronized(lock) { notifQ.addAll(list) }
        pump()
    }

    /** Lệnh từ giao diện: gửi thử 1 thông báo / xóa hết trên ESP32. */
    private fun checkNotifReq() {
        val rq = Prefs.str(this, "notif_req")
        if (rq.isEmpty()) return
        Prefs.putStr(this, "notif_req", "")
        if (!ready || notifCh == null) { Bus.notifStatus = "Chưa nối ESP32 (hoặc firmware cũ chưa có thông báo)"; return }
        when (rq) {
            "clear" -> { queueNotifText("C"); notifLast.clear(); Bus.notifStatus = "Đã xóa danh sách thông báo trên ESP32" }
            "test" -> {
                val k = NotifForward.keyOf(packageName)
                NotifForward.ensureIcon(this, packageName, k)
                notifLast.clear()
                sendNotif(NotifForward.Msg((System.currentTimeMillis() and 0xFFFF).toInt(), k, packageName, "NaviMusic", "Thu thong bao",
                    "Day la thong bao thu. Noi dung dai se tu chay chu ngang tren man hinh ESP32 khi ban vuot xuong tu mep tren."))
                Bus.notifStatus = "Đã gửi thông báo thử – vuốt xuống từ mép trên màn hình ESP32"
            }
        }
    }

    // ------------------------- AOD (màn hình chờ) -------------------------
    private class AodUp(val frames: List<AodStore.FrameData>, val sig: String, val total: Int) {
        var idx = 0
        var tries = 0
        var seq = 0
    }
    @Volatile private var aodUp: AodUp? = null
    @Volatile private var aodSentAt = 0L
    private var aodSentSig = ""
    private var aodBuilding = false
    private var aodSeq = 0
    private var aodHold = 0L
    private val aodLastCfg = HashMap<String, String>()
    private var aodLastTimeSync = 0L

    private var aodAutoTries = 0

    /** Tự sửa lỗi nạp AOD: giải phóng bộ nhớ ESP32 rồi nạp lại ở chế độ nhẹ (tối đa 2 lần). */
    private fun aodAutoFix(why: String) {
        if (aodAutoTries >= 2) {
            Bus.aodStatus = "$why – đã thử tự sửa 2 lần không được. Hãy bớt ảnh/GIF hoặc bấm \"Reset AOD\""
            aodHold = System.currentTimeMillis() + 120000; aodAutoTries = 0
            return
        }
        aodAutoTries++
        Bus.aodStatus = "$why – tự giải phóng bộ nhớ và nạp lại nhẹ (lần $aodAutoTries)…"
        Prefs.putBool(this, "aod_light", true)
        aodFree()
    }

    /** Giải phóng bộ nhớ AOD trên ESP32 (lệnh AX) và nạp lại từ đầu. */
    private fun aodFree() {
        aodUp = null; aodBuilding = false; aodSentSig = ""; Prefs.putStr(this, "aod_sent_sig", "")
        synchronized(lock) { aodQ.clear() }
        cfgQueue.addFirst("AX")
        aodHold = System.currentTimeMillis() + 2500
    }

    private fun aodReset() {
        aodSentSig = ""; aodUp = null; aodBuilding = false; aodLastCfg.clear(); aodLastTimeSync = 0L; aodHold = System.currentTimeMillis() + 4000   // chờ ESP32 báo số khung đang giữ
        synchronized(lock) { aodQ.clear() }
    }

    /** Gửi cài đặt AOD (chỉ khi đổi), giờ điện thoại (mỗi 10 phút) và lệnh bật/tắt AOD từ widget/app. */
    private fun sendAodCfg() {
        if (aodCh == null) return                          // firmware cũ không có AOD
        fun put(k: String, v: String) { if (aodLastCfg[k] != v) { aodLastCfg[k] = v; cfgQueue.add(v) } }
        put("I", "AI" + Prefs.int(this, "aod_idle", 0))
        put("P", "AP" + Prefs.int(this, "aod_music", 120))
        put("S", "AS" + Prefs.int(this, "aod_sw", 30))
        put("R", "AR" + (if (Prefs.bool(this, "aod_rand", true)) 1 else 0))
        put("M", "AM" + Prefs.int(this, "aod_mode", 0))
        val now = System.currentTimeMillis()
        if (now - aodLastTimeSync > 600000) {
            aodLastTimeSync = now
            val tz = java.util.TimeZone.getDefault().getOffset(now) / 60000
            cfgQueue.add("AC" + (now / 1000) + "|" + tz)
        }
        when (Prefs.int(this, "aod_fix", 0)) {
            1 -> { Prefs.putInt(this, "aod_fix", 0); aodAutoTries = 0; aodFree(); Bus.aodStatus = "Đã giải phóng bộ nhớ ESP32, đang nạp lại…" }
            2 -> {   // Reset AOD: xóa ESP32, gửi lại toàn bộ cài đặt + giờ, nạp lại ảnh
                Prefs.putInt(this, "aod_fix", 0); aodAutoTries = 0; aodFree(); aodLastCfg.clear(); aodLastTimeSync = 0L
                Bus.aodStatus = "Đã reset AOD – gửi lại cài đặt và ảnh…"
            }
        }
        val rq = Prefs.int(this, "aod_req", -1)
        if (rq == 0 || rq == 1) { Prefs.putInt(this, "aod_req", -1); cfgQueue.add("A$rq") }
    }

    private fun checkAod() {
        if (aodCh == null || !ready || pcOn) return
        val now = System.currentTimeMillis()
        val up = aodUp
        if (up != null) {                                  // đang gửi: gửi khung tiếp theo / thử lại nếu ESP32 không xác nhận
            if (synchronized(lock) { aodQ.isNotEmpty() }) return
            if (aodSentAt == 0L) { aodTransmit(up); return }
            if (aodPaused()) { aodSentAt = now; return }              // đang tạm ngưng vì người dùng thao tác: không tính là ESP32 im lặng
            if (now - aodSentAt > 9000) {
                if (up.tries < 3) aodTransmit(up)
                else {
                    aodUp = null; aodSentSig = ""
                    aodAutoFix("ESP32 không xác nhận khung hình AOD")
                }
            }
            return
        }
        if (aodBuilding || now < aodHold) return
        val want = AodStore.signature(this)
        val force = Prefs.int(this, "aod_force", 0) == 1
        if (want == aodSentSig && !force) return
        if (espView.startsWith("MAP") && !force) { Bus.aodStatus = "Đang dẫn đường – chờ xong mới nạp ảnh AOD"; return }
        Prefs.putInt(this, "aod_force", 0)
        aodBuilding = true
        Bus.aodStatus = "Đang chuẩn bị ảnh AOD…"
        Thread {
            val b = try { AodStore.build(this, landscape) } catch (t: Throwable) { null }
            h.post {
                aodBuilding = false
                if (b == null) { Bus.aodStatus = "Lỗi dựng ảnh AOD"; aodHold = System.currentTimeMillis() + 60000; return@post }
                if (!ready) return@post
                val note = if (b.skipped > 0) " (bỏ qua ${b.skipped} mục: vượt bộ nhớ ESP32 hoặc ảnh lỗi)" else ""
                val u = AodUp(b.frames, want, b.frames.size)
                synchronized(lock) { aodQ.clear(); aodQ.add(byteArrayOf(0x22)) }      // xóa nội dung cũ trên ESP32
                aodSentAt = 0L
                if (b.frames.isEmpty()) {
                    aodSentSig = want; Prefs.putStr(this, "aod_sent_sig", want); Bus.aodStatus = "Đã xóa ảnh AOD trên ESP32"
                } else {
                    aodUp = u
                    Bus.aodStatus = "Đang gửi AOD 0/${b.frames.size} · ${b.bytes / 1024} KB$note"
                }
                pump()
            }
        }.start()
    }

    private fun aodTransmit(up: AodUp) {
        val f = up.frames[up.idx]
        if (up.tries == 0) { aodSeq = (aodSeq + 1) and 0xFF; up.seq = aodSeq }      // gửi lại giữ NGUYÊN seq: ESP32 nhận ra bản trùng, không lưu 2 lần
        up.tries++
        aodSentAt = System.currentTimeMillis()
        var sum = 0L
        for (b in f.jpeg) sum += (b.toInt() and 0xFF)
        val hdr = ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put(0x20); hdr.put(up.seq.toByte()); hdr.put(f.item.toByte()); hdr.put(f.orient.toByte())
        hdr.putShort(f.delay.coerceIn(60, 60000).toShort())
        hdr.putInt(f.jpeg.size); hdr.putInt(sum.toInt())
        val list = ArrayList<ByteArray>()
        list.add(hdr.array())
        val chunk = (mtu - 3 - 6).coerceIn(14, 238)
        var off = 0
        while (off < f.jpeg.size) {
            val n = min(chunk, f.jpeg.size - off)
            val pk = ByteArray(6 + n)
            pk[0] = 0x21; pk[1] = up.seq.toByte()
            pk[2] = (off and 0xFF).toByte(); pk[3] = ((off shr 8) and 0xFF).toByte()
            pk[4] = ((off shr 16) and 0xFF).toByte(); pk[5] = ((off shr 24) and 0xFF).toByte()
            System.arraycopy(f.jpeg, off, pk, 6, n)
            list.add(pk)
            off += n
        }
        synchronized(lock) { aodQ.addAll(list) }
        pump()
    }

    private fun aodAck(cmd: String) {
        val up = aodUp ?: return
        val p = cmd.split(":")
        if (p.size < 3 || p[1].toIntOrNull() != up.seq) return
        if (p[2] == "1") {
            up.idx++; up.tries = 0; aodSentAt = 0L
            synchronized(lock) { aodQ.clear() }          // bỏ các gói gửi lại thừa của khung này
            if (up.idx >= up.total) {
                aodUp = null; aodSentSig = up.sig; Prefs.putStr(this, "aod_sent_sig", up.sig)
                Bus.aodStatus = "✓ Đã nạp ${up.total} khung hình AOD lên ESP32"
            } else Bus.aodStatus = "Đang gửi AOD ${up.idx}/${up.total}"
        } else if (up.tries < 3) {
            Bus.aodStatus = "Khung AOD lỗi khi truyền, gửi lại…"
            aodTransmit(up)
        } else {
            aodUp = null; aodSentSig = ""
            aodAutoFix("ESP32 từ chối khung AOD (đầy bộ nhớ?)")
        }
    }

    /** AODS:<đang AOD>:<chế độ 0 ảnh/1 đồng hồ>:<số khung ESP32 đang giữ> */
    private fun aodState(cmd: String) {
        val p = cmd.split(":")
        if (p.size < 4) return
        val on = p[1] == "1"
        val m = p[2].toIntOrNull() ?: 0
        val n = p[3].toIntOrNull() ?: 0
        p.getOrNull(5)?.toIntOrNull()?.let { if (it > 0) Prefs.putInt(this, "aod_cap_kb", it) }
        val changed = on != aodOn
        aodOn = on; aodFrames = n
        if (m <= 1 && Prefs.int(this, "aod_mode", 0) != m) { Prefs.putInt(this, "aod_mode", m); aodLastCfg["M"] = "AM$m" }   // đổi chế độ bằng chip trên ESP32
        if (changed) QuickWidget.updateAll(this)
        // Vừa kết nối lại: ESP32 vẫn giữ đúng bộ ảnh đã gửi lần trước (PSRAM chưa mất) => khỏi gửi lại
        if (aodSentSig.isEmpty() && n > 0 && aodUp == null && !aodBuilding && Prefs.str(this, "aod_sent_sig") == AodStore.signature(this)) aodSentSig = Prefs.str(this, "aod_sent_sig")
        // ESP32 mất nội dung (vừa khởi động lại) => nạp lại
        if (n == 0 && aodUp == null && !aodBuilding && aodSentSig.isNotEmpty() && AodStore.signature(this).isNotEmpty()) aodSentSig = ""
    }

    // ------------------------- hàng đợi ghi BLE -------------------------
    /** Người dùng vừa thao tác trên ESP32 (vuốt/chạm): tạm ngưng gửi ảnh AOD để BLE dành cho lệnh, tránh trễ. */
    @Volatile private var gestureAt = 0L
    private fun aodPaused() = System.currentTimeMillis() - gestureAt < 15000

    /** Gửi 1 tin cấu hình NGAY (không chờ nhịp 1 giây), nhưng không đè tin cấu hình khác đang chờ trong hàng. */
    private fun sendCfgNow(s: String) {
        val ch = cfgCh ?: return
        synchronized(lock) { if (ctrlQ.containsKey(ch)) cfgQueue.addFirst(s) else ctrlQ[ch] = s.toByteArray() }
        pump()
    }

    private fun enqueueCtrl(ch: BluetoothGattCharacteristic, data: ByteArray) {
        synchronized(lock) { ctrlQ[ch] = data }
        pump()
    }

    private fun pump() {
        val g = gatt ?: return
        var ch: BluetoothGattCharacteristic? = null
        var data: ByteArray? = null
        synchronized(lock) {
            if (!ready) return
            if (busy && System.currentTimeMillis() - busySince < 1500) return
            if (ctrlQ.isNotEmpty()) {
                val iter = ctrlQ.entries.iterator()
                val e = iter.next()
                ch = e.key; data = e.value
                iter.remove()
            } else if (otaQ.isNotEmpty() && otaCh != null) {
                ch = otaCh; data = otaQ.poll()
            } else if (fwOtaBusy) {
                // đang cập nhật firmware: tạm dừng ảnh / thông báo / lời bài hát
            } else if (notifQ.isNotEmpty() && notifCh != null) {
                ch = notifCh; data = notifQ.poll()
            } else if (lyrQ.isNotEmpty() && lyrCh != null) {
                ch = lyrCh; data = lyrQ.poll()
            } else if (imgQ.isNotEmpty()) {
                val pr = imgQ.poll()
                ch = pr.first; data = pr.second
            } else if (aodQ.isNotEmpty() && aodCh != null && !aodPaused()) {
                ch = aodCh; data = aodQ.poll()
            }
            if (ch == null || data == null) return
            busy = true
            busySince = System.currentTimeMillis()
        }
        val c = ch!!
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        c.value = data!!
        val ok = try { g.writeCharacteristic(c) } catch (_: Exception) { false }
        if (!ok) {
            synchronized(lock) { busy = false; if (c === imgCh || c === coverCh) imgQ.clear(); if (c === aodCh) aodQ.clear() }   // ảnh dở dang: bỏ, ACK timeout sẽ gửi lại
            h.postDelayed({ pump() }, 60)
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            pump()
            lyrTick()
            otaWatch()
            h.postDelayed(this, 200)
        }
    }

    // ------------------------- quét & kết nối -------------------------
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            stopScan()
            status = "Đang kết nối ESP32…"
            connectDeadline = System.currentTimeMillis() + 15000
            gatt = r.device.connectGatt(this@BridgeService, false, gattCb, BluetoothDevice.TRANSPORT_LE)
        }
        override fun onScanFailed(code: Int) {
            scanning = false
            status = "Quét BLE lỗi ($code), thử lại…"
            h.postDelayed({ startScan() }, 3000)
        }
    }

    private fun startScan() {
        if (!running || scanning) return
        val ad = getSystemService(BluetoothManager::class.java)?.adapter
        if (ad == null || !ad.isEnabled) {
            status = "Hãy bật Bluetooth"
            h.postDelayed({ startScan() }, 3000)
            return
        }
        // ESP32 quảng bá UUID NaviMusic ở gói phụ và UUID Waze HUD (HLP) ở gói chính => lọc theo cả hai, ghép nối xong vẫn kiểm tra đúng dịch vụ NaviMusic
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build()
        val filter2 = ScanFilter.Builder().setServiceUuid(ParcelUuid(HLP_SVC)).build()
        val filter3 = ScanFilter.Builder().setDeviceName("NaviMusic").build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            ad.bluetoothLeScanner.startScan(listOf(filter, filter2, filter3), settings, scanCb)
            scanning = true
            status = "Đang tìm ESP32…"
        } catch (e: Exception) {
            status = "Lỗi quét: " + e.message
            h.postDelayed({ startScan() }, 3000)
        }
    }

    private fun stopScan() {
        try {
            getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(scanCb)
        } catch (_: Exception) {}
        scanning = false
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, ns: Int) {
            if (ns == BluetoothProfile.STATE_CONNECTED) {
                connectDeadline = 0L
                g.requestMtu(247)
            } else if (ns == BluetoothProfile.STATE_DISCONNECTED) {
                synchronized(lock) { ready = false; busy = false; ctrlQ.clear(); imgQ.clear(); aodQ.clear(); notifQ.clear(); lyrQ.clear() }
                aodUp = null; aodOn = false
                connected = false; QuickWidget.updateAll(this@BridgeService)
                if (fwOtaBusy) otaStop("Mất kết nối khi đang gửi firmware. ESP32 vẫn chạy bản cũ, thử lại sau.")
                espFw = ""; espOta = false
                pcOn = false
                wazeLim = -1
                try { g.close() } catch (_: Exception) {}
                gatt = null
                haveMap = false
                pendMap = null; pendCover = null
                lastNavStr = ""; lastIconHash = 0
                status = "Mất kết nối, đang tìm lại…"
                h.post { if (running) h.postDelayed({ startScan() }, 1500) }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, m: Int, st: Int) {
            mtu = m
            try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) } catch (_: Exception) {}
            try {   // xin PHY 2M để truyền ảnh nhanh hơn (nếu hai bên hỗ trợ)
                if (Build.VERSION.SDK_INT >= 26) {
                    g.setPreferredPhy(BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_LE_2M_MASK,
                        BluetoothDevice.PHY_OPTION_NO_PREFERRED)
                }
            } catch (_: Exception) {}
            refreshCache(g)                // xóa bộ nhớ đệm dịch vụ GATT (sau khi nạp firmware mới)
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, st: Int) {
            if (st != BluetoothGatt.GATT_SUCCESS) {
                status = "Khám phá dịch vụ lỗi ($st), kết nối lại…"
                forceReconnect()
                return
            }
            val s = g.getService(SVC)
            if (s == null) { status = "Không thấy dịch vụ NaviMusic trên ESP32"; return }
            gpsCh = s.getCharacteristic(GPS)
            mediaCh = s.getCharacteristic(MEDIA)
            imgCh = s.getCharacteristic(IMG)
            navCh = s.getCharacteristic(NAV)
            navIconCh = s.getCharacteristic(NAVICON)
            coverCh = s.getCharacteristic(COVER)
            cfgCh = s.getCharacteristic(CFG)
            aodCh = s.getCharacteristic(AOD)
            notifCh = s.getCharacteristic(NOTIF)
            lyrCh = s.getCharacteristic(LYR)
            otaCh = s.getCharacteristic(OTA)               // null nếu firmware cũ chưa hỗ trợ cập nhật qua BLE
            espOta = otaCh != null
            ctrlCh = s.getCharacteristic(CTRL)
            descRetries = 0
            enableNotify(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, st: Int) {
            if (st != BluetoothGatt.GATT_SUCCESS) {          // bật thông báo thất bại: thử lại, không coi là sẵn sàng
                if (descRetries++ < 4) h.postDelayed({ enableNotify(g) }, 400)
                else { status = "Không bật được thông báo từ ESP32 – kết nối lại…"; forceReconnect() }
                return
            }
            lastNotifyMs = System.currentTimeMillis()
            healthRecoveries = 0
            synchronized(lock) { ready = true; busy = false }
            connected = true; QuickWidget.updateAll(this@BridgeService)
            status = "Đã kết nối ESP32 ✓ (MTU $mtu)" + if (imgCh == null) " – firmware ESP32 cũ, không có kênh ảnh" else ""
            connectedAt = System.currentTimeMillis()
            h.post {
                lastMedia = ""; lastNavStr = ""; lastIconHash = 0; lastCfg = ""; lastRouteFlag = ""; lastNames = ""
                cfgQueue.clear()
                cfgQueue.addFirst("ZW")          // vừa nối (vd bật lại từ widget): luôn đánh thức màn ESP32, kể cả khi liên kết BLE cũ chưa đứt
                cfgQueue.add("FV")               // hỏi phiên bản firmware (đã đăng ký nhận CTRL nên không mất tin FWV)
                lastWa = ""
                aodReset()
                notifIconSent.clear(); synchronized(lock) { notifQ.clear(); lyrQ.clear() }
                lyrSentId = -1
                cfgLast.clear(); popSeen = false; batHist.clear(); batAt = 0L
                notifSyncAt = 0L; notifResend = true; notifLast.clear()
                coverSentKey = ""; coverTries = 0
                rotKnown = false
                haveMap = false; forceFetch = true; lastFetchMs = 0
                pushMedia()
                curNav?.let { onNav(it) }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
            synchronized(lock) { busy = false }
            pump()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val s = String(c.value ?: return)
            h.post { handleCmd(s) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val s = String(value)
            h.post { handleCmd(s) }
        }
    }

    // ------------------------- GỬI ẢNH + XÁC NHẬN (ACK) -------------------------
    /** Đưa ảnh vào hàng đợi gửi. Ảnh bản đồ/ảnh bìa được ghi nhớ để gửi lại nếu ESP32 không xác nhận. */
    private fun transmit(p: Pending) {
        frameId = (frameId + 1) and 0xFF
        p.frame = frameId
        p.sentAt = System.currentTimeMillis()
        p.tries++
        val jpeg = p.jpeg
        val total = jpeg?.size ?: 0
        var sum = 0L
        if (jpeg != null) for (b in jpeg) sum += (b.toInt() and 0xFF)

        val hdr = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put(0x01)
        hdr.put(p.frame.toByte())
        hdr.putInt(total)
        hdr.putInt(sum.toInt())
        hdr.putInt((p.lat * 1e7).toInt())
        hdr.putInt((p.lon * 1e7).toInt())
        hdr.putShort(p.bearing.toShort())
        hdr.put(p.zoom.toByte())
        hdr.putFloat(p.mpp)

        val list = ArrayList<Pair<BluetoothGattCharacteristic, ByteArray>>()
        list.add(p.ch to hdr.array())
        if (jpeg != null) {
            val chunk = (mtu - 3 - 6).coerceIn(14, 238)
            var off = 0
            while (off < jpeg.size) {
                val n = min(chunk, jpeg.size - off)
                val pk = ByteArray(6 + n)
                pk[0] = 0x02
                pk[1] = p.frame.toByte()
                pk[2] = (off and 0xFF).toByte()
                pk[3] = ((off shr 8) and 0xFF).toByte()
                pk[4] = ((off shr 16) and 0xFF).toByte()
                pk[5] = ((off shr 24) and 0xFF).toByte()
                System.arraycopy(jpeg, off, pk, 6, n)
                list.add(p.ch to pk)
                off += n
            }
        }
        synchronized(lock) { imgQ.clear(); imgQ.addAll(list) }
        pump()
    }

    /** jpeg = null => lệnh xóa ảnh trên ESP32 (không cần ACK). */
    private fun sendFrame(ch: BluetoothGattCharacteristic, jpeg: ByteArray?, lat: Double, lon: Double,
                          bearing: Int, zoom: Int, mpp: Float, tag: Char, note: String) {
        val p = Pending(ch, jpeg, lat, lon, bearing, zoom, mpp, tag, note)
        if (jpeg != null) { if (tag == 'M') pendMap = p else pendCover = p }
        transmit(p)
    }

    private fun giveUp(tag: Char) {
        if (tag == 'M') {
            pendMap = null
            forceFetch = true; lastFetchMs = 0
            Bus.mapStatus = "ESP32 không xác nhận ảnh bản đồ sau 3 lần gửi – sẽ tải lại"
        } else {
            pendCover = null
            coverSentKey = ""
            Bus.coverStatus = "ESP32 không xác nhận ảnh bìa sau 3 lần gửi – sẽ thử lại"
        }
    }

    private fun handleAck(cmd: String) {
        val parts = cmd.split(":")
        if (parts.size < 4) return
        val tag = parts[1].firstOrNull() ?: return
        val fid = parts[2].toIntOrNull() ?: return
        val ok = parts[3] == "1"
        val p = (if (tag == 'M') pendMap else pendCover) ?: return
        if (p.frame != fid) return
        val ms = System.currentTimeMillis() - p.sentAt
        if (ok) {
            if (tag == 'M') {
                pendMap = null
                Bus.mapStatus = "✓ ${p.note} · gửi BLE ${ms} ms · tháng này ${monthCount()}/${Prefs.int(this, "limit", 45000)} ảnh"
            } else {
                pendCover = null
                Bus.coverStatus = "✓ ${p.note} · gửi BLE ${ms} ms"
            }
        } else if (p.tries < 3) {
            if (tag == 'M') Bus.mapStatus = "Ảnh bản đồ bị lỗi khi truyền, gửi lại (lần ${p.tries + 1})…"
            else Bus.coverStatus = "Ảnh bìa bị lỗi khi truyền, gửi lại (lần ${p.tries + 1})…"
            transmit(p)
        } else giveUp(tag)
    }

    private fun checkPending() {
        val now = System.currentTimeMillis()
        if (ready && now - lastNotifyMs > 15000) {       // ESP32 im lặng: không có ACK để chờ, đừng chặn tải ảnh mới
            pendMap = null; pendCover = null
            return
        }
        val queueBusy = synchronized(lock) { imgQ.isNotEmpty() }
        if (queueBusy) return                               // đang truyền thì chưa tính là quá hạn
        for (tag in charArrayOf('M', 'C')) {
            val p = (if (tag == 'M') pendMap else pendCover) ?: continue
            if (now - p.sentAt < 12000) continue
            if (p.tries < 3) {
                if (tag == 'M') Bus.mapStatus = "Chưa thấy ESP32 xác nhận ảnh bản đồ, gửi lại (lần ${p.tries + 1})…"
                else Bus.coverStatus = "Chưa thấy ESP32 xác nhận ảnh bìa, gửi lại (lần ${p.tries + 1})…"
                transmit(p)
                return
            } else giveUp(tag)
        }
    }

    // ------------------------- ĐƯỜNG ĐI XANH (tuyến, đi sai đường -> tính lại) -------------------------
    private fun requestRoute(why: String) {
        val l = loc
        if (l == null) { Bus.routeStatus = "Chờ GPS để tính đường…"; return }
        if (routeCalculating) return
        routeCalculating = true
        lastRouteCalc = System.currentTimeMillis()
        Bus.routeStatus = why
        val nvNow = curNav                                       // thông tin Google Maps đang báo → chọn tuyến khớp
        val gR = if (nvNow != null) googleRemainingM(nvNow) else Double.NaN
        val gI = nvNow?.text ?: ""
        val gT = if (nvNow != null) googleTurnM(nvNow) else Double.NaN
        val gC = nvNow?.code ?: 9
        val gV = if (System.currentTimeMillis() - DestCapture.viaAt < 30 * 60000L) DestCapture.via else ""
        val lat = l.latitude
        val lon = l.longitude
        Thread {
            var err: String? = null
            try { err = RouteManager.computeRoute(this, lat, lon, gR, gI, gT, gC, gV) } catch (t: Throwable) { err = t.message ?: t.javaClass.simpleName }
            h.post {
                routeCalculating = false
                if (err == null) {
                    offCount = 0
                    forceFetch = true; lastFetchMs = 0
                    Bus.routeStatus = String.format(Locale.US, "Đến \"%s\": %.1f km · %d phút · %s (cập nhật %s)",
                        RouteManager.destName, RouteManager.distM / 1000.0, (RouteManager.durS / 60).roundToInt(), RouteManager.engine,
                        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()))
                } else {
                    Bus.routeStatus = "Lỗi tính đường: $err"
                }
            }
        }.start()
    }

    private fun checkRoute() {
        val req = Prefs.int(this, "route_req", 0)
        if (req != 0) {
            Prefs.putInt(this, "route_req", 0)
            if (req == 2) {
                RouteManager.clear(this)
                offCount = 0; recalcCount = 0
                forceFetch = true; lastFetchMs = 0
                Bus.routeStatus = "Đã xóa điểm đến"
                return
            }
            if (req == 1) {
                recalcCount = 0
                RouteManager.load(this)
                lastRouteCalc = 0
                requestRoute("Đang tính đường tới \"${RouteManager.destName}\"…")
            }
        }
        if (!RouteManager.hasDest()) return
        val l = loc ?: return
        val now = System.currentTimeMillis()

        // Đường tự nhận từ Google Maps: Google Maps đã dừng dẫn đường => xóa
        if ((RouteManager.destSource == "auto" || RouteManager.destSource == "waze") && curNav == null && navEndAt != 0L && navEndAt > RouteManager.destSetAt && now - navEndAt > 20000) {
            val w = RouteManager.destSource == "waze"
            RouteManager.clear(this)
            navEndAt = 0L
            Bus.routeStatus = if (w) "Waze đã dừng dẫn đường – xóa đường xanh" else "Google Maps đã dừng dẫn đường – xóa đường tự nhận"
            forceFetch = true; lastFetchMs = 0
            return
        }

        // Đã đến nơi
        if (Polyline.dist(l.latitude, l.longitude, RouteManager.destLat, RouteManager.destLon) < 40.0) {
            RouteManager.clear(this)
            Bus.routeStatus = "Đã đến nơi 🎉"
            forceFetch = true; lastFetchMs = 0
            return
        }
        if (routeCalculating) return
        if (!RouteManager.hasRoute()) {
            if (now - lastRouteCalc > 10000) requestRoute("Đang tính đường tới \"${RouteManager.destName}\"…")
            return
        }

        // Điểm đến tự nhận: kiểm tra quãng đường còn lại có khớp với Google Maps không (tránh nhận nhầm địa điểm)
        if (RouteManager.destSource == "auto" && !autoValidated) {
            val nv = curNav
            val gR = if (nv != null) googleRemainingM(nv) else Double.NaN
            if (nv != null && !gR.isNaN() && gR > 0) {
                val mine = RouteManager.remaining(l.latitude, l.longitude)
                if (!mine.isNaN() && abs(mine - gR) / gR > 0.35) {
                    rejectedNames.add(lastAutoCapName)
                    Bus.routeStatus = String.format(Locale.US,
                        "Điểm đến tự nhận \"%s\" không khớp Google Maps (đường của tôi còn %.1f km, Google báo %.1f km) – bỏ qua",
                        RouteManager.destName, mine / 1000.0, gR / 1000.0)
                    RouteManager.clear(this)
                    forceFetch = true; lastFetchMs = 0
                    return
                }
            }
            autoValidated = true
        }

        // Bám Google Maps: quãng đường còn lại lệch nhiều so với con số Google báo (Google chọn/đổi tuyến khác)
        // => lấy lại các tuyến Mapbox và chọn tuyến khớp nhất
        val nvS = curNav
        if (nvS != null && now - lastRouteCalc > 30000) {
            val gR2 = googleRemainingM(nvS)
            val mine2 = RouteManager.remaining(l.latitude, l.longitude)
            if (!gR2.isNaN() && gR2 > 0 && !mine2.isNaN() && abs(mine2 - gR2) / gR2 > 0.12 && abs(mine2 - gR2) > 400) {
                requestRoute(String.format(Locale.US, "Đồng bộ tuyến theo Google Maps (đường tôi còn %.1f km, Google %.1f km)…", mine2 / 1000.0, gR2 / 1000.0))
                return
            }
        }

        // Chỗ rẽ kế tiếp của MÌNH không khớp với Google Maps (khác hướng / lệch xa) => chọn lại tuyến
        if (nvS != null && now - lastRouteCalc > 20000 && now - lastTurnSync > 45000) {
            val gT = googleTurnM(nvS)
            val nm = RouteManager.nextManeuver(l.latitude, l.longitude)
            if (!gT.isNaN() && gT < 900 && nvS.code in 1..6 && nm != null) {
                val wrongDir = !RouteManager.sameTurn(nm.second, nvS.code)
                val wrongDist = abs(nm.first - gT) > max(150.0, gT * 0.6)
                if (wrongDir || wrongDist) {
                    lastTurnSync = now
                    requestRoute(String.format(Locale.US, "Chỗ rẽ kế tiếp không khớp Google Maps (tôi: %.0f m, Google: %.0f m) – chọn lại tuyến…", nm.first, gT))
                    return
                }
            }
        }

        // Đi khác đường => tính lại
        val near = Polyline.nearest(RouteManager.points, l.latitude, l.longitude) ?: return
        val speedKmh = l.speed * 3.6f
        val thr = max(40.0, (if (l.hasAccuracy()) l.accuracy.toDouble() else 0.0) * 1.5)
        if (near.dist > thr && speedKmh > 3f) offCount++ else offCount = 0
        if (offCount >= 4 && now - lastRouteCalc > 15000) {
            recalcCount++
            requestRoute("Đi khác đường (cách tuyến ${near.dist.roundToInt()} m) – đang tính lại lần $recalcCount…")
        }
    }

    // ------------------------- BẢN ĐỒ (cách 4) + vẽ đường xanh -------------------------
    private fun mppFor(lat: Double, zoom: Double): Float {
        val m0 = if (provider() == "google") 156543.03392 else 78271.51696
        // ảnh phủ vùng "css px" (160x240 / 240x160) ở độ phân giải gấp đôi => chia 2
        return (m0 * cos(Math.toRadians(lat)) / 2.0.pow(zoom) / 2.0).toFloat()
    }

    private fun maybeFetchMap() {
        if (!ready || imgCh == null || fetching) return
        val now = System.currentTimeMillis()
        if (!rotKnown && now - connectedAt > 6000) rotKnown = true       // ESP32 cũ không báo hướng: coi như 0°
        if (!rotKnown) { Bus.mapStatus = "Chờ ESP32 báo hướng màn hình…"; return }
        if (!mapEnabled()) { Bus.mapStatus = "Đã tắt bản đồ – chỉ dùng nhạc"; return }
        if (!Prefs.bool(this, "sendmap", true)) { Bus.mapStatus = "Đã tắt gửi ảnh bản đồ"; return }
        val ev = effView()
        if (ev == "MUSIC") { Bus.mapStatus = "ESP32 đang ở màn hình nhạc – chưa cần bản đồ"; return }
        if (ev == "MAPSD") { Bus.mapStatus = "ESP32 dùng bản đồ thẻ SD – không cần gửi ảnh"; return }
        val l = loc ?: run { Bus.mapStatus = "Chờ GPS…"; return }
        if (now - lastFetchMs < 3000) return
        synchronized(lock) { if (imgQ.isNotEmpty()) return }          // đang gửi ảnh
        if (pendMap != null) return                                    // đang chờ ESP32 xác nhận ảnh trước

        val cnt = monthCount()
        val limit = Prefs.int(this, "limit", 45000)
        if (cnt >= limit) { Bus.mapStatus = "Đã đạt hạn mức $limit ảnh/tháng – dừng tải"; return }

        val speedKmh = l.speed * 3.6f
        val google = provider() == "google"
        val headingUp = Prefs.bool(this, "headingup", false) && !google
        val hasRoute = RouteManager.hasRoute()
        // Xem trước toàn tuyến khi đã chọn đường mà chưa chạy / chưa dẫn đường
        val overview = hasRoute && curNav == null && speedKmh < 5f && now > noOverviewUntil

        var need = forceFetch || !haveMap || overview != mapIsOverview || RouteManager.version != routeVerSent
        if (!need && !overview) {
            if (wantZoom != mapZoom) need = true
            else {
                val cl = cos(Math.toRadians(mapLat))
                val east = (l.longitude - mapLon) * 111320.0 * cl
                val north = (l.latitude - mapLat) * 111320.0
                val dx = (east / mapMpp).toFloat()
                val dy = (-north / mapMpp).toFloat()
                val b = Math.toRadians(mapBearingEff.toDouble())
                val x = (dx * Math.cos(b) + dy * Math.sin(b)).toFloat()
                val y = (dy * Math.cos(b) - dx * Math.sin(b)).toFloat()
                need = abs(x) > 70f || abs(y) > 70f
            }
            if (!need && headingUp && speedKmh > 10f && angDiff(lastBearing, mapBearingEff.toFloat()) > 30f) need = true
        }
        if (!need) return

        val land = landscape
        val cLat: Double
        val cLon: Double
        val zoom: Double
        val eff: Int
        if (overview) {
            val f = RouteManager.fitView(l.latitude, l.longitude, if (land) 240 else 160, if (land) 160 else 240, google)
            cLat = f.first; cLon = f.second; zoom = f.third
            eff = 0
        } else {
            cLat = l.latitude; cLon = l.longitude; zoom = wantZoom.toDouble()
            eff = when {
                !headingUp -> 0
                speedKmh > 8f -> ((lastBearing / 15f + 0.5f).toInt() * 15) % 360
                else -> mapBearingEff
            }
        }
        val reqBearing = if (Prefs.bool(this, "invert", false)) (360 - eff) % 360 else eff
        val mpp = mppFor(cLat, zoom)
        val ver = RouteManager.version
        val overlay = if (hasRoute) RouteManager.overlay(l.latitude, l.longitude, mpp.toDouble(), overview) else null

        fetching = true
        forceFetch = false
        lastFetchMs = now
        Bus.mapStatus = "Đang tải ảnh bản đồ (${if (land) "ngang" else "dọc"}${if (overview) ", toàn tuyến" else ""}${if (overlay != null) ", có đường xanh" else ""})…"
        Thread {
            var res: MapFetcher.Result? = null
            var err: String? = null
            try { res = MapFetcher.fetch(this, cLat, cLon, zoom, reqBearing, land, overlay) }
            catch (t: Throwable) { err = t.message ?: t.javaClass.simpleName }
            h.post {
                fetching = false
                val r = res
                val jp = r?.jpeg
                if (r == null || jp == null) {
                    Bus.mapStatus = "Lỗi tải ảnh: " + (r?.error ?: err)
                } else {
                    Prefs.putInt(this, monthKey(), monthCount() + 1)
                    mapLat = cLat; mapLon = cLon; mapZoom = wantZoom; mapBearingEff = eff
                    mapMpp = mpp; mapIsOverview = overview; routeVerSent = ver
                    haveMap = true
                    val note = "${jp.size / 1024} KB · tải ${r.downloadMs} ms · z${"%.1f".format(Locale.US, zoom)}" +
                        (if (overview) " · toàn tuyến" else "") + (if (overlay != null) " · có đường" else "")
                    Bus.mapStatus = "Đang gửi $note…"
                    imgCh?.let { sendFrame(it, jp, cLat, cLon, eff, zoom.roundToInt(), mpp, 'M', note) }
                }
            }
        }.start()
    }

    // ------------------------- ẢNH BÌA NHẠC -------------------------
    private fun maybeSendCover() {
        val cc = coverCh ?: return
        if (!ready || pcOn || coverFetching || effView() != "MUSIC" || !rotKnown) return
        val c = controller ?: return
        if (coverKey.isEmpty() || coverSentKey == coverKey || pendCover != null) return
        val now = System.currentTimeMillis()
        if (coverTries >= 10) { if (now - lastCoverTry > 20000) coverTries = 6 else return }   // hết 10 lần: nghỉ 20 s rồi thử tiếp
        if (now - lastCoverTry < 1500) return
        synchronized(lock) { if (imgQ.isNotEmpty()) return }

        coverTries++
        lastCoverTry = now
        coverFetching = true
        val md = c.metadata
        val pkg = c.packageName
        val key = coverKey
        val coverSize = if (landscape) 288 else 320          // màn ngang chỉ còn 292 px chiều cao cho ảnh
        Thread {
            var bmpSrc: Pair<android.graphics.Bitmap?, String> = null to "lỗi"
            var jpeg: ByteArray? = null
            try {
                bmpSrc = CoverArt.load(this, md, pkg)
                jpeg = bmpSrc.first?.let { CoverArt.toJpeg(it, coverSize) }
            } catch (t: Throwable) {
                bmpSrc = null to (t.message ?: "lỗi")
            }
            val src = bmpSrc.second
            val jp = jpeg
            h.post {
                coverFetching = false
                if (key != coverKey) return@post              // bài đã đổi trong lúc tải
                if (jp != null) {
                    coverSentKey = key
                    Bus.coverStatus = "Đang gửi ảnh bìa (${jp.size / 1024} KB) · nguồn: $src…"
                    sendFrame(cc, jp, 0.0, 0.0, 0, 0, 0f, 'C', "ảnh bìa ${jp.size / 1024} KB · nguồn: $src")
                } else {
                    Bus.coverStatus = "Chưa có ảnh bìa (lần thử $coverTries/10): $src"
                }
            }
        }.start()
    }

    // ------------------------- HUD CẢNH BÁO WAZE trên ESP32 -------------------------
    /** Mục hiện trên ESP32: 1 biển giới hạn, 2 camera, 4 CSGT, 8 sự cố, 16 biển báo, 32 vùng cấm vượt. */
    private fun hudMask(): Int {
        var m = 0
        if (Prefs.bool(this, "hud_lim", true)) m = m or 1
        if (Prefs.bool(this, "hud_cam", true)) m = m or 2
        if (Prefs.bool(this, "hud_pol", true)) m = m or 4
        if (Prefs.bool(this, "hud_haz", true)) m = m or 8
        if (Prefs.bool(this, "hud_sign", true)) m = m or 16
        if (Prefs.bool(this, "hud_avg", true)) m = m or 32
        return m
    }

    private var lastWa = ""
    private var lastWaAt = 0L
    /** Cảnh báo Waze Mod (liên kết app) -> ESP32: WA<k,d,v;...>|<vùng cấm vượt>,<mét còn lại>. Tối đa 1 lần/giây, chỉ khi đổi. */
    private fun sendWazeAlerts() {
        if (!ready) return
        val now = System.currentTimeMillis()
        val s = if (Prefs.bool(this, "waze_link", false) && WazeLink.fresh()) WazeLink.alertCmd() else "WA|0,0"
        if (s == lastWa && now - lastWaAt < 4000) return     // gửi lại mỗi 4 s để ESP32 biết dữ liệu vẫn mới
        if (now - lastWaAt < 1000) return
        lastWa = s; lastWaAt = now
        sendCfgNow(s)
    }

    // ------------------------- DẪN ĐƯỜNG (cách 1) -------------------------
    /** Chọn nguồn chỉ đường: Google Maps (thông báo) trước, không có thì Waze Mod (liên kết app). */
    private fun pickNav() {
        wazeCompanion()
        val g = googleNav
        val n = g ?: if (Prefs.bool(this, "waze_link", false)) WazeLink.navInfo(Prefs.str(this, "lang", "vi") == "en") else null
        if (n == null && curNav == null) return
        onNav(n)
    }

    private fun onNav(info: NavInfo?) {
        if (!mapEnabled()) return
        val wasNav = curNav != null
        curNav = info
        val tNow = System.currentTimeMillis()
        if (info != null && !wasNav) { navStartAt = tNow; navEndAt = 0L }
        if (info == null && wasNav) navEndAt = tNow
        if ((info != null) != wasNav) { forceFetch = true; lastFetchMs = 0 }     // vào/ra dẫn đường: đổi giữa toàn tuyến và bám vị trí
        if (!ready) return
        val nc = navCh ?: return
        if (info == null) {
            lastNavStr = ""; lastIconHash = 0
            enqueueCtrl(nc, "END".toByteArray())
            return
        }
        val s = "${info.code}|${ascii(info.text, 90, false)}|${ascii(info.dist, 60, false)}|${ascii(info.extra, 60, false)}"
        if (s != lastNavStr) {
            lastNavStr = s
            lastNavSentMs = System.currentTimeMillis()
            enqueueCtrl(nc, s.toByteArray())
        }
        val ic = info.icon
        val icc = navIconCh
        if (ic != null && icc != null) {
            val hsh = ic.contentHashCode()
            if (hsh != lastIconHash) {
                lastIconHash = hsh
                enqueueCtrl(icc, ic)
            }
        } else if (ic == null && icc != null && lastIconHash != 0) {     // không có ảnh mũi tên (Waze Mod): ESP32 tự vẽ theo mã rẽ
            lastIconHash = 0
            enqueueCtrl(icc, byteArrayOf(0))
        }
    }

    // ------------------------- TỰ NHẬN ĐIỂM ĐẾN TỪ GOOGLE MAPS -------------------------
    private val distRe = Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b", RegexOption.IGNORE_CASE)

    /** Quãng đường còn lại Google Maps báo (m), lấy từ dòng tóm tắt "17 min · 9.7 km · 1:02 PM"; NaN nếu không đọc được. */
    /** Khoảng cách tới chỗ rẽ kế tiếp mà Google Maps đang báo (ví dụ "300 m"); NaN nếu không đọc được. */
    private fun googleTurnM(n: NavInfo): Double {
        val m = distRe.find(n.dist) ?: return Double.NaN
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return Double.NaN
        return if (m.groupValues[2].equals("km", ignoreCase = true)) v * 1000.0 else v
    }

    private var lastTurnSync = 0L

    private fun googleRemainingM(n: NavInfo): Double {
        val m = distRe.find(n.extra) ?: return Double.NaN
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return Double.NaN
        return if (m.groupValues[2].equals("km", ignoreCase = true)) v * 1000.0 else v
    }

    /**
     * Khi Google Maps bắt đầu dẫn đường mà app chưa có điểm đến (hoặc điểm đến mới hơn): lấy tên điểm đến mà Trợ năng
     * đọc được trên màn hình Google Maps, tra tọa độ (chọn kết quả khớp quãng đường Google báo), rồi tính đường xanh.
     */
    private fun autoDestination() {
        if (!mapEnabled() || !Prefs.bool(this, "autodest", true)) return
        if (googleNav == null) return                         // chỉ tự nhận điểm đến khi dẫn đường bằng Google Maps
        val nv = curNav ?: return
        val cap = DestCapture.candidate ?: return
        if (cap.id == lastCapId || autoBusy || routeCalculating) return
        val l = loc ?: return
        val canSwitch = !RouteManager.hasDest() ||
            (cap.at > RouteManager.destSetAt && cap.at >= navStartAt - 600000 && cap.at <= navStartAt + 30000)
        if (!canSwitch) return
        lastCapId = cap.id
        if (rejectedNames.contains(cap.name.lowercase())) return
        autoBusy = true
        lastAutoCapName = cap.name.lowercase()
        val remaining = googleRemainingM(nv)
        val la = l.latitude
        val lo = l.longitude
        Bus.routeStatus = "Tự nhận điểm đến từ Google Maps: \"${cap.name}\"…"
        Thread {
            var picked: Triple<Double, Double, String>? = null
            try { picked = RouteManager.pickDestination(this, cap.name, la, lo, remaining) } catch (_: Throwable) {}
            h.post {
                autoBusy = false
                val p = picked
                if (p == null) {
                    Bus.routeStatus = "Không xác định được \"${cap.name}\" (hoặc không khớp quãng đường Google Maps)"
                } else {
                    RouteManager.setDestination(this, p.first, p.second, cap.name, "auto")
                    autoValidated = false
                    Prefs.putInt(this, "route_req", 1)
                }
            }
        }.start()
    }

    // ------------------------- ĐỘ BỀN KẾT NỐI + RESET -------------------------
    private fun refreshCache(g: BluetoothGatt) {
        try { g.javaClass.getMethod("refresh").invoke(g) } catch (_: Throwable) {}
    }

    private fun enableNotify(g: BluetoothGatt) {
        val c = ctrlCh ?: return
        try {
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD)
            if (d == null) { status = "ESP32 thiếu mô tả thông báo – kết nối lại…"; forceReconnect(); return }
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!g.writeDescriptor(d)) {
                if (descRetries++ < 5) h.postDelayed({ enableNotify(g) }, 400)
                else { status = "Không bật được thông báo từ ESP32 – kết nối lại…"; forceReconnect() }
            }
        } catch (_: Throwable) {
            forceReconnect()
        }
    }

    /** Ngắt GATT hiện tại và quét lại. Nếu hệ thống không gọi lại callback thì tự đóng và quét sau 2 giây. */
    private fun forceReconnect() {
        synchronized(lock) { ready = false; busy = false; ctrlQ.clear(); imgQ.clear(); aodQ.clear(); notifQ.clear(); lyrQ.clear() }
        aodUp = null
        val g = gatt
        try { g?.disconnect() } catch (_: Exception) {}
        h.postDelayed({
            if (!running) return@postDelayed
            if (gatt === g && !ready) {
                try { g?.close() } catch (_: Exception) {}
                gatt = null
                scanning = false
                startScan()
            }
        }, 2000)
    }

    /** ESP32 chưa báo màn hình đang hiện (thông báo chưa tới) thì đoán theo trạng thái để vẫn đẩy đúng ảnh. */
    private fun effView(): String {
        if (System.currentTimeMillis() - lastViewMs < 15000) return espView
        return if (RouteManager.hasDest() || curNav != null) "MAP" else "MUSIC"
    }

    private fun checkLink() {
        val now = System.currentTimeMillis()
        if (!ready && gatt != null && connectDeadline > 0 && now > connectDeadline) {
            connectDeadline = 0
            status = "Kết nối ESP32 quá lâu – thử lại…"
            forceReconnect()
            return
        }
        // ESP32 gửi VIEW/ROT mỗi 5 giây: im lặng > 20 giây nghĩa là kênh thông báo đã hỏng => kết nối lại
        if (ready && now - lastNotifyMs > 20000) {
            if (healthRecoveries < 3) {
                healthRecoveries++
                status = "ESP32 im lặng > 20 giây – kết nối lại (lần $healthRecoveries)…"
                lastNotifyMs = now
                forceReconnect()
            } else if (healthRecoveries == 3) {
                healthRecoveries++
                status = "ESP32 không gửi thông báo (firmware cũ?) – ngừng tự kết nối lại"
            }
        }
    }

    private fun handleResetReq() {
        val rq = Prefs.int(this, "reset_req", 0)
        if (rq == 0) return
        Prefs.putInt(this, "reset_req", 0)
        val ch = cfgCh
        if (rq == 2) {
            if (ready && ch != null) { enqueueCtrl(ch, "X1".toByteArray()); Bus.mapStatus = "Đã gửi lệnh khởi động lại ESP32…" }
            else Bus.mapStatus = "Chưa kết nối ESP32 – không gửi được lệnh khởi động lại"
        } else {
            if (ready && ch != null) enqueueCtrl(ch, "X0".toByteArray())
            softReset()
        }
    }

    private fun softReset() {
        synchronized(lock) { ctrlQ.clear(); imgQ.clear(); busy = false }
        cfgQueue.clear()
        pendMap = null; pendCover = null
        fetching = false; coverFetching = false
        forceFetch = true; lastFetchMs = 0
        coverSentKey = ""; coverTries = 0
        lastCfg = ""; lastRouteFlag = ""; lastMedia = ""; lastNavStr = ""; lastNames = ""
        haveMap = false
        healthRecoveries = 0
        Bus.mapStatus = "Đã reset – đang kết nối lại…"
        Bus.coverStatus = "-"
        h.postDelayed({ forceReconnect() }, 500)        // chờ lệnh X0 tới ESP32 rồi mới ngắt
    }

    // ------------------------- NHẠC -------------------------
    private val mcb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { pushMedia() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { pushMedia() }
        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) { pushMedia() }
        override fun onSessionDestroyed() { h.post { setupMedia() } }
    }

    private fun listenerGranted(): Boolean =
        (android.provider.Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)

    private fun setupMedia() {
        if (!listenerGranted()) {
            Bus.musicStatus = "Chưa cấp quyền \"Đọc thông báo\" → tab Thiết lập (sau khi cài APK mới phải cấp lại)"
        }
        try {
            val m = getSystemService(MediaSessionManager::class.java)
            msm = m
            val cn = ComponentName(this, NotifListener::class.java)
            if (sessListener == null) {
                sessListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> onSessions(list) }
                m.addOnActiveSessionsChangedListener(sessListener!!, cn)
            }
            onSessions(m.getActiveSessions(cn))
        } catch (e: SecurityException) {
            sessListener = null
            Bus.musicStatus = "Chưa cấp quyền \"Đọc thông báo\" → tab Thiết lập (sau khi cài APK mới phải cấp lại)"
        } catch (e: Exception) {
            Bus.musicStatus = "Lỗi đọc nhạc: " + e.message
        }
    }

    /** Chọn phiên nhạc tốt nhất: đang phát > có tên bài > phiên đầu tiên. */
    private fun onSessions(list: List<MediaController>?) {
        val c = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list?.firstOrNull { !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() }
            ?: list?.firstOrNull()
        if (c?.sessionToken != controller?.sessionToken) {
            try { controller?.unregisterCallback(mcb) } catch (_: Exception) {}
            controller = c
            c?.registerCallback(mcb, h)
        }
        pushMedia()
    }

    /** Nút "Sửa nhạc & ảnh bìa" (app) / SYNC (ESP32): nối lại quyền đọc thông báo, nạp lại phiên nhạc, gửi lại nhạc + ảnh bìa. */
    private fun fixMusic() {
        try {
            if (Build.VERSION.SDK_INT >= 24)
                android.service.notification.NotificationListenerService.requestRebind(ComponentName(this, NotifListener::class.java))
        } catch (_: Exception) {}
        try { controller?.unregisterCallback(mcb) } catch (_: Exception) {}
        controller = null
        try { sessListener?.let { msm?.removeOnActiveSessionsChangedListener(it) } } catch (_: Exception) {}
        sessListener = null
        lastMedia = ""; coverKey = ""; coverSentKey = ""; coverTries = 0; pendCover = null
        coverFetching = false; lastCoverTry = 0
        Bus.notifArt.clear()
        setupMedia()
        pushMedia()
        Bus.coverStatus = "Đã nạp lại – đang lấy ảnh bìa…"
        h.postDelayed({ setupMedia() }, 1500)
    }

    private fun handleMusicReq() {
        if (Prefs.int(this, "music_req", 0) == 1) { Prefs.putInt(this, "music_req", 0); fixMusic() }
        val now = System.currentTimeMillis()
        if (controller == null && now - lastMusicPoll > 5000) { lastMusicPoll = now; setupMedia() }   // chưa có phiên nhạc: dò lại mỗi 5 s
    }

    private var diagKey = ""
    private var diagId: String? = null
    /** Dò mã bài: gom mọi chỗ app nhạc có thể để mã (mã bài, link, hàng đợi, thông tin phụ), ghi 1 dòng [DÒ MÃ] mỗi bài.
     *  Trả về mã video YouTube nếu thấy, không thì mã bài gốc. */
    private fun songId(c: MediaController, title: String?): String? {
        val md = c.metadata
        val key = c.packageName + "|" + title
        if (key == diagKey) return diagId
        val cands = ArrayList<String?>()
        val parts = ArrayList<String>()
        fun addC(name: String, v: Any?, cand: Boolean = true) { val s = v?.toString() ?: return; if (s.isBlank()) return; if (cand) cands.add(s); parts.add("$name=" + s.take(80)) }
        val textKey = Regex("TITLE|ARTIST|ALBUM|AUTHOR|WRITER|COMPOSER|GENRE|DISPLAY|DATE|COMPILATION|DESCRIPTION|SUBTITLE")
        addC("mediaId", md?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID))
        addC("mediaUri", md?.getString(MediaMetadata.METADATA_KEY_MEDIA_URI))
        try {
            for (k in md?.keySet().orEmpty()) {
                if (k == MediaMetadata.METADATA_KEY_MEDIA_ID || k == MediaMetadata.METADATA_KEY_MEDIA_URI) continue
                val v = try { md?.getString(k) } catch (_: Throwable) { null } ?: continue
                addC("meta." + k.substringAfterLast('.'), v, !textKey.containsMatchIn(k))   // chữ (tên bài, ca sĩ...) chỉ ghi ra, không dò mã
            }
        } catch (_: Throwable) {}
        try {
            val st = c.playbackState
            val aq = st?.activeQueueItemId ?: -1L
            val qi = c.queue?.firstOrNull { it.queueId == aq }
            addC("queue.mediaId", qi?.description?.mediaId)
            addC("queue.mediaUri", qi?.description?.mediaUri)
            qi?.description?.extras?.let { b -> for (k in b.keySet()) addC("queue.extra.$k", try { b.get(k) } catch (_: Throwable) { null }) }
            st?.extras?.let { b -> for (k in b.keySet()) addC("state.extra.$k", try { b.get(k) } catch (_: Throwable) { null }) }
            c.extras?.let { b -> for (k in b.keySet()) addC("session.extra.$k", try { b.get(k) } catch (_: Throwable) { null }) }
        } catch (_: Throwable) {}
        val yt = PlayWay.findYtId(cands)
        AppLog.add("DÒ MÃ", c.packageName + " [" + (title ?: "-") + "] " + (if (yt != null) "=> MÃ VIDEO: $yt" else "=> không thấy mã video") +
            " | " + (if (parts.isEmpty()) "(không có dữ liệu mã)" else parts.joinToString(" | ")))
        diagKey = key
        diagId = yt ?: md?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        return diagId
    }

    private fun pushMedia() {
        if (!running) return
        val c = controller
        val str = if (c == null) "-|-|-|-|0" else {
            val md = c.metadata
            val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            val st = c.playbackState
            val playing = st?.state == PlaybackState.STATE_PLAYING
            if (playing) Recent.add(this, title, artist, c.packageName, songId(c, title),        // lịch sử "Nghe gần đây" (ưu tiên mã video YouTube)
                md?.getString(MediaMetadata.METADATA_KEY_ALBUM), md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
            var nT: String? = null
            var nA: String? = null
            val q = c.queue
            val activeId = st?.activeQueueItemId ?: MediaSession.QueueItem.UNKNOWN_ID.toLong()
            if (q != null && activeId != MediaSession.QueueItem.UNKNOWN_ID.toLong()) {
                val idx = q.indexOfFirst { it.queueId == activeId }
                if (idx >= 0 && idx + 1 < q.size) {
                    val d = q[idx + 1].description
                    nT = d.title?.toString()
                    nA = d.subtitle?.toString()
                }
            }
            ascii(title, 70, true) + "|" + ascii(artist, 40, true) + "|" + ascii(nT, 45, true) + "|" +
                ascii(nA, 35, true) + "|" + (if (playing) "1" else "0")
        }
        val curTitle = c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val newKey = if (c == null || curTitle.isNullOrBlank()) "" else
            curTitle + "|" + (c.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "")
        if (c != null) {
            val st = c.playbackState?.state
            Bus.musicStatus = if (curTitle.isNullOrBlank()) "Có phiên nhạc (${c.packageName}) nhưng chưa có tên bài – hãy phát 1 bài"
            else (if (st == PlaybackState.STATE_PLAYING) "▶ " else "⏸ ") + curTitle + " · " + (c.packageName.substringAfterLast('.'))
        } else if (listenerGranted()) Bus.musicStatus = "Chưa thấy trình phát nhạc nào đang chạy – hãy phát 1 bài"
        if (newKey != coverKey) {                              // đổi bài (next/prev/tự chuyển)
            coverKey = newKey
            coverSentKey = ""
            coverTries = 0
            pendCover = null                                   // bỏ ảnh bài cũ đang chờ ACK
            coverFetching = false
            lastCoverTry = System.currentTimeMillis() - 700    // chờ ~0,8 s cho ảnh kịp nạp rồi thử
            if (ready) coverCh?.let { if (espView == "MUSIC") sendFrame(it, null, 0.0, 0.0, 0, 0, 0f, 'C', "") }   // xóa ảnh cũ
            Bus.coverStatus = if (newKey.isEmpty()) "Chưa có bài đang phát" else "Bài mới – đang lấy ảnh bìa…"
            lyrNewTrack(c)
        }
        if (str == lastMedia) return
        if (pcOn) return                                   // desktop mode: ESP32 dùng nhạc của laptop
        lastMedia = str
        val ch = mediaCh
        if (ready && ch != null) enqueueCtrl(ch, str.toByteArray())
    }

    // ------------------------- LỜI BÀI HÁT (Lyrics) -------------------------
    private var lyrSeq = 0                          // id bài (1 byte) gửi kèm mọi gói để ESP32 bỏ qua gói của bài cũ
    private var lyrCurId = 0
    @Volatile private var lyrLines: List<LyricsFetcher.Line>? = null
    private var lyrSentId = -1                      // id đã gửi sang ESP32 (-1 = chưa)
    private var lyrState = 2                        // 0 = cần tra, 1 = đang tra, 2 = xong / không tra
    private var lyrFetchAt = 0L
    private var lyrSyncAt = 0L
    private var lyrSyncPos = 0L
    private var lyrSyncPlaying = false
    private var lyrTickMs = 0L

    /** Gọi khi đổi bài: xóa lời cũ trên ESP32 ngay, rồi (sau ~1,2 s cho metadata đủ) mới đi tra lời mới. */
    private fun lyrNewTrack(c: MediaController?) {
        lyrSeq = (lyrSeq + 1) and 0xFF
        lyrCurId = lyrSeq
        lyrLines = null
        lyrSentId = -1
        lyrSyncAt = 0
        synchronized(lock) { lyrQ.clear(); lyrQ.add(byteArrayOf(0x40, lyrCurId.toByte())) }
        pump()
        val ok = c != null && !c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
        val manual = Prefs.int(this, "lyr_mode", 0) == 1
        lyrState = if (ok && !manual) 0 else 2
        lyrFetchAt = System.currentTimeMillis() + 1200
        Bus.lyrCands = null
        if (!ok) Bus.lyrStatus = "Chưa có bài đang phát"
        else if (manual) Bus.lyrStatus = "Chế độ thủ công: bấm \"Chọn lời thủ công\" để tra lời bài này"
    }

    private fun lyrStartFetch(id: Int) {
        val c = controller ?: run { lyrState = 2; return }
        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val mx = Prefs.str(this, "lyr_mx")
        lyrState = 1
        Bus.lyrStatus = "Đang tìm lời: $title…"
        val ctx = applicationContext
        Thread {
            val res = try { LyricsFetcher.fetch(ctx, title, artist, album, dur, mx) { m -> Bus.lyrStatus = m } } catch (e: Throwable) { Bus.lyrStatus = "Lỗi tra lời: " + e.message; null }
            h.post {
                if (lyrCurId != id) return@post
                lyrState = 2
                if (res == null) { Bus.lyrStatus = "Không có lời có thời gian cho bài này (ESP32 sẽ không hiện tab Lyrics)"; return@post }
                lyrLines = res.lines.take(220)
                Bus.lyrStatus = "✓ " + res.source + " · " + lyrLines!!.size + " dòng"
                lyrSend(id)
            }
        }.start()
    }

    /** Gửi toàn bộ lời: [0x41,id,tổng(2),1] rồi từng dòng [0x42,id,idx(2),phần,tổngphần, (phần 0: t_ms(4)) + UTF-8]. */
    private fun lyrSend(id: Int) {
        val lines = lyrLines ?: return
        if (!ready || lyrCh == null || lines.isEmpty()) return
        val chunk = (mtu - 3 - 6).coerceIn(10, 230)
        val list = ArrayList<ByteArray>()
        list.add(byteArrayOf(0x41, id.toByte(), (lines.size and 0xFF).toByte(), ((lines.size shr 8) and 0xFF).toByte(), 1))
        val words = ArrayList<ByteArray>()
        for ((i, l) in lines.withIndex()) {
            // dòng có thời gian từng chữ: chữ của dòng = các chữ ghép lại, để vị trí byte của từng chữ khớp (như app desktop)
            val ends = ArrayList<Int>()
            var tx = if (l.words.isEmpty()) Normalizer.normalize(l.text, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8) else {
                val bo = java.io.ByteArrayOutputStream()
                for (w in l.words) { bo.write(Normalizer.normalize(w.text, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)); ends.add(bo.size()) }
                bo.toByteArray()
            }
            if (tx.size > 150) {                                  // cắt ở ranh giới ký tự UTF-8
                var n = 150
                while (n > 0 && (tx[n].toInt() and 0xC0) == 0x80) n--
                tx = tx.copyOf(n)
            }
            // [0x44,id,idx(2),đầu,số chữ] + mỗi chữ (byte kết thúc, bắt đầu u16 ms tính từ đầu dòng, dài u16 ms)
            val ws = l.words.zip(ends).filter { it.second > 0 && it.second <= tx.size }
            val per = ((mtu - 3 - 6) / 5).coerceIn(2, 40)
            for ((k, ch) in ws.chunked(per).withIndex()) {
                val pk = ByteArray(6 + ch.size * 5)
                pk[0] = 0x44; pk[1] = id.toByte(); pk[2] = (i and 0xFF).toByte(); pk[3] = ((i shr 8) and 0xFF).toByte()
                pk[4] = (k * per).toByte(); pk[5] = ch.size.toByte()
                for ((j, we) in ch.withIndex()) {
                    val st = (we.first.t - l.t).coerceIn(0, 65535).toInt(); val du = we.first.dur.coerceIn(1, 65535).toInt()
                    val o = 6 + j * 5
                    pk[o] = we.second.toByte(); pk[o + 1] = st.toByte(); pk[o + 2] = (st shr 8).toByte(); pk[o + 3] = du.toByte(); pk[o + 4] = (du shr 8).toByte()
                }
                words.add(pk)
            }
            val t = l.t.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            val pl = ByteArray(4 + tx.size)
            pl[0] = t.toByte(); pl[1] = (t shr 8).toByte(); pl[2] = (t shr 16).toByte(); pl[3] = (t shr 24).toByte()
            System.arraycopy(tx, 0, pl, 4, tx.size)
            val parts = (pl.size + chunk - 1) / chunk
            for (p in 0 until parts) {
                val n = min(chunk, pl.size - p * chunk)
                val pk = ByteArray(6 + n)
                pk[0] = 0x42; pk[1] = id.toByte(); pk[2] = (i and 0xFF).toByte(); pk[3] = ((i shr 8) and 0xFF).toByte()
                pk[4] = p.toByte(); pk[5] = parts.toByte()
                System.arraycopy(pl, p * chunk, pk, 6, n)
                list.add(pk)
            }
        }
        list.addAll(words)                                        // thời gian từng chữ sau mọi dòng (ESP32 8.40+, bản cũ bỏ qua)
        synchronized(lock) { lyrQ.clear(); lyrQ.addAll(list) }
        lyrSentId = id
        lyrSyncAt = 0
        pump()
    }

    /** Chạy mỗi 200 ms: tra lời khi cần, gửi lại sau khi nối lại, đồng bộ vị trí phát (mỗi ≤4 s hoặc khi tua / tạm dừng). */
    private fun lyrTick() {
        val now = System.currentTimeMillis()
        if (now - lyrTickMs < 400) return
        lyrTickMs = now
        if (Prefs.int(this, "lyr_clear", 0) == 1) {
            Prefs.putInt(this, "lyr_clear", 0)
            val n = LyricsFetcher.clearCache(this)
            Bus.lyrStatus = "Đã xóa cache lời ($n mục)"
            lyrNewTrack(controller)
            return
        }
        val on = Prefs.bool(this, "lyr_on", true)
        val modeNow = Prefs.int(this, "lyr_mode", 0)
        if (modeNow != lyrModeSeen) { val first = lyrModeSeen < 0; lyrModeSeen = modeNow; if (!first) lyrNewTrack(controller) }        // đổi Tự động <-> Thủ công
        if (Prefs.int(this, "lyr_man_req", 0) == 1) { Prefs.putInt(this, "lyr_man_req", 0); lyrStartManual(lyrCurId) }
        val pick = Prefs.int(this, "lyr_pick", -1)
        if (pick >= 0) { Prefs.putInt(this, "lyr_pick", -1); lyrApplyPick(pick, lyrCurId) }
        if (!on) {
            if (lyrSentId >= 0 || lyrLines != null) {
                lyrLines = null; lyrSentId = -1
                synchronized(lock) { lyrQ.clear(); lyrQ.add(byteArrayOf(0x40, lyrCurId.toByte())) }
                pump()
                Bus.lyrStatus = "Đã tắt tính năng lời bài hát"
            }
            if (lyrState != 2) lyrState = 2
            lyrOffKnown = true
            return
        }
        if (lyrOffKnown) { lyrOffKnown = false; lyrNewTrack(controller) }       // vừa bật lại: tra cho bài đang phát
        if (lyrState == 0 && now >= lyrFetchAt) lyrStartFetch(lyrCurId)
        if (!ready || lyrCh == null || pcOn) return
        if (lyrLines != null && lyrSentId != lyrCurId) lyrSend(lyrCurId)         // sau khi nối lại ESP32
        if (lyrSentId != lyrCurId) return
        val queued = synchronized(lock) { lyrQ.isNotEmpty() }
        if (queued) return                                                      // chờ gửi xong lời rồi mới gửi vị trí
        val c = controller ?: return
        val st = c.playbackState ?: return
        val playing = st.state == PlaybackState.STATE_PLAYING
        val el = android.os.SystemClock.elapsedRealtime()
        var pos = st.position
        if (playing) pos += ((el - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        val p = (pos + Prefs.int(this, "lyr_off", 0)).coerceAtLeast(0)
        val est = lyrSyncPos + (if (lyrSyncPlaying) el - lyrSyncAt else 0L)
        if (lyrSyncAt == 0L || playing != lyrSyncPlaying || abs(est - p) > 350 || el - lyrSyncAt > 4000) {
            lyrSyncAt = el; lyrSyncPos = p; lyrSyncPlaying = playing
            val t = p.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val pk = byteArrayOf(0x43, lyrCurId.toByte(), t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte(), (if (playing) 1 else 0).toByte())
            enqueueCtrl(lyrCh!!, pk)
        }
    }
    private var lyrOffKnown = false
    private var lyrModeSeen = -1
    private var lyrTokBusy = false
    private var lyrTokTry = 0L

    /** Chọn thủ công: tra tất cả nguồn đang bật, đưa danh sách (kèm điểm khớp) cho app hiện hộp chọn. */
    private fun lyrStartManual(id: Int) {
        val c = controller ?: run { Bus.lyrStatus = "Chưa có bài đang phát"; return }
        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (title.isBlank()) { Bus.lyrStatus = "Chưa có tên bài"; return }
        val mx = Prefs.str(this, "lyr_mx"); val ctx = applicationContext
        Bus.lyrStatus = "Đang tra tất cả nguồn cho: $title…"
        Thread {
            val list = try { LyricsFetcher.candidates(ctx, title, artist, album, dur, mx) { m -> Bus.lyrStatus = m } } catch (e: Throwable) { Bus.lyrStatus = "Lỗi: " + e.message; emptyList() }
            h.post {
                if (lyrCurId != id) return@post
                lyrManMeta = arrayOf(title, artist, dur.toString())
                if (list.isEmpty()) Bus.lyrStatus = "Không nguồn nào có lời có thời gian cho bài này"
                else { Bus.lyrStatus = "Có ${list.size} nguồn – chọn 1 nguồn"; Bus.lyrCands = list; Bus.lyrCandsNew = true }
            }
        }.start()
    }
    private var lyrManMeta: Array<String>? = null

    private fun lyrApplyPick(i: Int, id: Int) {
        val o = Bus.lyrCands?.getOrNull(i) ?: return
        if (lyrCurId != id) return
        lyrLines = o.lines.take(220)
        lyrState = 2
        Bus.lyrStatus = "✓ " + o.src + " (chọn tay) · " + lyrLines!!.size + " dòng"
        lyrManMeta?.let { LyricsFetcher.store(applicationContext, it[0], it[1], it[2].toLongOrNull() ?: 0L, o) }
        lyrSend(id)
    }

    private fun key(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    // ------------------------- CẬP NHẬT TỪ XA -------------------------
    private var updBusy = false
    /** Tự kiểm tra bản mới mỗi 6 giờ (nếu bật và có token). */
    private fun updTick() {
        if (updBusy || !Prefs.bool(this, "upd_check", true) || Updater.token(this).isEmpty()) return
        if (System.currentTimeMillis() - Prefs.long(this, "upd_at") < 6 * 3600_000L) return
        updBusy = true
        Thread { try { Updater.check(this, true) } finally { updBusy = false } }.start()
    }

    /** Bắt đầu gửi firmware: gói bắt đầu (kích thước + md5), chờ ESP32 báo OTA:R rồi gửi theo cửa sổ 16 KB. */
    private fun startFwOta(f: java.io.File) {
        if (fwOtaBusy) return
        if (!ready) { fwOtaState = "ESP32 chưa kết nối"; return }
        if (otaCh == null) { fwOtaState = "Firmware trên ESP32 chưa hỗ trợ cập nhật qua Bluetooth: nạp bằng dây 1 lần"; return }
        val bin = try { f.readBytes() } catch (t: Throwable) { fwOtaState = "Không đọc được file: ${t.message}"; return }
        otaBin = bin; otaSent = 0; otaAcked = 0; otaAckAt = System.currentTimeMillis()
        fwOtaBusy = true
        fwOtaState = "Đang chờ ESP32 sẵn sàng…"
        synchronized(lock) { otaQ.clear(); otaQ.add(Ver.otaBegin(bin.size, Updater.md5Hex(bin))) }
        AppLog.add("CẬP NHẬT", "Gửi firmware ${bin.size / 1024} KB sang ESP32")
        pump()
    }

    private fun otaFill() {
        val b = otaBin ?: return
        synchronized(lock) {
            while (otaSent < b.size && otaSent - otaAcked < 16 * 1024) {
                val p = Ver.otaData(b, otaSent, mtu); otaQ.add(p); otaSent += p.size - 5
            }
        }
        pump()
    }

    private fun otaStop(msg: String) {
        fwOtaBusy = false; otaBin = null
        synchronized(lock) { otaQ.clear() }
        fwOtaState = msg
        AppLog.add("CẬP NHẬT", msg)
    }

    private fun otaMsg(m: String) {
        val b = otaBin
        when {
            m == "R" -> { otaAckAt = System.currentTimeMillis(); fwOtaState = "Đang gửi firmware: 0%"; otaFill() }
            m.startsWith("A:") -> {
                otaAcked = m.substring(2).toIntOrNull() ?: otaAcked
                otaAckAt = System.currentTimeMillis()
                if (b != null) fwOtaState = "Đang gửi firmware: ${otaAcked.toLong() * 100 / b.size}%"
                otaFill()
            }
            m == "OK" -> otaStop("Đã cập nhật ESP32, đang khởi động lại…")
            m.startsWith("E:") -> otaStop("ESP32 báo lỗi: ${m.substring(2)}. ESP32 vẫn chạy bản cũ.")
        }
    }

    /** Gọi mỗi 200 ms: không thấy ESP32 xác nhận 3 s => gửi lại từ chỗ đã xác nhận; 40 s im lặng => hủy. */
    private fun otaWatch() {
        if (!fwOtaBusy) return
        val now = System.currentTimeMillis()
        if (now - otaAckAt > 40000) {
            synchronized(lock) { otaQ.clear(); otaQ.add(byteArrayOf(4)) }; pump()
            otaStop("ESP32 không phản hồi, đã hủy cập nhật. ESP32 vẫn chạy bản cũ.")
        } else if (now - otaAckAt > 3000 && otaSent > otaAcked) {
            synchronized(lock) { otaQ.clear() }
            otaSent = otaAcked; otaAckAt = now
            otaFill()
        }
    }

    private fun handleCmd(cmd: String) {
        val c = cmd.trim()
        lastNotifyMs = System.currentTimeMillis()
        healthRecoveries = 0
        if (c.startsWith("ACK:")) { handleAck(c); return }
        if (c.startsWith("AODACK:")) { aodAck(c); return }
        if (c.startsWith("NICON:")) { c.substring(6).toIntOrNull()?.let { k -> NotifForward.iconByKey(k)?.let { queueNotifIcon(k, it) } }; return }
        if (c.startsWith("AODS:")) { aodState(c); return }
        if (c.startsWith("POP:")) { popState(c); return }
        if (c.startsWith("BAT:")) { batState(c); return }
        if (c.startsWith("SLP:")) { espSleep = c.endsWith("1"); return }
        if (c.startsWith("FWV:")) { espFw = c.substring(4).trim(); Thread { Updater.notifyIfNew(this) }.start(); return }
        if (c.startsWith("OTA:")) { otaMsg(c.substring(4)); return }
        if (c.startsWith("PC:")) {                           // ESP32 báo laptop (NaviMusic Desktop) nối / ngắt
            val on = c.endsWith("1")
            if (on == pcOn) return
            pcOn = on
            AppLog.add("ESP32", if (on) "Laptop đã nối: desktop mode (nhạc do laptop gửi)" else "Laptop đã ngắt: gửi lại nhạc, ảnh bìa, lời, ảnh chờ")
            if (on) synchronized(lock) { aodQ.clear(); lyrQ.clear() }
            else { aodReset(); lyrSentId = -1; fixMusic() }
            return
        }
        if (c.startsWith("RECENT:")) {                       // ESP32 mở bảng / vuốt đổi lượt: gửi n bài ngẫu nhiên
            val n = (c.substring(7).toIntOrNull() ?: 4).coerceIn(1, 4)
            val l = Recent.pick(this, n)
            if (l.isEmpty()) sendCfgNow("RR0|0|||")
            l.forEachIndexed { i, e ->
                sendCfgNow("RR$i|${l.size}|" + ascii(e.t, 36, false) + "|" + ascii(e.a, 28, false) + "|" + ascii(Recent.appLabel(this, e.pkg), 12, false))
            }
            return
        }
        if (c.startsWith("RPLAY:")) {
            val i = c.substring(6).toIntOrNull() ?: return
            val ss = { try { msm?.getActiveSessions(ComponentName(this, NotifListener::class.java)) ?: emptyList() } catch (_: Throwable) { emptyList<MediaController>() } }
            AppLog.add("NHẠC", "Nghe gần đây: " + Recent.play(this, i, ss))
            return
        }
        if (c.startsWith("WZ:")) { wazeLim = c.substring(3).toIntOrNull() ?: -1; wazeAt = System.currentTimeMillis(); return }
        if (c == "CALLA" || c == "CALLD") {                        // nút Nghe / Từ chối trên ESP32
            val r = Calls.act(this, c == "CALLA")
            AppLog.add("CUỘC GỌI", r)
            return
        }
        if (c.startsWith("NDEL:") || c == "NCLR") {                // xóa thông báo trên ESP32 => xóa cả trên điện thoại (nếu bật)
            if (c.startsWith("NDEL:")) c.substring(5).split(",").mapNotNull { it.trim().toIntOrNull() }.forEach { notifLast.remove(it) } else notifLast.clear()
            if (Prefs.bool(this, "notif_del_phone", true)) {
                val ids = if (c == "NCLR") null else c.substring(5).split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
                NotifListener.inst?.cancelIds(ids)
            }
            return
        }
        if (c.startsWith("VOLS:")) {                              // vuốt lên/xuống trên ảnh bìa ESP32
            gestureAt = System.currentTimeMillis()
            val n = c.substring(5).trim().toIntOrNull() ?: return
            val dir = if (n > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            repeat(Math.min(5, Math.abs(n))) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) }
            val mx = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            sendCfgNow("V" + (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / mx))
            return
        }
        if (c == "PLAY_PAUSE" || c == "NEXT" || c == "PREV") gestureAt = System.currentTimeMillis()
        val tc = controller?.transportControls
        when (c) {
            "PLAY_PAUSE" -> if (tc != null) {
                if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
            } else key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "NEXT" -> if (tc != null) tc.skipToNext() else key(KeyEvent.KEYCODE_MEDIA_NEXT)
            "PREV" -> if (tc != null) tc.skipToPrevious() else key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "VOL_UP" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "VOL_DOWN" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "ROT0", "ROT1", "ROT2", "ROT3" -> {
                val n = c.removePrefix("ROT").toInt()
                rotKnown = true
                if (n != espRot) {
                    espRot = n
                    // Đổi hướng: ảnh cũ sai kích thước => tải lại bản đồ và gửi lại ảnh bìa theo kích thước mới
                    forceFetch = true; lastFetchMs = 0
                    coverSentKey = ""; coverTries = 0; lastCoverTry = 0; pendCover = null; pendMap = null
                }
                rot = n
            }
            "VIEW_MAP", "VIEW_MUSIC", "VIEW_MAPSD" -> {
                val nv = c.removePrefix("VIEW_")
                lastViewMs = System.currentTimeMillis()
                if (nv != espView) {
                    espView = nv
                    if (nv == "MAP") { forceFetch = true; lastFetchMs = 0 }
                    if (nv == "MUSIC") { coverTries = 0; lastCoverTry = 0 }
                }
                view = nv
            }
            "SYNC" -> { Bus.musicStatus = "ESP32 yêu cầu nạp lại nhạc…"; fixMusic() }
            "ZOOM_IN" -> { wantZoom = (wantZoom + 1).coerceIn(zoomRange().first, zoomRange().last); zoomChanged() }
            "ZOOM_OUT" -> { wantZoom = (wantZoom - 1).coerceIn(zoomRange().first, zoomRange().last); zoomChanged() }
        }
    }

    private fun zoomChanged() {
        Prefs.putInt(this, "zoom", wantZoom)
        noOverviewUntil = System.currentTimeMillis() + 180000       // người dùng tự zoom: tạm dừng chế độ toàn tuyến
        forceFetch = true
        lastFetchMs = 0
    }
}
