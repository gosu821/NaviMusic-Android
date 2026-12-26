# NaviMusic YTM (Android)

App nghe nhạc YouTube Music cho Android, viết bằng Rust: lõi là [ytm-rs](https://github.com/grapedjuice/ytm-rs) (giao diện egui, tự giải luồng nhạc, phát nhạc, lời bài hát), thêm một lớp Kotlin mỏng cho những việc chỉ Android làm được. Chạy song song với NaviMusic Bridge.

## Tính năng
- Giao diện Android gốc (Jetpack Compose) kiểu YT Music: tab Trang chủ, Khám phá, Thư viện, ESP32; tìm kiếm có gợi ý; trang album, danh sách phát, nghệ sĩ.
- Lõi phát nhạc là ytm-rs (Rust): lấy dữ liệu YouTube Music, phát nhạc, lời bài hát; chạy riêng, không phụ thuộc cửa sổ app, nên ra vào app nhạc vẫn chạy, không giật, không crash.
- Trình phát kéo lên bố cục như YT Music (ảnh bìa, tab Tiếp theo, Lời bài hát), vẽ như ytm-rs: ảnh bìa mờ phủ nền, chữ Inter.
- Lời bài hát như ytm-rs: sáng dần từng chữ theo nhạc, chữ phát sáng rồi tắt, chữ nhích lên, dòng đang hát to hơn, cuộn mượt; khoảng nhạc dạo hiện ba chấm; chạm dòng để tua, kéo tay thì dừng tự cuộn 25 giây.
- Luôn nền tối chữ trắng, kể cả khi điện thoại để giao diện sáng.
- Hết hàng chờ thì tự phát bài tương tự (tắt được trong Cài đặt).
- Đăng nhập Google bằng trang đăng nhập của Google trong app; cookie chỉ lưu trên điện thoại.
- Đăng nhập Google cho NaviMusic TV (Samsung TV): Cài đặt > NaviMusic TV, nhập mã trên TV, đăng nhập trên trang của Google; phiên được mã hóa bằng mã đó, gửi thẳng sang TV qua Wi-Fi, không lưu trên điện thoại.
- Phát nền: thông báo phát nhạc, nút trên màn hình khóa và tai nghe (MediaSession).
- Tab ESP32: trạng thái kết nối, pin, firmware; mở bảng điều khiển đủ tính năng của NaviMusic Bridge (BLE, bản đồ/dẫn đường, thông báo, cuộc gọi, AOD, widget, cập nhật firmware). Bài đang phát tự hiện lên ESP32.
- Cập nhật OTA ngay trong app (Cài đặt > Cập nhật): kiểm tra mỗi giờ, báo khi có bản mới, Tải và cài qua trình cài đặt của Android; token GitHub chỉ đọc lưu trên điện thoại.
- Bản thử: nhật ký app chép ra Download/NaviMusicYTM để đọc lỗi qua USB; lần chạy trước bị lỗi thì app hiện nội dung lỗi.
- Chỉ nghe trực tuyến (không tải nhạc).

## Build
GitHub Actions (`.github/workflows/android.yml`): `android/prepare_cargo.py` đổi Cargo.toml cho Android, `cargo ndk` build `libnavimusic.so` (arm64-v8a), Gradle đóng gói APK và phát hành Release `v<versionName>` (`android/version.properties`). Khóa ký nằm trong GitHub Secrets, không có trong repo.

Phần thêm cho Android: `android/` (Kotlin, Gradle, stub crate), `src/android.rs`, `src/android/`, `vendor/souvlaki/src/platform/android/`.

## Bản mới nhất
<!-- CHANGELOG:START -->
- **v0.3.1** (2026-12-19): lời bài hát như ytm-rs, sửa chữ đen khi đt để giao diện sáng
<!-- CHANGELOG:END -->

## Giấy phép
GPL-3.0, theo ytm-rs. README gốc của ytm-rs: `docs/ytm-rs-README.md`.
