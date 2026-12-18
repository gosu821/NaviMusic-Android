package com.navimusic.bridge

import android.graphics.Bitmap
import java.util.concurrent.ConcurrentHashMap

/** Dữ liệu dẫn đường đã tách từ thông báo Google Maps. icon = bitmap 1-bit 40x40 (200 byte) hoặc null. */
class NavInfo(val code: Int, val text: String, val dist: String, val extra: String, val icon: ByteArray?)

/** Ảnh bìa lấy từ thông báo trình phát, kèm tên bài của thông báo đó (để không dùng nhầm ảnh bài cũ). */
class ArtEntry(val title: String, val bmp: Bitmap)

/** Cầu nối giữa NotifListener (đọc thông báo) và BridgeService (gửi BLE). */
object Bus {
    @Volatile var navDebug: String = "(chưa thấy thông báo dẫn đường của Google Maps)"
    @Volatile var mapStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("BẢN ĐỒ", v) } }
    @Volatile var gpsStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("GPS", v) } }
    @Volatile var musicStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("NHẠC", v) } }
    @Volatile var onListener: (() -> Unit)? = null       // NotifListener vừa kết nối → nạp lại phiên nhạc
    @Volatile var coverStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("ẢNH BÌA", v) } }
    @Volatile var aodStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("AOD", v) } }
    @Volatile var routeStatus: String = "Chưa chọn điểm đến"
        set(v) { if (field != v) { field = v; AppLog.add("ĐƯỜNG ĐI", v) } }
    @Volatile var onNav: ((NavInfo?) -> Unit)? = null   // null = kết thúc dẫn đường
    @Volatile var onArt: (() -> Unit)? = null            // có thông báo trình phát mới (ảnh bìa mới)
    @Volatile var lyrCands: List<LyricsFetcher.Option>? = null      // ứng viên lời cho chọn thủ công
    @Volatile var lyrCandsNew = false
    @Volatile var lyrStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("LYRICS", v) } }
    @Volatile var notifStatus: String = "-"
        set(v) { if (field != v) { field = v; AppLog.add("THÔNG BÁO", v) } }
    @Volatile var onNotif: ((NotifForward.Msg) -> Unit)? = null      // thông báo điện thoại cần gửi sang ESP32
    @Volatile var onNotifGone: ((Int) -> Unit)? = null               // thông báo đã bị xóa trên điện thoại (id)
    @Volatile var onCall: (() -> Unit)? = null                       // trạng thái cuộc gọi đến đổi (Calls.ringing)
    val notifArt = ConcurrentHashMap<String, ArtEntry>()
}
