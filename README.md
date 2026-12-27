# Glass Tiles

Android launcher (9.0+) theo phong cách Windows Phone, với các ô vuông trong và mờ như kính.

- **Start**: ô nhỏ / vừa / rộng, cuộn dọc. Nhấn giữ một ô để kéo, đổi cỡ, bỏ ghim.
- **Nút Start** ở cạnh dưới: chạm để mở menu nổi kiểu Windows 11 (hoặc danh sách toàn màn hình, chọn trong Cài đặt) hay về Start, nhấn giữ để mở menu. Tắt được trong Cài đặt.
- **Nước chảy**: nút giọt nước cạnh nút Start đổ nước qua các khe giữa các ô; nghiêng máy thì nước chảy lệch theo. Các ô mềm, lõm và rung khi nước chạm vào. Cuối đợt, một cơn lũ cuốn các biểu tượng đi rồi chúng hiện lại. Chỉnh tốc độ, độ méo và cơn lũ trong Cài đặt.
- **Danh sách ứng dụng**: vuốt sang trái; tìm không cần dấu; chạm chữ cái hoặc kéo dọc thanh chữ ở mép phải để cuộn nhanh; có thể đổi sang dạng lưới trong Cài đặt.
- **Ô động**: số thông báo và nội dung mới nhất (chỉ có ở bản `live`, xem bên dưới; nội dung không rời máy).
- **Nhóm tự động**: các ô chia theo loại ứng dụng dưới tiêu đề lớn, theo danh sách từ khóa các ứng dụng phổ biến ở Việt Nam (`Groups.kt`), sửa được trong Cài đặt. Nhấn giữ tiêu đề để dời cả nhóm; chạm tiêu đề để đổi tên, chọn ứng dụng, thêm hoặc xóa nhóm.
- **Thư mục**: thả một ô vào giữa ô khác để gộp; chạm để mở tại chỗ; chạm tên để đổi.
- **Lối tắt**: nhấn giữ ứng dụng trong danh sách, bấm + để ghim lối tắt thành ô (cần là launcher mặc định).
- **Cử chỉ**: vuốt xuống trên Start để tìm kiếm; chạm đúp chỗ trống để khóa màn hình (chỉ bản `live`, cần quyền Trợ năng).
- **Ô tích hợp**: đồng hồ, lịch, thời tiết, ảnh, nhạc (chỉ bản `live`) và widget Android. Nhấn giữ chỗ trống trên Start → *Thêm ô…*
- **Màu**: màu nhấn chung, tự lấy theo hình nền, hoặc riêng cho từng ô (nút ⋯ khi sửa ô).
- **Ẩn ứng dụng** khỏi danh sách; hiện lại trong Cài đặt.
- **Tìm kiếm**: ứng dụng, lối tắt trong ứng dụng, phép tính (`12*3`, `200+10%`), Google, YouTube, bản đồ, Play Store.
- **Ứng dụng hay dùng** ở đầu danh sách; số liệu chỉ lưu trong máy.
- **Công tắc nhanh**: đèn pin bật tắt ngay trên ô; Wi-Fi, Bluetooth, âm lượng hiện trạng thái và mở bảng chỉnh của máy.
- **Đếm ngược** theo ngày dương hoặc âm lịch; ngày âm trên ô đồng hồ và ô lịch.
- **Hoàn tác** trong vài giây sau khi sửa ô.
- **Cử chỉ cạnh màn hình** (chỉ bản `live`, cần quyền Trợ năng): vuốt lên để về Start, vuốt lên rồi giữ để xem ứng dụng gần đây, vuốt từ hai bên để quay lại. Dành cho máy tắt cử chỉ hệ thống khi dùng launcher khác, như Xiaomi HyperOS.
- **Sao lưu**: lưu và khôi phục bố cục, cài đặt, ảnh nền bằng một file JSON.
- **Cài đặt**: nhấn giữ chỗ trống trên Start, hoặc nút ⋯ ở danh sách ứng dụng.

## Quyền

- Mạng: chỉ để lấy thời tiết từ [Open-Meteo](https://open-meteo.com/) (CC BY 4.0). Chỉ gửi tên thành phố bạn tìm và tọa độ thành phố bạn chọn.
- Trạng thái Wi-Fi, Bluetooth: chỉ để hiện bật/tắt trên ô công tắc.
- Lịch: chỉ hỏi khi thêm ô lịch.

## Build

`./gradlew assembleRelease` → `app/build/outputs/apk/`

- `standard`: bản cài thường, không đọc thông báo và không dùng Trợ năng.
- `live`: thêm ô động và chạm đúp để khóa. Play Protect chặn cài trực tiếp các app có hai quyền này, nên phải cài qua máy tính: `adb install -r GlassTiles-live-adb.apk`.

GitHub Actions cũng build mỗi lần push: tab **Actions** → lần chạy mới nhất → **Artifacts** → `GlassTiles-apk`.

`app/sideload.keystore` là khóa công khai chỉ để tự cài (giống debug keystore). Hãy thay khóa riêng trước khi phát hành.
