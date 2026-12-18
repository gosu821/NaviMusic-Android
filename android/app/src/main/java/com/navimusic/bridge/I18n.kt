package com.navimusic.bridge

import android.content.Context

/**
 * Ngôn ngữ giao diện: Tiếng Việt (tên ngắn 2–3 từ) / English.
 * Mã nguồn vẫn giữ chuỗi gốc tiếng Việt; hàm [t] đổi chuỗi gốc thành tên ngắn (VI) hoặc tiếng Anh (EN).
 * Dòng bảng: "khóa gốc ¦ VI ngắn ¦ EN". Khóa bắt đầu bằng ^ = khớp theo tiền tố (dùng cho đoạn giải thích dài).
 * Chuỗi trạng thái động (có số, tên…) được đổi sang EN bằng danh sách thay cụm từ [SUBS].
 */
object I18n {
    @Volatile var en = false
    fun init(c: Context) { en = Prefs.str(c, "lang", "vi") == "en" }

    private val exact = HashMap<String, Pair<String, String>>()
    private val pfx = ArrayList<Triple<String, String, String>>()

    /** Dùng ở nơi không có Activity (widget, tile, service): đọc ngôn ngữ từ Prefs rồi dịch. */
    fun tr(c: Context, s: String): String { init(c); return t(s) }

    fun t(s: String): String {
        if (s.isEmpty()) return s
        one(s)?.let { return it }
        if (s.contains('\n')) return s.split("\n").joinToString("\n") { line -> if (line.isEmpty()) line else (one(line) ?: sub(line)) }
        return sub(s)
    }

    private fun one(s: String): String? {
        exact[s]?.let { return pick(it.first, it.second, s) }
        for (p in pfx) if (s.startsWith(p.first)) return pick(p.second, p.third, s)
        return null
    }

    private fun sub(s: String): String {
        if (!en) return s
        var r = s
        for ((a, b) in SUBS) if (r.contains(a)) r = r.replace(a, b)
        return r
    }

    private fun pick(vi: String, e: String, orig: String): String {
        val r = if (en) (if (e.isEmpty()) orig else e) else (if (vi.isEmpty()) orig else vi)
        return if (r.contains("{ADB}")) r.replace("{ADB}", QuickToggle.ADB_CMD) else r
    }

    private const val SEP = " ¦ "

    private val TABLE = """
Thiết lập lần đầu ¦ Thiết lập ¦ Setup
Điều khiển ¦ Điều khiển ¦ Control
Nhạc & ảnh bìa ¦ Nhạc ¦ Music
Điểm đến & đường xanh ¦ Điểm đến ¦ Destination
Nguồn bản đồ ¦ Bản đồ ¦ Map source
Intro & tên trên ESP32 ¦ Tên & intro ¦ Name & intro
Thông báo trên ESP32 (vuốt xuống) ¦ Thông báo ¦ Alerts
Lời bài hát (Lyrics) trên ESP32 ¦ Lyrics ¦ Lyrics
Màn hình chờ AOD (ảnh · GIF · đồng hồ) ¦ AOD ¦ AOD
Xoay màn hình ESP32 ¦ Xoay màn hình ¦ Rotation
Xoay màn hình ¦ Xoay màn hình ¦ Rotation
Giao diện ¦ Giao diện ¦ Theme
Widget 4 ô ngoài màn hình ¦ Widget ¦ Widgets
Ngủ nhẹ ESP32 ¦ Ngủ nhẹ ¦ Sleep
Tự ngủ khi chạy bằng pin ¦ Tự ngủ ¦ Auto sleep on battery
Ngủ sau khi mất kết nối điện thoại ¦ Sau mất kết nối ¦ Sleep after phone disconnects
Ngủ khi không chạm màn hình ¦ Khi không chạm ¦ Sleep when not touched
Ngủ ngay ¦ Ngủ ¦ Sleep now
Đánh thức ¦ Thức ¦ Wake
ESP32 đang ngủ (tắt màn) ¦  ¦ ESP32 is asleep (screen off)
ESP32 đang thức ¦  ¦ ESP32 is awake
^• Khi chạy BẰNG PIN: ESP32 tắt đèn nền ¦ Chạy pin: tắt màn, hạ CPU, Bluetooth thưa. ¦ On battery: ESP32 turns the backlight off, drops the CPU to 80 MHz and advertises Bluetooth less often (every 1–1.5 s). Data still arrives.
^• Thức dậy khi chạm màn hình ¦ Thức khi chạm / nối lại / cắm USB-C. ¦ Wakes on touch, when the phone reconnects, or when USB-C is plugged in.
^• Widget nút Kết nối ¦ Widget Kết nối: tắt = tắt màn rồi ngắt; bật = nối lại. ¦ Widget Connect button: off = ESP32 turns its screen off, then disconnects; on = scan and reconnect, ESP32 wakes up.
^• Đang cắm USB-C thì không tự ngủ ¦ Cắm USB-C: không tự ngủ. ¦ No auto sleep on USB-C (Sleep now / the widget still work).
Cảnh báo tốc độ ¦ Tốc độ ¦ Speed alert
Cuộc gọi đến ¦ Cuộc gọi ¦ Calls
Loại xe ¦  ¦ Vehicle
Xe máy ¦  ¦ Motorbike
Ô tô ¦  ¦ Car
Giới hạn xe máy ¦  ¦ Motorbike limit
Giới hạn ô tô ¦  ¦ Car limit
Hiện cuộc gọi đến trên ESP32 ¦  ¦ Show incoming calls on ESP32
Cấp quyền nghe / từ chối cuộc gọi điện thoại ¦  ¦ Allow answering / declining phone calls
Xóa trên ESP32 thì xóa cả trên điện thoại ¦  ¦ Clearing on ESP32 also clears on phone
^Vuốt xóa / nút XOA trên ESP32 ¦  ¦ Swiping away / the clear button on the ESP32 also removes that notification on the phone. Notifications removed on the phone always disappear from the ESP32 (synced every 15 s).
^• Khi tốc độ (GPS điện thoại) vượt giới hạn ¦  ¦ When the speed (phone GPS) stays over the limit for 2 s, the ESP32 screen border flashes red and the km/h turns red. It clears once you are 3 km/h under the limit.
^• Giới hạn do bạn chọn theo loại xe ¦  ¦ The limit is the one you pick per vehicle, not the sign on each road. Pick what fits the roads you usually drive.
^• Cần bật bản đồ/GPS ¦  ¦ Map/GPS must be on (the ESP32 needs the speed).
^• Giới hạn theo đường lấy từ Waze Mod ¦  ¦ The per-road limit comes from Waze Mod (running, even while you navigate with Google Maps). Roads without a sign, or no Waze Mod, use the fixed limit below. The ESP32 shows a round red-ring sign with the limit.
^• Xe máy: giới hạn theo đường không vượt ¦  ¦ Motorbike: the per-road limit never goes above the motorbike limit you pick.
^• Nối Waze: trong Waze vào Cài đặt Mod ¦  ¦ Link Waze: in Waze open Mod settings > Devices > HUD Link, pick BLE, pick the ESP32-NaviMusic device, then turn it on.
Giới hạn theo đường (Waze) ¦  ¦ Per-road limit (Waze)
^• Waze cách 1 (khuyên dùng) ¦  ¦ Waze option 1 (recommended): app link. Tap "Allow Waze Mod link" and accept in Waze Mod (V14+). The app reads navigation + the limit from Waze Mod and sends them over the existing link: navigate with Waze Mod and the ESP32 shows the map + turn banner like Google Maps. Waze Mod must be running.
^• Waze cách 2: HUD Link ¦  ¦ Waze option 2: HUD Link. In Waze open Mod settings > Devices > HUD Link, pick BLE, pick the ESP32-NaviMusic device, then turn it on.
Liên kết Waze Mod (chỉ đường + giới hạn tốc độ) ¦  ¦ Link Waze Mod (navigation + speed limit)
Cấp quyền liên kết Waze Mod ¦  ¦ Allow Waze Mod link
Tự bật/tắt Waze Mod theo Google Maps ¦  ¦ Auto start/stop Waze Mod with Google Maps
Hiện trên ESP32 (cột bên phải bản đồ) ¦  ¦ Show on ESP32 (column right of the map)
Biển giới hạn tốc độ ¦  ¦ Speed limit sign
^Để chạm bài "Gần đây" trên ESP32 ¦  ¦ So that tapping a "Recent" song on the ESP32 makes YouTube Music play the exact song: the app looks up the video id from title + artist, then opens music.youtube.com/watch?v=<id> in the same app that played it.
^Tạo khóa: Google Cloud Console ¦  ¦ Create a key: Google Cloud Console → new project → APIs & Services → Library → enable "YouTube Data API v3" → Credentials → Create credentials → API key (best: Restrict key to YouTube Data API v3).
^Miễn phí khoảng 100 lần tra ¦  ¦ Free for about 100 lookups per day; each song is looked up once and saved. The key stays on this phone.
YouTube Data API key ¦  ¦ YouTube Data API key
Cập nhật ¦  ¦ Updates
^App và firmware ESP32 tự kiểm tra bản mới ¦  ¦ The app and ESP32 firmware check GitHub for new versions. The repos are private, so a read-only token is needed: GitHub > Settings > Developer settings > Fine-grained tokens, pick the 2 repos NaviMusic-APK and NaviMusicESP32-S3, permission Contents: Read-only.
^Android luôn hỏi trước khi cài app ¦  ¦ Android always asks before installing the app (tap Install once). Firmware is sent over Bluetooth; the first time you must flash by cable a version that supports it. If power is lost midway, the ESP32 keeps running the old version.
GitHub token (chỉ đọc) ¦  ¦ GitHub token (read-only)
Tự kiểm tra bản mới ¦  ¦ Check for new versions automatically
Thông báo khi có bản mới ¦  ¦ Notify when a new version is out
Tự tải bản app mới ¦  ¦ Download new app versions automatically
Kiểm tra ngay ¦  ¦ Check now
Cập nhật app ¦  ¦ Update app
Cập nhật ESP32 ¦  ¦ Update ESP32
mới nhất ¦  ¦ latest
có bản mới ¦  ¦ update available
App mới ¦  ¦ New app
ESP32 mới ¦  ¦ New ESP32
Kiểm tra lúc ¦  ¦ Checked at
App đang là bản mới nhất ¦  ¦ The app is up to date
ESP32 đang là bản mới nhất ¦  ¦ The ESP32 is up to date
ESP32 chưa kết nối hoặc firmware chưa hỗ trợ cập nhật qua Bluetooth ¦  ¦ ESP32 not connected, or its firmware cannot update over Bluetooth
chưa rõ ¦  ¦ unknown
chưa kết nối ¦  ¦ not connected
Cho phép NaviMusic cài ứng dụng, rồi bấm Cập nhật app lại ¦  ¦ Allow NaviMusic to install apps, then tap Update app again
Đang gửi firmware… ¦  ¦ Sending firmware…
Cầu nối chưa chạy ¦  ¦ The bridge is not running
Chưa có GitHub token ¦  ¦ No GitHub token yet
Có bản cập nhật mới ¦  ¦ New update available
Mở NaviMusic > Cài đặt > Cập nhật ¦  ¦ Open NaviMusic > Settings > Updates
Bản app mới đã tải xong ¦  ¦ New app version downloaded
Bấm để cài đặt ¦  ¦ Tap to install
Camera (tốc độ, đèn đỏ, phạt nguội) ¦  ¦ Cameras (speed, red light, enforcement)
Cảnh sát giao thông ¦  ¦ Traffic police
Sự cố, nguy hiểm (tai nạn, kẹt xe, công trường...) ¦  ¦ Incidents & hazards (accidents, jams, roadworks...)
Biển báo (đổi tốc độ, cấm rẽ, đường sắt, trạm thu phí...) ¦  ¦ Road signs (limit change, no turns, railway, toll...)
Vùng cấm vượt ¦  ¦ No-passing zone
Cấp quyền hiển thị trên ứng dụng khác ¦  ¦ Allow display over other apps
Đã có quyền ¦  ¦ Already allowed
^• Tự bật/tắt Waze Mod: ¦  ¦ Auto start/stop Waze Mod: when you open Google Maps and Waze isn't running, the app wakes Waze in the background (if needed it opens Waze for 1.5 s, then goes back to Google Maps). 20 s after Google Maps stops navigating, the app taps Waze's Turn off button (only if the app started it). Needs NaviMusic Accessibility + display over other apps.
Dùng Google Maps: nhắc chạy Waze kèm ¦  ¦ Using Google Maps: remind to run Waze along
^Waze không dẫn đường thì bị Android dừng ¦  ¦ Waze gets stopped by Android in the background when it is not navigating. While Google Maps navigates, the app shows a notification: tap once so Waze navigates to the same destination (stays alive in the background), then switch back to Google Maps. The ESP32 still follows Google Maps and only takes the speed sign from Waze. The app needs the destination (auto via Accessibility, or shared from Google Maps).
Chỉ đường bằng Waze ¦ Waze ¦ Navigate in Waze
Hãy chọn điểm đến trước ¦  ¦ Pick a destination first
Đang đọc điểm đến từ Waze… ¦  ¦ Reading the destination from Waze…
^Waze Mod: chọn điểm đến ở đây ¦  ¦ Waze Mod: pick the destination here, then tap "Navigate in Waze" (Waze opens with the same destination), or in Waze pick the destination > Share > NaviMusic Bridge. The green line picks the route that best matches Waze.
Không thấy Waze Mod (cần V14+) ¦  ¦ Waze Mod not found (needs V14+)
Đã liên kết Waze Mod ¦  ¦ Waze Mod linked
Chưa cấp quyền ¦  ¦ Not allowed
^• Khi có cuộc gọi đến (điện thoại, Zalo ¦  ¦ On an incoming call (phone, Zalo, Messenger, Telegram…), the ESP32 shows a small card: caller name + Decline / Answer buttons. It hides when you answer on the phone or the call ends.
^• App đọc thông báo cuộc gọi ¦  ¦ The app reads the call notification (needs "Notification access"). Answer/Decline press the buttons of that notification for you; depending on the calling app, some may not accept it. Regular phone calls may also need the "Manage calls" permission below.
^• Tên người gọi hiện không dấu ¦  ¦ The caller name is shown without diacritics on the ESP32.
Pin ESP32 ¦ Pin ¦ Battery
Đọc pin trên ESP32 ¦ Đọc pin ¦ Read battery
Báo khi sạc đầy ¦ Báo đầy ¦ Notify when full
Báo khi sạc đạt mức ¦ Báo theo mức ¦ Notify at charge level
^Bo tự ngắt sạc khi đầy; app báo ¦ Bo tự ngắt sạc; app báo khi đầy. ¦ The board stops charging by itself when full; the app notifies on the phone and shows a popup on the ESP32.
^• Báo sạc: chip sạc trên bo tự ngắt ¦ Báo 1 lần mỗi lần sạc: đạt mức chọn và khi đầy. ¦ Charge alerts: the board's charger chip stops charging by itself when full (ESP32 can't control it). The app notifies once per charge: at the chosen level (80/90%, unplugging early helps battery life) and when full. "Full" is estimated from voltage, so it may be a few minutes off; the divider factor must be calibrated.
Hiệu chuẩn (đo pin bằng đồng hồ) ¦ Hiệu chuẩn ¦ Calibrate
Hiệu chuẩn ngay ¦ Hiệu chuẩn ¦ Calibrate
Dung lượng pin (mAh) – dùng để ước lượng mA tiêu thụ ¦ Dung lượng mAh ¦ Capacity mAh
Điện áp CẠN mỗi cell (mV) – coi là 0%, mặc định 3300 ¦ Cạn mV ¦ Empty mV
Điện áp ĐẦY mỗi cell (mV) – coi là 100%, mặc định 4150 ¦ Đầy mV ¦ Full mV
Chưa nhận dữ liệu pin (firmware cũ?) ¦ Chưa có dữ liệu pin ¦ No battery data
Pin đã đầy – hiệu chuẩn 4,2 V ¦ Pin đầy · Cal ¦ Battery full · Calibrate 4.2 V
ESP32 chưa thấy điện áp ở chân pin ¦  ¦ ESP32 sees no voltage on the battery pin
^Tắt nếu chưa nối pin vào cổng pin ¦ Tắt nếu chưa nối pin. ¦ Turn off if no battery is connected (ESP32 hides the battery icon).
^Nhập điện áp pin thật ¦  ¦ Enter the real battery voltage (mV), e.g. 3950 — not the ADC pin mV
^• Pin LiPo 1 cell ¦ Pin LiPo 1S ở cổng 2 chân, đo qua GPIO5. Kiểm tra cực trước khi cắm. ¦ 1S LiPo on the 2-pin port, read via GPIO5. Check polarity before plugging in.
^• Hệ số chia áp mặc định ¦ Hệ số mặc định 1,87 – % sai thì hiệu chuẩn. ¦ Default divider factor 1.87 — calibrate if % is wrong.
^• Nguồn tự nhận 3 chế độ ¦ Tự nhận: chỉ pin · chỉ USB-C · USB-C + pin (sạc/đầy). ¦ Auto-detected: battery only · USB-C only (plug icon) · USB-C + battery (bolt: charging or full). No charge pin on the board, so ESP32 infers it from voltage: plug/unplug is seen in ~5–10 s, slow charging after ~1.5 min. A computer (firmware upload) is detected for sure via the USB signal. Booting already plugged in with a full battery may show "battery only" until you re-plug.
^• Cắm USB-C để sạc ¦ Cắm USB-C: icon pin có tia sét (ESP32 đoán từ điện áp). ¦ USB-C plugged in: bolt on battery icon (ESP32 infers it from voltage).
^• Khi đang sạc ¦ Khi sạc % có thể cao hơn thực tế. ¦ % may read high while charging.
^Không có đồng hồ đo: sạc đầy pin ¦  ¦ No meter: charge the battery fully via USB-C (a few hours, until it stops), then tap the button below. The app assumes 4.2 V to compute the factor. Tap only when the battery is full.
Độ sáng màn hình ESP32 ¦ Độ sáng ¦ Brightness
Debug & nhật ký lỗi ¦ Nhật ký ¦ Logs
Trợ năng – tự nhận điểm đến ¦ Trợ năng ¦ Accessibility
Bluetooth ¦ Bluetooth ¦ Bluetooth
Vị trí (GPS) ¦ Vị trí ¦ Location
Thông báo của app ¦ Thông báo app ¦ App alerts
Đọc thông báo (nhạc & dẫn đường Google Maps) ¦ Đọc thông báo ¦ Read alerts
Chạy nền không bị tắt (pin) ¦ Chạy nền ¦ Background
Trợ năng (tuỳ chọn – tự nhận điểm đến) ¦ Trợ năng ¦ Accessibility
Cấp nhanh: Bluetooth + Vị trí + Thông báo ¦ Cấp tất cả ¦ Grant all
Cấp quyền ¦ Cấp quyền ¦ Grant
Mở cài đặt Bluetooth ¦ Mở Bluetooth ¦ Open Bluetooth
Mở cài đặt vị trí ¦ Mở Vị trí ¦ Open Location
Mở cài đặt thông báo ¦ Mở Thông báo ¦ Open Alerts
Mở cài đặt truy cập thông báo ¦ Mở quyền đọc ¦ Open access
Mở thông tin ứng dụng (nếu bị khóa) ¦ Thông tin app ¦ App info
Mở cài đặt pin ¦ Mở Pin ¦ Open Battery
Mở cài đặt Trợ năng ¦ Mở Trợ năng ¦ Open Access.
▶ BẮT ĐẦU ¦ ▶ Chạy ¦ ▶ Start
■ DỪNG ¦ ■ Dừng ¦ ■ Stop
RESET NHANH ¦ Reset ¦ Reset
Khởi động lại ¦ Khởi động lại ¦ Reboot
Sửa nhạc & ảnh bìa ¦ Sửa nhạc ¦ Fix music
Sửa lỗi GPS ¦ Sửa GPS ¦ Fix GPS
Sửa GPS ¦ Sửa GPS ¦ Fix GPS
Sửa lỗi nhanh ¦ Sửa lỗi ¦ Quick fix
Gửi tọa độ thử ¦ Thử GPS ¦ Test GPS
📍 Gửi tọa độ thử ¦ Thử GPS ¦ Test GPS
Gửi thử ¦ Gửi thử ¦ Send test
Kiểm tra ¦ Kiểm tra ¦ Check
Lấy token ¦ Lấy token ¦ Get token
Mở Google Cloud ¦ Google Cloud ¦ Google Cloud
Public token (bắt đầu bằng pk.) ¦ Mapbox token ¦ Mapbox token
Style (mặc định streets-v12, nhẹ hơn: light-v11) ¦ Style ¦ Style
Mapbox (khuyên dùng) ¦ Mapbox ¦ Mapbox
Số ảnh tối đa mỗi tháng ¦ Giới hạn tháng ¦ Monthly limit
Hạn mức ảnh bản đồ / tháng ¦ Giới hạn tháng ¦ Monthly limit
Chế độ nhẹ (nạp nhanh) ¦ Chế độ nhẹ ¦ Light mode
Dùng bản đồ / dẫn đường ¦ Bản đồ ¦ Map
Tự nhận điểm đến từ Google Maps ¦ Tự nhận đích ¦ Auto destination
Tên/địa chỉ điểm đến, hoặc tọa độ (lat,lon) ¦ Điểm đến hoặc lat,lon ¦ Place or lat,lon
Tìm & vẽ đường ¦ Tìm đường ¦ Find route
Xóa ¦ Xóa ¦ Clear
Chọn tuyến:  ¦ Tuyến:  ¦ Route:
Bản đồ xoay theo hướng đi ¦ Xoay theo hướng ¦ Heading up
Gửi ảnh bản đồ sang ESP32 ¦ Gửi bản đồ ¦ Send map
Tên của bạn (hiện: Xin chao, <tên>) ¦ Tên bạn ¦ Your name
Tính năng 1 ¦ Dòng 1 ¦ Line 1
Tính năng 2 ¦ Dòng 2 ¦ Line 2
▶ Xem thử intro trên ESP32 ¦ ▶ Xem thử ¦ ▶ Preview
Lưu ¦ Lưu ¦ Save
Hủy ¦ Hủy ¦ Cancel
Đã hiểu ¦ OK ¦ OK
Sao chép ¦ Sao chép ¦ Copy
Chia sẻ ¦ Chia sẻ ¦ Share
Chia sẻ báo cáo ¦ Chia sẻ ¦ Share
Xóa nhật ký ¦ Xóa nhật ký ¦ Clear log
Chuyển thông báo sang ESP32 ¦ Gửi thông báo ¦ Forward alerts
Chọn ứng dụng được phép ¦ Chọn app ¦ Pick apps
Ứng dụng được gửi thông báo ¦ Chọn app ¦ Pick apps
Popup thông báo trên ESP32 ¦ Popup ¦ Popup
Popup hiện trong ¦ Popup hiện ¦ Popup time
10 giây ¦ 10 giây ¦ 10 s
30 giây ¦ 30 giây ¦ 30 s
1 phút ¦ 1 phút ¦ 1 min
2 phút ¦ 2 phút ¦ 2 min
Chọn 4 nút chính ¦ 4 nút chính ¦ Main 4
Nút nhanh trên bảng thông báo ESP32 ¦ Nút nhanh ¦ Quick tiles
Chọn đúng 4 nút hiển thị trang đầu ¦ Chọn 4 nút ¦ Pick 4 tiles
Hãy chọn đúng 4 nút ¦ Chọn đúng 4 nút ¦ Pick exactly 4
Chuông popup thông báo ¦ Chuông popup ¦ Popup bell
Chế độ (Tự động/Bản đồ/Nhạc) ¦ Chế độ ¦ Mode
Xoay màn hình ¦ Xoay ¦ Rotate
Reset ¦ Reset ¦ Reset
Điện áp TỔNG đo bằng đồng hồ (mV), ví dụ 4012 ¦ Đo mV ¦ Measured mV
Nhập điện áp (mV), ví dụ 4012 ¦ Đo mV ¦ Measured mV
Độ sáng màn hình ESP32 ¦ Độ sáng ¦ Brightness
Ảnh / GIF ¦ Ảnh / GIF ¦ Images
Danh sách ảnh / GIF ¦ Danh sách ¦ Library
Khi chờ hiển thị ¦ Hiển thị ¦ Show
Đồng hồ ¦ Đồng hồ ¦ Clock
Chuyển ngẫu nhiên ¦ Ngẫu nhiên ¦ Shuffle
Lấp đầy màn hình (cắt ảnh) ¦ Lấp đầy ¦ Fill screen
Tự vào AOD sau khi không chạm ¦ Tự vào AOD ¦ Auto AOD
Khi chỉ nghe nhạc (không dẫn đường), tự vào AOD sau ¦ AOD khi nghe nhạc ¦ AOD on music
Tự đổi ảnh/GIF mỗi ¦ Tự đổi mỗi ¦ Auto change
Số khung hình mỗi GIF ¦ Khung / GIF ¦ Frames / GIF
16 (mượt) ¦ 16 (mượt) ¦ 16 (smooth)
Bật AOD ngay ¦ Bật AOD ¦ AOD on
Tắt AOD (về giao diện chính) ¦ Tắt AOD ¦ AOD off
Gửi lại ảnh lên ESP32 ¦ Gửi lại ảnh ¦ Resend
Xóa hết trên ESP32 ¦ Xóa hết ¦ Wipe all
Giải phóng bộ nhớ & nạp lại ¦ Giải phóng RAM ¦ Free memory
Chọn ảnh/GIF ¦ Chọn ảnh ¦ Pick image
＋ Chọn từ máy ¦ ＋ Từ máy ¦ ＋ From phone
＋ Thêm từ link ¦ ＋ Từ link ¦ ＋ From link
Dán link imgur / giphy / tenor / link ảnh .gif .jpg ¦ Dán link ảnh/GIF ¦ Paste image/GIF link
Bật tính năng lời bài hát ¦ Bật Lyrics ¦ Lyrics on
Chế độ chọn lời ¦ Chế độ ¦ Mode
Tự động (chấm điểm) ¦ Tự động ¦ Auto
Thủ công ¦ Thủ công ¦ Manual
Thứ tự & bật/tắt nguồn (giữ ≡ rồi kéo lên/xuống) ¦ Nguồn lời ¦ Sources
Khóa API Musixmatch chính thức (tùy chọn) ¦ Musixmatch key ¦ Musixmatch key
Bỏ trống = dùng token miễn phí ¦ Bỏ trống = free ¦ Empty = free
Lệch thời gian lời ¦ Lệch giờ ¦ Offset
Làm mới token ¦ Làm mới token ¦ Refresh token
Chọn lời thủ công ¦ Chọn lời ¦ Pick lyrics
Xóa cache & tra lại ¦ Tra lại ¦ Re-fetch
Chọn nguồn lời cho bài đang phát ¦ Chọn nguồn lời ¦ Pick source
Theo hệ thống ¦ Hệ thống ¦ System
Sáng ¦ Sáng ¦ Light
Tối ¦ Tối ¦ Dark
Thêm widget ¦ Thêm widget ¦ Add widget
Thêm ô cài đặt nhanh ¦ Thêm ô nhanh ¦ Add tile
Trạng thái hiện tại ¦ Trạng thái ¦ Status
Quyền của app ¦ Quyền ¦ Permissions
Cách dò lỗi: ¦ Dò lỗi ¦ Troubleshoot
Lỗi làm app thoát gần nhất ¦ Lỗi gần nhất ¦ Last crash
Nhật ký sự kiện (mới nhất ở trên) ¦ Nhật ký ¦ Event log
Trợ năng đọc được ¦ Trợ năng đọc ¦ Screen text
Thông báo dẫn đường Google Maps ¦ Thông báo Maps ¦ Maps alerts
Chức năng ¦ Chức năng ¦ Function
Điều khiển ¦ Điều khiển ¦ Control
Đã sao chép báo cáo ¦ Đã sao chép ¦ Copied
Không mở được liên kết ¦ Không mở được link ¦ Can't open link
Không mở được trình chọn ảnh ¦ Không mở được ¦ Can't open picker
Hãy dán link ảnh/GIF ¦ Dán link trước ¦ Paste a link
Hãy nhập điểm đến ¦ Nhập điểm đến ¦ Enter a place
Đang kiểm tra… ¦ Đang kiểm tra… ¦ Checking…
Đang tìm… ¦ Đang tìm… ¦ Searching…
Đang tải ảnh/GIF… ¦ Đang tải… ¦ Loading…
Đang nạp lại nhạc… ¦ Đang nạp nhạc… ¦ Reloading music…
Đang khởi động lại GPS… ¦ Đang sửa GPS… ¦ Restarting GPS…
Đang gửi thông báo thử… ¦ Đang gửi… ¦ Sending…
Đang gửi lời sang ESP32… ¦ Đang gửi lời… ¦ Sending lyrics…
Đang tra các nguồn… ¦ Đang tra… ¦ Searching…
Đang nạp token Musixmatch… ¦ Đang nạp token… ¦ Loading token…
Đang đọc điểm đến từ Google Maps… ¦ Đang đọc… ¦ Reading…
Đang giải phóng bộ nhớ AOD trên ESP32… ¦ Đang giải phóng… ¦ Freeing memory…
Sẽ nạp lại ảnh AOD trong giây lát ¦ Sắp nạp lại ¦ Reloading soon
Xong ✓ – ảnh sẽ được nạp lên ESP32 ¦ Xong ✓ ¦ Done ✓
Đã thêm ✓ ¦ Đã thêm ✓ ¦ Added ✓
Đã gửi ¦ Đã gửi ¦ Sent
Đã gửi – ESP32 tự tính lại hệ số chia áp ¦ Đã gửi ¦ Sent
Đã xóa điểm đến ¦ Đã xóa ¦ Cleared
Đã xóa cache và tra lại lời (cache bài cũ cũng tự xóa khi sang bài mới) ¦ Đang tra lại ¦ Re-fetching
Hãy chọn đúng 4 nút ¦ Chọn đúng 4 nút ¦ Pick exactly 4
Mẹo: từ imgur / giphy / Facebook / Reddit… bấm Chia sẻ → NaviMusic Bridge để thêm thẳng. ¦ Mẹo: Chia sẻ → NaviMusic ¦ Tip: Share → NaviMusic
Nhấn giữ màn hình chính → Tiện ích (Widgets) → NaviMusic Bridge ¦ Giữ màn hình chính → Widget ¦ Long-press home → Widgets
Kéo thanh thông báo xuống → biểu tượng bút chì → kéo ô  ¦ Sửa nhanh → kéo ô ¦ Edit quick settings → drag tile
Chưa cấp quyền adb – widget sẽ mở Cài đặt Trợ năng ¦ Chưa cấp adb ¦ adb not granted
✓ Đã cấp quyền bật/tắt Trợ năng trực tiếp ¦ ✓ Đã cấp adb ¦ ✓ adb granted
Android dưới 13: không cần cấp riêng ¦ Không cần cấp ¦ Not needed
Chưa nối ESP32 ¦ Chưa nối ¦ Not linked
Chưa chạy ¦ Chưa chạy ¦ Idle
Chưa chọn ¦ Chưa chọn ¦ None
Chưa cấp ¦ Chưa cấp ¦ Not granted
Đã dừng ¦ Đã dừng ¦ Stopped
Đã chọn ¦ Đã chọn ¦ Selected
Đã kết nối ¦ Đã nối ¦ Connected
Mất kết nối ¦ Mất kết nối ¦ Disconnected
Thiếu quyền ¦ Thiếu quyền ¦ No permission
BẬT ¦ BẬT ¦ ON
TẮT ¦ TẮT ¦ OFF
(không có) ¦ (trống) ¦ (none)
(trống) ¦ (trống) ¦ (empty)
ESP32 đang ở AOD ¦ Đang AOD ¦ In AOD
ESP32 đang ở giao diện chính ¦ Đang ở màn chính ¦ On main screen
NaviMusic · ESP32 JC3248W535 ¦ ESP32 JC3248W535 ¦ ESP32 JC3248W535
Cài đặt ¦ Cài đặt ¦ Settings
Thiết lập ¦ Thiết lập ¦ Setup
Chính ¦ Chính ¦ Main
Debug ¦ Nhật ký ¦ Logs
API ¦ API ¦ API
không chính thức ¦ không chính thức ¦ unofficial
Tiếng Việt ¦ Tiếng Việt ¦ Tiếng Việt
English ¦ English ¦ English
Widget 4 ô ngoài màn hình ¦ Widget ¦ Widgets
Ngôn ngữ ¦ Ngôn ngữ ¦ Language
^Bật lần lượt các mục bên dưới ¦ Bật từng mục, rồi nhập token ở tab API. ¦ Enable each item, then add tokens in API.
^0°/180° = dọc ¦ 0°/180° dọc · 90°/270° ngang. ¦ 0°/180° portrait · 90°/270° landscape.
^1) Bấm ¦ Thử GPS: icon xanh = OK. Bật Vị trí chính xác, ra chỗ thoáng 1–2 phút. ¦ Test GPS: green icon = OK. Enable precise location, go outdoors 1–2 min.
^2) Bật Vị trí ¦ Bật Vị trí chính xác. ¦ Enable precise location.
^3) Ra chỗ thoáng ¦ Ra chỗ thoáng 1–2 phút. ¦ Go outdoors 1–2 min.
^App chỉ đọc chữ trên màn hình Google Maps ¦ Chỉ đọc tên điểm đến trên Google Maps. ¦ Only reads the destination name on Google Maps.
^Bật/tắt ngay trên ESP32 ¦ Có thể đổi ngay trên ESP32. ¦ Also togglable on ESP32.
^Bật: khi có thông báo mới ¦ Hiện viên thuốc khi có thông báo mới; vuốt trái/phải để xóa. ¦ Pill popup on new alert; swipe to dismiss.
^Bật: phóng ảnh phủ kín ¦ Bật: cắt ảnh cho đầy màn hình. ¦ On: crop to fill the screen.
^Bật: ảnh/GIF kế tiếp ¦ Bật: chọn ngẫu nhiên. ¦ On: random order.
^Cách nhanh: Google Maps ¦ Maps → Chia sẻ → NaviMusic. ¦ Maps → Share → NaviMusic.
^Cần tạo API key trong Google Cloud ¦ Cần API key Google, bật Maps Static API. ¦ Needs a Google API key with Maps Static API.
^Màn hình chào (intro) ¦ Tên hiện ở màn chào và AOD. ¦ Name shows on intro and AOD.
^Nếu ESP32 không hiện tên bài ¦ Cấp quyền đọc thông báo, phát 1 bài, bấm Sửa nhạc. ¦ Grant alert access, play a song, tap Fix music.
^RESET NHANH: ngắt và nối lại ¦ Reset: nối lại BLE. Khởi động lại: reboot ESP32. ¦ Reset: reconnect BLE. Reboot: restart ESP32.
^Tạo tài khoản tại account.mapbox.com ¦ Lấy token ở account.mapbox.com. ¦ Get a token at account.mapbox.com.
^Widget 4 ô: ¦ Widget: AOD · Trợ năng · Kết nối · Reset. ¦ Widget: AOD · Access · Link · Reset.
^\n→ Bị từ chối ¦ \n→ Bị từ chối: kiểm tra Maps Static API, Billing, giới hạn key. ¦ \n→ Denied: check Maps Static API, billing, key limits.
^\n→ Chưa BẬT ¦ \n→ Chưa bật Maps Static API. ¦ \n→ Maps Static API not enabled.
^\n→ Key đang bị GIỚI HẠN ¦ \n→ Key bị giới hạn: chọn None. ¦ \n→ Key restricted: choose None.
^\n→ Project chưa gắn ¦ \n→ Project chưa có Billing. ¦ \n→ Project has no billing.
^Ít khung hình hơn ¦ Ít khung hơn, nạp nhanh hơn. ¦ Fewer frames, faster upload.
^Điện thoại tải ảnh bản đồ ¦ Điện thoại tải bản đồ rồi gửi qua Bluetooth. ¦ Phone fetches the map and sends it over Bluetooth.
^Đạt hạn mức ¦ Đạt giới hạn thì ngừng tải ảnh mới. ¦ Stops fetching at the limit.
^• % tính theo đường cong ¦ % theo đường cong xả Li-ion. ¦ % from the Li-ion discharge curve.
^• Bảng này gồm icon ¦ Bảng vuốt xuống: BLE, GPS, Xoay, Reset, AOD, Chuông. ¦ Pull-down: BLE, GPS, Rotate, Reset, AOD, Bell.
^• Cần cấp quyền ¦ Cần quyền đọc thông báo. ¦ Needs alert access.
^• ESP32 tự vào AOD ¦ AOD tự bật sau thời gian chờ. ¦ AOD starts after the idle time.
^• GIF được lấy mẫu ¦ GIF lấy mẫu vài khung (BLE chậm). ¦ GIFs are sampled to a few frames (BLE is slow).
^• Khi bài đang phát có lời ¦ Chạm chip Lyrics trên ESP32 để xem lời. ¦ Tap the Lyrics chip on ESP32.
^• Kéo ≡ để đổi thứ tự ¦ Kéo ≡ đổi thứ tự. Thủ công: bấm Chọn lời. ¦ Drag ≡ to reorder. Manual: tap Pick lyrics.
^• Lời trễ/sớm ¦ Lời trễ/sớm: chỉnh Lệch giờ. ¦ Lyrics early/late: adjust Offset.
^• Nguồn lấy lời ¦ Nguồn: Musixmatch → LRCLIB → NetEase → YouTube Music, chấm điểm tự động. ¦ Sources: Musixmatch → LRCLIB → NetEase → YouTube Music, auto-scored.
^• Popup và từng thông báo ¦ Vuốt trái/phải để xóa. Bảng: 4 nút/trang. ¦ Swipe to delete. Panel: 4 tiles/page.
^• Thêm nhiều ảnh/GIF ¦ Thêm ảnh bằng link, từ máy, hoặc Chia sẻ. ¦ Add images by link, file or Share.
^• Trên ESP32: chạm 1 lần ¦ Chạm 1 lần = ảnh kế · chạm đôi = thoát. ¦ Tap = next · double tap = exit.
^• Điện thoại cần có Internet ¦ Cần Internet. Không hỗ trợ chữ CJK. ¦ Needs internet. CJK not supported.
^• Cần nạp firmware mới ¦ Cần firmware mới. ¦ Needs new firmware.
^• ESP32 mất ảnh AOD ¦ Mất ảnh khi tắt nguồn; app tự nạp lại. ¦ Images clear on power off; app reloads.
^Khi gặp lỗi: bấm Sao chép ¦ Khi lỗi: Sao chép rồi gửi. ¦ On error: Copy and send.
Widget ¦ Widget ¦ Widgets
Developer ¦ Developer ¦ Developer
Dev ¦ Dev ¦ Dev
Chi tiết ¦ Chi tiết ¦ Details
● Đang dùng ¦ ● Đang dùng ¦ ● In use
○ Dùng nguồn này ¦ ○ Dùng nguồn này ¦ ○ Use this
Google Maps ¦ Google Maps ¦ Google Maps
Mapbox ¦ Mapbox ¦ Mapbox
Chọn tuyến ¦ Chọn tuyến ¦ Route
Tắt ¦ Tắt ¦ Off
Bật ¦ Bật ¦ On
1p ¦ 1p ¦ 1m
2p ¦ 2p ¦ 2m
5p ¦ 5p ¦ 5m
10p ¦ 10p ¦ 10m
Trợ năng NaviMusic ¦ Trợ năng NaviMusic ¦ NaviMusic Access
Reset nhanh: nối lại ESP32 + nạp lại nhạc ¦  ¦ Quick reset: reconnecting ESP32 + reloading music
Quyền đọc thông báo ¦ Quyền đọc ¦ Alert access
Cài đặt Vị trí ¦ Cài đặt Vị trí ¦ Location settings
Đảo chiều xoay ¦ Đảo chiều ¦ Invert heading
Xoay tiếp 90° ¦ Xoay 90° ¦ Rotate 90°
Bật tính năng ¦ Bật tính năng ¦ Enable
Reset AOD: xóa ESP32, gửi lại cài đặt và ảnh ¦  ¦ Reset AOD: wiping ESP32, resending settings and images
Kéo thanh thông báo xuống → biểu tượng bút chì → kéo ô "Trợ năng NaviMusic" vào ¦  ¦ Pull down the status bar → pencil icon → drag the "NaviMusic Access" tile in
Không đọc được điểm đến. Kiểm tra token/API key hoặc nhập tên/tọa độ khác. ¦  ¦ Can't read the destination. Check the token/API key or enter another name/coordinates.
Hạn mức ảnh bản đồ / tháng ¦ Giới hạn tháng ¦ Monthly limit
Chưa cấp quyền Trợ năng: mở NaviMusic Bridge → tab Thiết lập → Trợ năng ¦  ¦ Accessibility not granted: open NaviMusic Bridge → Setup → Accessibility
^Đường xanh luôn do Mapbox tính nên cần ¦ Cần Mapbox token cho đường xanh. Lấy ở account.mapbox.com (pk.…). ¦ Mapbox computes the blue route, so a Mapbox token is always needed. Get one at account.mapbox.com (pk.…).
^Cách dò lỗi: ¦ Dò lỗi: Thử GPS → bật Vị trí chính xác → ra chỗ thoáng → Sửa GPS. ¦ Troubleshoot: Test GPS → enable precise location → go outdoors → Fix GPS.
^Tắt = chỉ dùng nhạc ¦ Tắt = chỉ nhạc, không GPS/bản đồ. ¦ Off = music only, no GPS/map.
^Chỉ Mapbox, chỉ khi chạy trên 8 km/h ¦ Chỉ Mapbox, trên 8 km/h. Tắt = Bắc ở trên. ¦ Mapbox only, above 8 km/h. Off = north up.
^Bật nếu mũi tên không chỉ theo đường ¦ Bật nếu mũi tên lệch hướng. ¦ Turn on if the arrow points the wrong way.
^Vẽ đường xanh khi bắt đầu dẫn đường ¦ Tự vẽ đường khi dẫn đường. ¦ Auto-draw the route when navigation starts.
^Widget luôn có 2 ô ¦  ¦ Always 2 cells: Enable (Accessibility) + Link (stop/start the bridge). Add AOD and/or Reset as options. The widget has no text: icons change color with state (green = good, amber = searching, red = stopped/off). Reset: tap once = quick reset, tap again within 2.5 s = reboot ESP32.\n\nTo make the Accessibility cell really toggle, grant once from a PC (USB debugging on): {ADB}\nIf not granted, tapping that cell opens Android's Accessibility settings. Android cannot blur a widget background, so the glass look is simulated.
^Bật để hiện thêm tab Dev ¦ Hiện tab Dev: nhật ký ngắn 4 cửa sổ. ¦ Shows a Dev tab: short logs in 4 windows (Setup, API, Main, Settings), with copy/share report.
^Tắt: không gửi thông báo nào sang ESP32 ¦ Tắt: không gửi thông báo. ¦ Off: no alerts are sent to ESP32.
^Tắt: không tra và không gửi lời ¦ Tắt: không tra lời. ¦ Off: no lyrics lookup or sending.
^Ít khung hình hơn cho mỗi GIF ¦ Ít khung hơn, nạp nhanh hơn. ¦ Fewer frames per GIF and stronger compression: much faster upload and less ESP32 memory, but softer images. Auto-enabled when ESP32 reports full memory. Changing this reloads the images.
4 nút chính ¦ 4 nút chính ¦ Main 4 tiles
Vuốt trái/phải ở hàng nút trên ESP32 để chuyển sang 4 nút còn lại. ¦  ¦ Swipe left/right on the tile row on ESP32 to see the other 4 tiles.
""".trimIndent()

    private val SUBS: List<Pair<String, String>> = listOf(
        "Đang chờ ESP32 sẵn sàng…" to "Waiting for the ESP32…", "Đang gửi firmware:" to "Sending firmware:", "Đã cập nhật ESP32, đang khởi động lại…" to "ESP32 updated, restarting…",
        "Lỗi kiểm tra:" to "Check failed:", "token sai hoặc hết hạn" to "token wrong or expired", "Đang tải app" to "Downloading app", "Đã tải app" to "App downloaded",
        "Tải app" to "Downloading app", "Tải firmware" to "Downloading firmware", "Đang mở màn hình cài đặt…" to "Opening the installer…", "Đã cài bản mới" to "New version installed",
        "Cài không thành công:" to "Install failed:", "ESP32 báo lỗi:" to "ESP32 error:", "ESP32 vẫn chạy bản cũ." to "The ESP32 keeps the old version.",
        "Mất kết nối khi đang gửi firmware." to "Connection lost while sending firmware.", "ESP32 không phản hồi, đã hủy cập nhật." to "ESP32 not responding, update cancelled.",
        "Firmware trên ESP32 chưa hỗ trợ cập nhật qua Bluetooth: nạp bằng dây 1 lần" to "The ESP32 firmware does not support Bluetooth updates yet: flash by cable once",
        "Không mở được Waze" to "Can't open Waze", "Waze đã dừng dẫn đường – xóa đường xanh" to "Waze stopped navigating – green line cleared",
        "Waze Mod: giới hạn" to "Waze Mod: limit", "Waze Mod: đường chưa có biển" to "Waze Mod: no sign on this road",
        "Chưa cấp quyền cho NaviMusic trong Waze Mod" to "NaviMusic not allowed in Waze Mod", "Waze Mod đã thu hồi quyền" to "Waze Mod revoked access",
        "Không thấy Waze Mod (cần V14+ và đang chạy)" to "Waze Mod not found (needs V14+, running)", "Waze Mod quá cũ (cần V14+)" to "Waze Mod too old (needs V14+)",
        "Mất kết nối Waze Mod" to "Lost Waze Mod", "Không nối được Waze Mod" to "Can't reach Waze Mod", "Chưa liên kết" to "Not linked", "Đã liên kết" to "Linked", "Đang tắt" to "Off",
        "Waze: chưa nối" to "Waze: not linked", "Waze: đã nối, đường chưa có biển" to "Waze: linked, no sign on this road",
        "Waze: đã nối, giới hạn" to "Waze: linked, limit",
        "Quyền Thiết bị ở gần" to "Nearby permission",
        "Quyền vị trí chính xác" to "Precise location",
        "Quyền vị trí" to "Location permission",
        "Quyền đăng thông báo" to "Post alerts",
        "Quyền truy cập thông báo" to "Alert access",
        "Bỏ tối ưu hóa pin" to "Battery unrestricted",
        "Dịch vụ Trợ năng" to "Accessibility service",
        "Dịch vụ" to "Service",
        "Tính năng" to "Feature",
        " · Bluetooth đang " to " · Bluetooth ",
        " · GPS đang " to " · GPS ",
        "đang bật" to "on",
        "bật ✓" to "on ✓",
        "tắt ✗" to "off ✗",
        "ĐÃ BẬT" to "ON",
        "CHƯA BẬT" to "OFF",
        "BẬT" to "ON",
        "TẮT" to "OFF",
        "Bản đồ: " to "Map: ",
        "Nhạc: " to "Music: ",
        "Ảnh bìa: " to "Cover: ",
        "Đường đi: " to "Route: ",
        " · xoay " to " · rot ",
        "đang hiện Bản đồ (SD)" to "showing Map (SD)",
        "đang hiện Bản đồ" to "showing Map",
        "đang hiện Nhạc" to "showing Music",
        "Đang cho phép " to "Allowed: ",
        " ứng dụng" to " apps",
        " bài" to " songs",
        "Đã dùng tháng này: " to "This month: ",
        " ảnh (tính trên điện thoại này)" to " images (this phone)",
        "Đã kết nối" to "Connected",
        "Chưa nối ESP32" to "Not linked",
        "Mất kết nối" to "Disconnected",
        "Đang tìm" to "Searching",
        "Đang chạy" to "Running",
        "Chưa chạy" to "Idle",
        "Đã dừng" to "Stopped",
        "Đã gửi" to "Sent",
        "Đã chọn điểm đến" to "Destination set",
        "Đã chọn" to "Selected",
        "Đã đến" to "Arrived",
        "Đã xóa" to "Cleared",
        "Đang tra" to "Searching",
        "Đang gửi" to "Sending",
        "Đang tải" to "Loading",
        "Đang đọc" to "Reading",
        "Đang nạp" to "Loading",
        "Đang tìm lời" to "Finding lyrics",
        "Không có lời có thời gian cho bài này" to "No synced lyrics for this song",
        "Chưa có bài đang phát" to "Nothing playing",
        "Chế độ thủ công" to "Manual mode",
        "Lấy từ cache" to "From cache",
        "chọn tay" to "manual",
        "khớp" to "match",
        "dòng" to "lines",
        "Token Musixmatch: ✓ đã nạp tự động" to "Musixmatch token: ✓ auto-loaded",
        "Token Musixmatch: chưa nạp" to "Musixmatch token: none",
        "phút trước" to "min ago",
        "Cache: " to "Cache: ",
        "Lỗi" to "Error",
        "lỗi" to "error",
        "không khớp" to "mismatch",
        "im lặng" to "silent",
        " · pin " to " · batt ",
        "Nguồn: USB-C (không thấy pin)" to "Power: USB-C (no battery)",
        "Nguồn: USB-C + pin · đang sạc" to "Power: USB-C + battery · charging",
        "Nguồn: USB-C + pin · đã đầy" to "Power: USB-C + battery · full",
        "Nguồn: pin" to "Power: battery",
        " (nối máy tính)" to " (computer)",
        " · ngủ" to " · asleep",
        "Wi-Fi nhà: " to "Home Wi-Fi: ",
        "mọi nơi (chỉ cần cắm USB-C)" to "anywhere (USB-C only)",
        "Pin yếu" to "Low battery",
        "Đang sạc (cắm USB-C)" to "Charging (USB-C)",
        "Chưa thấy pin ở cổng pin" to "No battery on the port",
        " mV ở chân ADC" to " mV on ADC",
        " · hệ số " to " · factor ",
        "Hệ số chia áp " to "Divider factor ",
        "Đang đo mức tiêu thụ… (cần vài phút khi pin đang giảm)" to "Measuring consumption… (needs a few minutes while draining)",
        "Thời điểm: " to "Time: ",
        "Trạng thái: " to "Status: ",
        "Điểm đến thấy: " to "Destination: ",
        "Màn hình đọc được: " to "Screen text: ",
        "Chọn tuyến: " to "Route: ",
        "Đang bật" to "On",
        "Đang tắt" to "Off",
        "chưa nối" to "not linked",
        "ESP32 đo " to "ESP32 reads ",
        "ESP32 giữ " to "ESP32 holds ",
        " khung" to " frames",
        "(chưa có ảnh/GIF nào – ESP32 sẽ chỉ hiện đồng hồ)" to "(no images – clock only)",
        "Đã xóa điểm đến" to "Destination cleared",
        "Đến \"" to "To \"",
        "Chưa chọn" to "None",
        "Chưa cấp" to "Not granted",
        "Thiếu quyền" to "No permission",
        "Không thêm tự động được" to "Can't add automatically",
        "Không đọc được danh sách ứng dụng" to "Can't read app list",
        "Không đọc được điểm đến" to "Can't read destination",
        "Đang gửi bản đồ, dẫn đường & nhạc tới ESP32" to "Sending map, navigation & music to ESP32",
        "Thiếu quyền, hãy cấp quyền ở tab Thiết lập rồi thử lại" to "Missing permission — grant it in Setup and retry",
        "Đang khởi động…" to "Starting…",
        "Thiếu quyền vị trí – cấp quyền \"Vị trí chính xác\" cho app" to "No location permission — grant \"Precise location\"",
        "Vị trí điện thoại đang TẮT – hãy bật GPS (Vị trí) trong Cài đặt" to "Phone location is OFF — turn on GPS in Settings",
        "Đã khởi động lại GPS (" to "GPS restarted (",
        "chưa có nguồn nào" to "no source yet",
        "Đang gửi tọa độ THỬ (Hà Nội) 60 giây – icon GPS trên ESP32 phải xanh" to "Sending TEST coordinates (Hanoi) for 60 s — the GPS icon on ESP32 should turn green",
        "Bản đồ đang tắt → không dùng GPS" to "Map is off → GPS not used",
        "Đang chờ vị trí… (nguồn: " to "Waiting for location… (source: ",
        "). Ra chỗ thoáng hoặc bấm \"Sửa GPS\". Chưa có tọa độ nên chưa gửi gì cho ESP32." to "). Go outdoors or tap \"Fix GPS\". No coordinates yet, so nothing was sent to ESP32.",
        "Có vị trí (" to "Location found (",
        ") nhưng chưa kết nối ESP32 nên chưa gửi" to ") but ESP32 is not connected, nothing sent",
        "Vị trí cũ " to "Stale location ",
        ") – GPS mất tín hiệu, đang gửi lại tọa độ cuối" to ") — GPS signal lost, resending last coordinates",
        " • đã gửi " to " • sent ",
        "(lần " to "(try ",
        " lần" to " time(s)",
        "Lỗi nội bộ: " to "Internal error: ",
        "Tiêu thụ ≈ " to "Draw ≈ ",
        " mA · còn khoảng " to " mA · about ",
        " giờ " to " h ",
        " phút" to " min",
        "Chưa nối ESP32 (hoặc firmware cũ chưa có thông báo)" to "ESP32 not linked (or old firmware without alerts)",
        "Đã xóa danh sách thông báo trên ESP32" to "Alert list cleared on ESP32",
        "Đã gửi thông báo thử – vuốt xuống từ mép trên màn hình ESP32" to "Test alert sent — swipe down from the top edge of the ESP32 screen",
        " – đã thử tự sửa 2 lần không được. Hãy bớt ảnh/GIF hoặc bấm \"Reset AOD\"" to " — auto-fix failed twice. Remove some images/GIFs or tap \"Reset AOD\"",
        " – tự giải phóng bộ nhớ và nạp lại nhẹ (lần " to " — freeing memory and reloading in light mode (try ",
        "Đã giải phóng bộ nhớ ESP32, đang nạp lại…" to "ESP32 memory freed, reloading…",
        "Đã reset AOD – gửi lại cài đặt và ảnh…" to "AOD reset — resending settings and images…",
        "ESP32 không xác nhận khung hình AOD" to "ESP32 did not confirm the AOD frame",
        "Đang dẫn đường – chờ xong mới nạp ảnh AOD" to "Navigating — AOD images load afterwards",
        "Đang chuẩn bị ảnh AOD…" to "Preparing AOD images…",
        "Lỗi dựng ảnh AOD" to "AOD image build error",
        " (bỏ qua " to " (skipped ",
        " mục: vượt bộ nhớ ESP32 hoặc ảnh lỗi)" to " items: over ESP32 memory or bad image)",
        "Đã xóa ảnh AOD trên ESP32" to "AOD images cleared on ESP32",
        "✓ Đã nạp " to "✓ Loaded ",
        " khung hình AOD lên ESP32" to " AOD frames to ESP32",
        "Khung AOD lỗi khi truyền, gửi lại…" to "AOD frame error in transfer, resending…",
        "ESP32 từ chối khung AOD (đầy bộ nhớ?)" to "ESP32 rejected the AOD frame (memory full?)",
        "Đang kết nối ESP32…" to "Connecting to ESP32…",
        "Quét BLE lỗi (" to "BLE scan error (",
        "), thử lại…" to "), retrying…",
        "Hãy bật Bluetooth" to "Turn on Bluetooth",
        "Lỗi quét: " to "Scan error: ",
        "Mất kết nối, đang tìm lại…" to "Disconnected, searching again…",
        "Khám phá dịch vụ lỗi (" to "Service discovery error (",
        "), kết nối lại…" to "), reconnecting…",
        "Không thấy dịch vụ NaviMusic trên ESP32" to "NaviMusic service not found on ESP32",
        "Không bật được thông báo từ ESP32 – kết nối lại…" to "Couldn't enable ESP32 notifications — reconnecting…",
        " – firmware ESP32 cũ, không có kênh ảnh" to " — old ESP32 firmware, no image channel",
        "ESP32 không xác nhận ảnh bản đồ sau 3 lần gửi – sẽ tải lại" to "ESP32 didn't confirm the map image after 3 sends — will reload",
        "ESP32 không xác nhận ảnh bìa sau 3 lần gửi – sẽ thử lại" to "ESP32 didn't confirm the cover image after 3 sends — will retry",
        " · gửi BLE " to " · BLE send ",
        " · tháng này " to " · this month ",
        " ảnh bìa" to " cover",
        "ảnh bìa " to "cover ",
        " ảnh bản đồ" to " map image",
        "Ảnh bản đồ bị lỗi khi truyền, gửi lại (lần " to "Map image error in transfer, resending (try ",
        "Ảnh bìa bị lỗi khi truyền, gửi lại (lần " to "Cover image error in transfer, resending (try ",
        "Chưa thấy ESP32 xác nhận ảnh bản đồ, gửi lại (lần " to "ESP32 hasn't confirmed the map image, resending (try ",
        "Chưa thấy ESP32 xác nhận ảnh bìa, gửi lại (lần " to "ESP32 hasn't confirmed the cover image, resending (try ",
        "Chờ GPS để tính đường…" to "Waiting for GPS to plan the route…",
        "(cập nhật " to "(updated ",
        "Lỗi tính đường: " to "Route error: ",
        "Đang tính đường tới \"" to "Planning route to \"",
        "Google Maps đã dừng dẫn đường – xóa đường tự nhận" to "Google Maps stopped navigation — cleared auto route",
        "Đã đến nơi 🎉" to "Arrived 🎉",
        "Điểm đến tự nhận \"" to "Auto destination \"",
        "\" không khớp Google Maps (đường của tôi còn " to "\" doesn't match Google Maps (my route has ",
        " km, Google báo " to " km left, Google says ",
        " km) – bỏ qua" to " km) — ignored",
        "Đồng bộ tuyến theo Google Maps (đường tôi còn " to "Syncing route with Google Maps (mine has ",
        " km, Google " to " km left, Google ",
        " km)…" to " km)…",
        "Chỗ rẽ kế tiếp không khớp Google Maps (tôi: " to "Next turn doesn't match Google Maps (me: ",
        " m, Google: " to " m, Google: ",
        " m) – chọn lại tuyến…" to " m) — re-picking route…",
        "Đi khác đường (cách tuyến " to "Off route (",
        " m) – đang tính lại lần " to " m away) — recalculating, try ",
        "Chờ ESP32 báo hướng màn hình…" to "Waiting for ESP32 screen orientation…",
        "Đã tắt bản đồ – chỉ dùng nhạc" to "Map off — music only",
        "Đã tắt gửi ảnh bản đồ" to "Map image sending off",
        "ESP32 đang ở màn hình nhạc – chưa cần bản đồ" to "ESP32 is on the music screen — no map needed",
        "ESP32 dùng bản đồ thẻ SD – không cần gửi ảnh" to "ESP32 uses the SD card map — no image needed",
        "Chờ GPS…" to "Waiting for GPS…",
        "Đã đạt hạn mức " to "Limit reached: ",
        " ảnh/tháng – dừng tải" to " images/month — fetching stopped",
        "Đang tải ảnh bản đồ (" to "Loading map image (",
        "Lỗi tải ảnh: " to "Image load error: ",
        " KB · tải " to " KB · fetch ",
        " · toàn tuyến" to " · full route",
        " · có đường" to " · with route",
        "Đang gửi ảnh bìa (" to "Sending cover (",
        " KB) · nguồn: " to " KB) · source: ",
        " KB · nguồn: " to " KB · source: ",
        "Chưa có ảnh bìa (lần thử " to "No cover yet (try ",
        "Tự nhận điểm đến từ Google Maps: \"" to "Auto destination from Google Maps: \"",
        "Không xác định được \"" to "Couldn't resolve \"",
        "\" (hoặc không khớp quãng đường Google Maps)" to "\" (or distance doesn't match Google Maps)",
        "ESP32 thiếu mô tả thông báo – kết nối lại…" to "ESP32 missing notification descriptor — reconnecting…",
        "Kết nối ESP32 quá lâu – thử lại…" to "ESP32 connection took too long — retrying…",
        "ESP32 im lặng > 20 giây – kết nối lại (lần " to "ESP32 silent > 20 s — reconnecting (try ",
        "ESP32 không gửi thông báo (firmware cũ?) – ngừng tự kết nối lại" to "ESP32 sends no notifications (old firmware?) — auto-reconnect stopped",
        "Đã gửi lệnh khởi động lại ESP32…" to "Reboot command sent to ESP32…",
        "Chưa kết nối ESP32 – không gửi được lệnh khởi động lại" to "ESP32 not connected — can't send reboot",
        "Đã reset – đang kết nối lại…" to "Reset done — reconnecting…",
        "Chưa cấp quyền \"Đọc thông báo\" → tab Thiết lập (sau khi cài APK mới phải cấp lại)" to "\"Read alerts\" not granted → Setup tab (re-grant after installing a new APK)",
        "Lỗi đọc nhạc: " to "Music read error: ",
        "Đã nạp lại – đang lấy ảnh bìa…" to "Reloaded — fetching cover…",
        "Có phiên nhạc (" to "Music session (",
        ") nhưng chưa có tên bài – hãy phát 1 bài" to ") but no title yet — play a song",
        "Chưa thấy trình phát nhạc nào đang chạy – hãy phát 1 bài" to "No music player running — play a song",
        "Bài mới – đang lấy ảnh bìa…" to "New song — fetching cover…",
        "Chế độ thủ công: bấm \"Chọn lời thủ công\" để tra lời bài này" to "Manual mode: tap \"Pick lyrics\" to look up this song",
        "Đang tìm lời: " to "Finding lyrics: ",
        "Lỗi tra lời: " to "Lyrics error: ",
        "Không có lời có thời gian cho bài này (ESP32 sẽ không hiện tab Lyrics)" to "No synced lyrics for this song (ESP32 won't show the Lyrics chip)",
        "Đã xóa cache lời (" to "Lyrics cache cleared (",
        " mục)" to " items)",
        "Đã tắt tính năng lời bài hát" to "Lyrics turned off",
        "Chưa có tên bài" to "No title yet",
        "Đang tra tất cả nguồn cho: " to "Searching all sources for: ",
        "Không nguồn nào có lời có thời gian cho bài này" to "No source has synced lyrics for this song",
        " nguồn – chọn 1 nguồn" to " sources — pick one",
        "Có " to "Found ",
        "ESP32 yêu cầu nạp lại nhạc…" to "ESP32 requested a music reload…",
        "(chưa thấy thông báo dẫn đường của Google Maps)" to "(no Google Maps navigation notification seen)",
        "Chưa chọn điểm đến" to "No destination",
        "BẢN ĐỒ" to "MAP",
        "NHẠC" to "MUSIC",
        "ẢNH BÌA" to "COVER",
        "ĐƯỜNG ĐI" to "ROUTE",
        "THÔNG BÁO" to "ALERT",
        "KẾT NỐI" to "LINK",
        "TRỢ NĂNG" to "ACCESS",
        "thông báo trình phát" to "player notification",
        "ảnh trong thông báo là của bài khác, chờ cập nhật" to "notification art is for another song, waiting",
        "không có ảnh bìa" to "no cover art",
        "(chưa đọc được màn hình Google Maps)" to "(couldn't read the Google Maps screen)",
        "(chưa)" to "(none)",
        "nhãn" to "label",
        "màn hình chỉ đường" to "directions screen",
        "bảng địa điểm" to "place sheet",
        "không có lời" to "no lyrics",
        "Đã tra trước đó: " to "Checked before: ",
        ": có lời, khớp " to ": has lyrics, match ",
        "lỗi mạng" to "network error",
        "không có phản hồi" to "no response",
        "Musixmatch từ chối cấp token (mã " to "Musixmatch refused the token (code ",
        " – lần làm mới gần nhất lỗi: " to " — last refresh failed: ",
        "Chưa nhập Google API key" to "Google API key not set",
        "Chưa nhập Mapbox token" to "Mapbox token not set",
        "Lỗi không rõ" to "Unknown error",
        " (bị từ chối: kiểm tra quyền/billing)" to " (denied: check permissions/billing)",
        " (URL quá dài)" to " (URL too long)",
        "Không giải mã được ảnh bản đồ" to "Couldn't decode the map image",
        "Lỗi mạng: " to "Network error: ",
        "Dịch vụ Trợ năng đã bật" to "Accessibility service on",
        "Dịch vụ Trợ năng đã tắt" to "Accessibility service off",
        "Lỗi đọc thông báo: " to "Alert read error: ",
        "CHƯA CẤP QUYỀN" to "NOT GRANTED",
        "Không đổi được dịch vụ Trợ năng: " to "Can't change accessibility service: ",
        " dịch vụ Trợ năng" to " accessibility service",
        "Trợ năng: " to "Accessibility: ",
        "Bật/tắt nhanh: " to "Quick toggle: ",
        "Trợ năng BẬT" to "Accessibility ON",
        "Trợ năng TẮT" to "Accessibility OFF",
        "Cấp quyền" to "Grant",
        "Chạm lại = TOÀN BỘ" to "Tap again = FULL",
        "reset TOÀN BỘ" to "FULL reset",
        "Chưa nối ESP32 – hãy bắt đầu cầu nối trước" to "ESP32 not linked — start the bridge first",
        "Dịch vụ đang dừng – bấm nút giữa để bắt đầu" to "Service stopped — tap the middle button to start",
        "Reset toàn bộ: khởi động lại ESP32" to "Full reset: rebooting ESP32",
        "Reset nhanh – chạm lại trong 2,5 giây để reset toàn bộ" to "Quick reset — tap again within 2.5 s for a full reset",
        "Quyền đọc" to "Read access",
        "Chưa có điểm đến" to "No destination yet",
        "Cần Mapbox token để tính đường xanh (Google Static Maps chỉ dùng cho ảnh nền)" to "A Mapbox token is needed for the blue route (Google Static Maps is only for the background)",
        "Chưa có vị trí GPS hợp lệ để tính đường (đợi icon GPS xanh)" to "No valid GPS fix yet (wait for the green GPS icon)",
        "Toạ độ điểm đến không hợp lệ – hãy chọn lại điểm đến" to "Invalid destination coordinates — pick the destination again",
        " (đích xa " to " (far destination ",
        " km – hiện đoạn đầu ~" to " km — showing the first ~",
        "Mapbox từ chối: đích quá xa / không có đường đi (HTTP 422)" to "Mapbox refused: destination too far / no route (HTTP 422)",
        "Không tìm thấy đường đi (" to "No route found (",
        " rẽ@" to " turn@",
        " sai-hướng" to " wrong-way",
        " khớp-tên" to " name-match",
        "Google Maps: còn " to "Google Maps: ",
        ", rẽ " to ", turn ",
        "→ chọn #" to "→ picked #",
        "Đường đi rỗng" to "Empty route",
        "Điểm đến đã đổi, bỏ kết quả cũ" to "Destination changed, old result dropped",
        "Tọa độ " to "Coordinates ",
        "Điểm đã chia sẻ" to "Shared place",
        "Không phải ảnh/GIF hợp lệ" to "Not a valid image/GIF",
        "Không đọc được ảnh" to "Can't read the image",
        "Đã thêm " to "Added ",
        "Không mở được tệp" to "Can't open the file",
        "Không thấy đường link trong nội dung" to "No link found in the content",
        "Tệp quá lớn (> 15 MB)" to "File too large (> 15 MB)",
        " khi tải " to " while loading ",
        "Không lấy được ảnh/GIF từ link này" to "Couldn't get an image/GIF from this link",
        "Ứng dụng khởi động" to "App started",
        "Đang chạy: " to "Running: ",
        "° · màn hình " to "° · screen ",
        "Nguồn bản đồ: " to "Map source: ",
        " · ảnh tháng này: " to " · images this month: ",
        "Quyền: BT=" to "Permissions: BT=",
        " vịtrí=" to " loc=",
        " thôngbáo=" to " notif=",
        " đọcTB=" to " listener=",
        " trợnăng=" to " a11y=",
        "Dịch vụ: " to "Service: ",
        "đang chạy" to "running",
        " · quy tắc: " to " · rule: ",
        "(không có)" to "(none)",
        "ảnh tháng: " to "images/month: ",
        "có ✓" to "yes ✓",
        "CHƯA ✗" to "NO ✗",
        " · GPS điện thoại: " to " · phone GPS: ",
        "Đã thấy điểm đến: " to "Seen destination: ",
        "Chip SYNC trên ESP32 = nạp lại nhạc" to "SYNC chip on ESP32 = reload music",
        " ảnh/GIF…" to " images/GIFs…",
        " ứng dụng được phép" to " allowed apps",
        " mã" to " code",
        "Tọa độ" to "Coordinates",
        "Đã nối ESP32" to "Connected to ESP32",
        " ảnh" to " images"
    ).sortedByDescending { it.first.length }

    init {
        for (line in TABLE.lines()) {
            if (line.isBlank()) continue
            val p = line.split(SEP)
            if (p.size < 3) continue
            val key = p[0]; val vi = p[1]; val e = p[2]
            if (key.startsWith("^")) pfx.add(Triple(key.substring(1), vi.replace("\\n", "\n"), e.replace("\\n", "\n")))
            else exact[key] = Pair(vi.replace("\\n", "\n"), e.replace("\\n", "\n"))
        }
        pfx.sortByDescending { it.first.length }
    }
}
