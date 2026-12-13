# Sửa các vấn đề sau review — 09/11/2026

Người dùng đã xác nhận nội dung cảnh báo Telegram và giờ mở bán đúng. Lần sửa này giữ cách cộng countdown vào thời điểm hiện tại và định dạng caption, không chạy lại scan giá hoặc gửi thêm Telegram để xác nhận những phần đó.

## 1. OCR không bỏ qua chữ số chưa rõ

`MarketAvailabilityOCR.kt`: sau khi lọc chữ thường/đơn vị bằng kích thước glyph như trước, mỗi ứng viên chữ số phải nhận diện được. Thiếu vector, thiếu mẫu hoặc confidence không đạt sẽ trả `null` để caller đọc lại, thay vì bỏ chữ số rồi nhận phần còn lại.

Kiểm tra Kotlin trên Android bằng lệnh `skin_price_check`:

- Sáu ảnh thật đọc đúng: 927, 196, 835, 1457, 306, 796 giây.
- Fixture âm dùng ảnh `15m27s` có chữ số 5 bị làm hỏng. Code cũ trả 87 giây (`1m27s`); code mới trả `null`.
- Kết quả 7/7 tại `artifacts/2026-11-09-review-fixes/device-ocr-results.json`. Fixture/expectations đặt cùng thư mục. Không dùng ảnh lỗi này làm anchor/template production.

## 2. DỪNG được lưu thành trạng thái tắt tự động

`AccountsStore.kt`, `ForgeScheduler.kt`, `MainActivity.kt`, `BridgeService.kt`:

- Preference `automation_enabled` mặc định `true` để giữ hành vi cho cấu hình cũ. DỪNG/`alarm_off` ghi `false` trước khi hủy alarm.
- `scheduleNext()`/`scheduleAt()` tôn trọng trạng thái này: `finally`, cập nhật APK hoặc reboot không tự bật lại sau DỪNG.
- Mỗi thao tác bật/tắt tăng `automation_generation`. Alarm intent và callback chờ 90 giây mang generation cũ sẽ bị bỏ qua sau DỪNG, kể cả khi bật tự động lại.
- Nút BẬT TỰ ĐỘNG, `alarm_on` và `schedule` chủ động bật lại. `skin_on` chỉ bật tính năng skin và không ghi đè trạng thái DỪNG toàn bộ tự động.
- `FlowEngine.kt`: engine mới không xóa `stopRequested` trước khi chạy; lệnh DỪNG đến sớm không bị mất. Các entry point vẫn cho phép người dùng chạy thủ công trong lúc tự động tắt, bằng một engine mới như các caller hiện tại.

Đã kiểm tra các nhánh replan/retry/update và callback cũ bằng đúng source scheduler trong JVM harness với Android API giả. Trên điện thoại, bấm nút DỪNG thật rồi gọi lại `scheduleNext()` qua `skin_on`: `automation_enabled=false`, `wake_at=0`. Cài lại APK khi tắt: trạng thái tắt vẫn được giữ.

## 3. Giờ scan kế tiếp cố định

`MainActivity.kt`: khi mốc `skin_last + 30 phút` còn ở tương lai, UI hiển thị chính mốc đó; không áp `now + 5 phút` mỗi lần refresh nữa. Tách các trạng thái tắt tự động, chưa đặt alarm, đã đến giờ và chờ alarm.

JVM harness chạy nguyên `refreshStatus()` trong source, kiểm tra mốc còn hai phút không trôi sau các lần refresh và trạng thái tắt được thể hiện đúng. Scheduler vẫn giữ nguyên cadence 30 phút. Nếu đã quá hạn khi bật lại sau cập nhật, alarm dùng nhịp thử lại 5 phút đã có trước đó.

## 4. NEW PRICING xuất hiện lại

`FlowEngine.kt`: xử lý tối đa ba lần xác nhận modal tăng giá trong một lượt mua nguyên liệu.

- Kiểm tra tick Select All trước khi bấm; nếu đã chọn thì giữ nguyên.
- Chờ tick hiện ổn định trước Confirm.
- Sau Confirm, chờ PRODUCE, popup kết quả hoặc một modal giá mới. Modal được coi là mới khi danh sách giá thay đổi hoặc checkbox Select All được reset. Modal y nguyên không bị bấm lặp.
- Log/ảnh có `pricingAttempt` và số thứ tự trong tên file. Hết ba lần ghi `new_pricing_retry_limit`, giữ cơ chế dừng/recheck hiện tại.

Kiểm tra nguyên vòng xử lý production bằng dữ liệu màn hình có kiểm soát trong JVM harness: lần đổi giá thứ hai về được PRODUCE; giới hạn ba lần; checkbox đã chọn không bị tắt; modal không đổi không bị Confirm lặp. Phép nhận diện tick dùng pixel checkbox có/không tick từ ảnh New Pricing thật đã lưu. Kết quả nằm ở `core-regression-results.txt`.

Chưa xác nhận live một lần NEW PRICING lặp trên market thật vì trạng thái này phụ thuộc giá thay đổi đúng lúc mua. Log/ảnh giữ 14 ngày vẫn là bằng chứng để kiểm tra vận hành sau 1–2 ngày theo yêu cầu người dùng.

## Kiểm tra và trạng thái bàn giao

- Build `:app:assembleDebug` thành công, APK mới đã cài trên máy.
- Không chạy flow craft/skin mới hoặc gửi Telegram trong lượt xác minh này; chỉ chạy diagnostic trên ảnh đã lưu và thao tác cài đặt trong app.
- `automation_enabled=true`, `skin_enabled=true`, `auto_sell=true`, `skin_add_favorites=false`.
- JSON runtime bằng từng byte với `skin_limits.json` root, không đổi ngưỡng test.
- `skin_last` giữ nguyên 1794218860569. Trong lúc tạm tắt để cập nhật, mốc 17:37:40 đã qua. Khi bật lại, alarm thử lại được đặt **17:45:03 09/11**, `wake_at=1794221103686`, reason `skin`.
- Không còn manual run đang chạy lúc bàn giao. Cờ bật/tắt tự động đã được khôi phục sau kiểm thử DỪNG.

Các script kiểm tra cục bộ nằm ở `.recon/review-fixes/check_core_regressions.py`, `check_device_ocr.py`, `check_device_stop.py`. JVM harness trích nguyên các hàm/nhánh production tại lúc chạy và dùng collaborator giả; kết quả này không thay thế bằng chứng game live cho modal tăng giá lặp.
