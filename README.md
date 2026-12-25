# Glass Tiles

Android launcher (9.0+) theo phong cách Windows Phone, với các ô vuông trong và mờ như kính.

- **Start**: ô nhỏ / vừa / rộng, cuộn dọc. Nhấn giữ một ô để kéo, đổi cỡ, bỏ ghim.
- **Danh sách ứng dụng**: vuốt sang trái; tìm không cần dấu; chạm chữ cái để nhảy nhanh.
- **Ô động**: số thông báo và nội dung mới nhất (chỉ có ở bản `live`, xem bên dưới; dữ liệu không rời máy).
- **Cài đặt**: nhấn giữ chỗ trống trên Start, hoặc nút ⋯ ở danh sách ứng dụng.

## Build

`./gradlew assembleRelease` → `app/build/outputs/apk/`

- `standard`: bản cài thường, không đọc thông báo.
- `live`: có ô động. Play Protect chặn cài trực tiếp các app đọc thông báo, nên phải cài qua máy tính: `adb install -r GlassTiles-live-adb.apk`.

GitHub Actions cũng build mỗi lần push: tab **Actions** → lần chạy mới nhất → **Artifacts** → `GlassTiles-apk`.

`app/sideload.keystore` là khóa công khai chỉ để tự cài (giống debug keystore). Hãy thay khóa riêng trước khi phát hành.
