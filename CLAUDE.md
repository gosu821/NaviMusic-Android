## Approach
- Read existing files before writing. Don't re-read unless changed.
- Thorough in reasoning, concise in output.
- Skip files over 100KB unless required.
- No sycophantic openers or closing fluff.
- No emojis or em-dashes.
- Do not guess APIs, versions, flags, commit SHAs, or package names. Verify by reading code or docs before asserting.

## README
- Khi thêm hoặc đổi tính năng: cập nhật mục "Tính năng" trong README.md cùng commit đó.
- Commit phát hành ghi dạng `vX.Y.Z: mô tả ngắn` để workflow `readme.yml` tự ghi vào mục "Bản mới nhất". Không sửa tay khối giữa `<!-- CHANGELOG:START -->` và `<!-- CHANGELOG:END -->`.
- App Android: lõi Rust là ytm-rs giữ nguyên (chỉ thêm cfg Android), lớp Kotlin ở `android/app`. Phiên bản nằm ở `android/version.properties`; CI tạo Release `v<versionName>` kèm `NaviMusicYTM.apk`.
- Build Android chỉ chạy trên GitHub Actions (`.github/workflows/android.yml`). Khóa ký chỉ ở GitHub Secrets.
