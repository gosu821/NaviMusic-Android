# NaviMusic YTM (Android)

App nghe nhạc YouTube Music cho Android, viết bằng Rust: lõi là [ytm-rs](https://github.com/grapedjuice/ytm-rs) (giao diện egui, tự giải luồng nhạc, phát nhạc, lời bài hát), thêm một lớp Kotlin mỏng cho những việc chỉ Android làm được. Chạy song song với NaviMusic Bridge.

## Tính năng
- Giao diện, tìm kiếm, phát nhạc, hàng chờ, lời bài hát như ytm-rs (code ytm-rs giữ nguyên, chỉ thêm phần Android).
- Đăng nhập Google bằng trang đăng nhập của Google trong app; cookie chỉ lưu trên điện thoại.
- Phát nền: thông báo phát nhạc, nút trên màn hình khóa và tai nghe (MediaSession).
- NaviMusic Bridge đọc được bài đang phát qua MediaSession, nên ESP32 hiện được bài hát.
- Nút Back đưa app xuống nền, nhạc vẫn chạy.
- Giao diện tránh thanh trạng thái, thanh điều hướng và bàn phím.
- Gõ tiếng Việt (Telex/VNI) và các bộ gõ ghép chữ trong ô tìm kiếm, ô nhập.
- Lần đầu mở trên đt: thanh bên thu gọn, thu nhỏ 85% cho vừa màn dọc (đổi ở Cài đặt > Zoom).
- Bản thử: nhật ký app chép ra Download/NaviMusicYTM để đọc lỗi qua USB.
- Lần chạy trước bị lỗi: app hiện nội dung lỗi khi mở lại.
- Cập nhật OTA ngay trong app (Cài đặt > Cập nhật): kiểm tra mỗi giờ, báo khi có bản mới, Tải và cài qua trình cài đặt của Android; token GitHub chỉ đọc lưu trên điện thoại.
- Chỉ nghe trực tuyến (không tải nhạc).
- Mục "NaviMusic" ở thanh bên: đủ tính năng của NaviMusic Bridge (ESP32 qua BLE, bản đồ/dẫn đường, chuyển thông báo, cuộc gọi, AOD, widget, ô cài đặt nhanh, cập nhật app và firmware).

## Build
GitHub Actions (`.github/workflows/android.yml`): `android/prepare_cargo.py` đổi Cargo.toml cho Android, `cargo ndk` build `libnavimusic.so` (arm64-v8a), Gradle đóng gói APK và phát hành Release `v<versionName>` (`android/version.properties`). Khóa ký nằm trong GitHub Secrets, không có trong repo.

Phần thêm cho Android: `android/` (Kotlin, Gradle, stub crate), `src/android.rs`, `src/android/`, `vendor/souvlaki/src/platform/android/`.

## Bản mới nhất
<!-- CHANGELOG:START -->
- **v0.2.4** (2026-12-18): cập nhật OTA ngay trong app (Cài đặt > Cập nhật)
<!-- CHANGELOG:END -->

## Giấy phép
GPL-3.0, theo ytm-rs. README gốc của ytm-rs: `docs/ytm-rs-README.md`.
