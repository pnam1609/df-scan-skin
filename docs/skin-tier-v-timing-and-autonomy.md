# Tier V timing và khả năng chạy không cần cáp

Ngày 09/11/2026. Chỉ kiểm tra source, sửa code và biên dịch Kotlin; không cài APK, truy cập thiết bị, chạy scan, gửi Telegram hay bật lịch skin/đúc trong lượt xử lý này.

## Lỗi do người dùng chuyển tiếp

Run `1794175933075` được báo dừng ở Collection với `collectionTierVApplied=false`, chưa mở listing. Không có bộ ảnh/log của run này trong thư mục bằng chứng local đã kiểm tra, nên chưa kết luận nguyên nhân duy nhất.

Source trước sửa có điểm timing yếu: `tap()` chỉ báo gesture được chấp nhận, không đợi callback hoàn tất. Sau mỗi checkbox cần đổi, code ngủ 250ms rồi chỉ xác nhận bằng một ảnh cuối. Nếu ảnh chưa phản ánh trạng thái mới thì flow có thể báo fail dù tọa độ đúng.

Tuy nhiên, hàm trước sửa không tự tap V lần hai: vòng lặp đi qua bốn tọa độ khác nhau và mỗi tọa độ tối đa một lần. Nhận định “verify sớm rồi tap lại làm tắt V” chưa được source chứng minh. Lần tap tay được mô tả sau lỗi là thao tác riêng.

Lượt trước thành công không chứng minh timing này luôn đủ. V có thể được giữ sẵn là selected, khi đó không có tap V; hoặc frame cập nhật kịp trên lượt đó. Không có dữ liệu trước tap của cả hai lượt để khẳng định chúng có cùng trạng thái đầu. Ảnh `automatic_collection_tier_v.png` và summary của run `1794172679611` chứng minh trạng thái cuối đã đúng trong lượt cũ, không chứng minh mọi nhánh thay checkbox đều ổn.

## Sửa source

`FlowEngine.kt`:

- Thêm `tapCollectionControl()` chỉ dùng cho các control Collection. Chờ callback hoàn tất hoặc cancelled/timeout; không tap lần hai khi callback chậm.
- Sau mỗi checkbox cần đổi, tap một lần rồi đọc ảnh định kỳ, yêu cầu trạng thái mong muốn đúng qua hai frame liên tiếp. Ảnh đã xác nhận trở thành trạng thái đầu cho checkbox kế tiếp.
- Xác nhận toàn bộ bốn ô `[V=true, IV=false, III=false, II=false]` qua hai frame trước OK.
- Giữ tọa độ và quy tắc đếm pixel cũ. Bổ sung log số pixel sáng trước/sau, log mỗi tap và lưu ảnh khi poll timeout.
- Poll có deadline 3 giây và khoảng đọc 350ms; đây không phải giới hạn wall-clock cứng vì API chụp ảnh có thời gian chờ riêng. Bước mở dialog ban đầu vẫn chờ 900ms sau callback, chưa có nhận diện dialog riêng.

Các sửa nhỏ cho lịch tự động:

- `ForgeScheduler.planNext()`: vẫn xét lịch skin khi chưa có timer đúc. Nhánh skin chỉ lên lịch cho tài khoản tồn tại, enabled và có ID/password, khớp điều kiện account mà `runAllAccounts()` sử dụng.
- `describePlan()`: hiển thị kế hoạch skin ngay cả khi chưa có timer đúc.
- Bridge `skin_on`: sau khi bật cờ sẽ đặt lịch trên điện thoại. Chỉ sửa code lệnh, không gọi lệnh này trong lượt kiểm tra.
- Scheduled scan chỉ ghi `lastSkinScanAt` khi đủ 14/14, giống đường manual. Lỗi mở Collection không còn bị ghi nhận như một lượt thành công rồi lùi scan tới chu kỳ kế tiếp; bộ lập lịch hiện tại sẽ hẹn lại theo khoảng tối thiểu 5 phút.

Không thiết kế lại lifecycle receiver, cơ chế dừng/lưu cờ tự động hay thuật toán đúc trong lần sửa này.

## PC điều khiển phần nào?

Đường test scan là:

```text
PC gửi skin_scan một lần
  -> BridgeService trên điện thoại tạo Android Thread
  -> skinScanManual()
  -> scanSkins()
```

App tự chụp ảnh bằng `AccessibilityService.takeScreenshot`, tự gửi gesture, nhận diện tên/giá/hạng, đọc JSON local và gửi HTTPS Telegram trực tiếp từ điện thoại. Thread được khởi động riêng và không chờ Python/socket để ra từng quyết định tiếp theo. PC dùng để build/cài, khởi động lượt và lấy log/ảnh đánh giá. Các thao tác hiệu chuẩn/kiểm tra riêng ngoài lượt scan cần được phân biệt với flow tự động đang chạy.

Đường chạy theo lịch:

```text
AlarmManager trên điện thoại
  -> WakeReceiver
  -> runAllAccounts()
  -> scanSkins() khi skin đến hạn
```

Hai đường gọi cùng thuật toán scan. Không có phụ thuộc USB/ADB trong phần scan này. Rút cáp không tự bật cờ scan hay đặt lịch đang tắt. Sau khi đã đồng bộ, file JSON trên điện thoại cũng không cần đọc lại file trên PC; chỉ việc chuyển cấu hình mới từ PC cần kết nối phù hợp.

Điều kiện thực tế vẫn là app có Accessibility hoạt động, quyền mở game/báo thức, tài khoản/cấu hình hợp lệ, kết nối mạng và màn hình có thể tương tác. Code giữ màn hình sáng khi chạy nhưng không có logic mở khóa PIN. Chưa kiểm chứng end-to-end việc chờ alarm, mở game, quét đủ và gửi khi rút cáp; cũng chưa xác minh khả năng sống lại sau khi Android/MIUI dừng process. Không nên hứa chạy unattended ổn chỉ dựa vào bài test manual qua ADB.

## Kiểm tra đã làm

Đã rà source độc lập và chạy `:app:compileDebugKotlin --offline --console=plain --no-daemon`: BUILD SUCCESSFUL, có cảnh báo deprecation/SDK tooling hiện hữu. Chưa tạo/cài APK mới hay chạy trên điện thoại. Độ ổn định sau sửa cần được kiểm tra trên máy với cả trường hợp V chưa chọn và V đã chọn, sau đó kiểm tra lượt đánh thức theo lịch khi không cần PC can thiệp.
