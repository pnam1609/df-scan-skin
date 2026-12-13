# Kiểm tra lỗi đúc acc2 và retention log — 11/11/2026

Người dùng sau đó kiểm tra thủ công và xác nhận nguyên nhân acc2 không refill/đúc được là **đầy kho đồ**. Người dùng đã xử lý và yêu cầu không thêm automation dọn kho. Phần phân tích dưới đây giữ lại bằng chứng và giới hạn nhận định tại thời điểm chưa có xác nhận này; không có code tự dọn kho được bổ sung.

## Kết quả kiểm tra trên thiết bị

Đã đọc JSONL và ảnh trong `craft_events` của điện thoại. Từ 00:01 đến khoảng 14:3x ngày 11/11, acc2 có 78 lượt `craft_failed`, gồm 59 lượt Cyber và 19 lượt Workbench. Cả 78 lượt đều dừng ở `produce_missing`; không có `craft_complete` nào của acc2 trong khoảng này. Acc3 có 8 lượt `craft_complete` trong cùng log. Vì vậy lỗi acc2 là lỗi vận hành thật, không chỉ là dòng trạng thái hiển thị sai.

Lượt gần nhất trước khi sửa log có `refill_popup.seen=true`, các gesture refill được dispatch, nhưng `purchase_wait` hết giờ và ảnh cuối vẫn ở màn Cyber với nguyên liệu `0/1`. `dispatched=true` chỉ xác nhận Android gửi gesture; nó không chứng minh game đã chấp nhận mua.

Log không có `new_pricing_detected` cho các lượt acc2 lỗi. Ảnh timeout cũ được lưu tạm ở `dbg/` và bị ghi đè giữa các lượt, nên log trước bản cập nhật chưa đủ dữ kiện để kết luận modal tăng giá có xuất hiện thoáng qua hay lần xác nhận refill không được game chấp nhận.

## Bổ sung dấu vết cho các lượt kế tiếp

- Lưu ảnh popup FILL ALL trước lần xác nhận đầu tiên trong thư mục craft evidence theo ngày và `attemptId`.
- Khi lần xác nhận đầu tiên timeout, lưu ảnh màn hình cùng kết quả nhận diện `NEW_PRICING`, `FILL_ALL`, `CRAFT_SCREEN`, `FACILITY_CARDS`, popup mua hoặc `UNKNOWN`.
- Khi không thấy PRODUCE, ghi trạng thái màn hình cuối cùng vào cả `purchase_state` và `craft_failed`.
- Dấu vết mới giúp phân biệt modal tăng giá bị bỏ sót với trường hợp xác nhận không được game thực thi; bản sửa này chưa tự ý đổi cách mua.

## Retention

Trước kiểm tra, `CraftEventLog.kt` giữ JSONL và ảnh **14 ngày**, trái với yêu cầu 12 tuần. Đã đổi retention chung của `craft_events` thành **84 ngày**. Log Telegram trong `SkinAlertState.kt` có retention riêng và không bị đổi.

Ảnh craft hiện chiếm khoảng 71 MB trên thiết bị, với 51 GB dung lượng còn trống tại lúc kiểm tra. Log và ảnh craft được ghi trong app external files, nên tiếp tục tồn tại khi rút cáp và có thể lấy bằng ADB.

Đã build và cài APK `0.4.0-blacksite` có retention 84 ngày và log trạng thái refill mới. Automation, scan skin, auto-sell và hai account vẫn bật; alarm forge vẫn được Android giữ.

## Lượt tự động sau cập nhật

Lượt acc2 lúc 14:53 (+07), `passId=1794383611870`, tự động chạy và tiếp tục scan skin sau lỗi craft. Lần đúc Cyber `attemptId=1794383714969` có ảnh popup trước confirm: LED Light từ Auction House, tổng giá 3.749, nút xanh được xác định ở `(1200,875)`. Sau lần confirm, event mới ghi `purchase_state=CRAFT_SCREEN`, `pricingTitleDetected=false`, `fillAllTitleDetected=false`; ảnh cuối vẫn là Cyber với nguyên liệu `0/1`. Lượt xác nhận lại không xảy ra vì ở ảnh quan sát sau confirm popup đã đóng.

Kết quả này chứng minh giao dịch chưa được xác nhận và code dừng đúng thay vì báo craft thành công. Nó chưa xác định được vì sao game đóng popup mà không cập nhật nguyên liệu, cũng chưa loại trừ hoàn toàn một cảnh báo giá chỉ hiện thoáng qua giữa các ảnh polling. Vì vậy chưa đổi hành vi mua/đúc; event và ảnh theo `attemptId` hiện được giữ riêng 84 ngày để xem tiếp.

## Bằng chứng đã lưu trên máy làm việc

- JSONL ngày 11/11: `artifacts/2026-11-11-craft-events-device.jsonl`
- Ảnh timeout mới nhất: `artifacts/acc2-cyber-latest-timeout.png`
- Ảnh màn hình cuối khi thiếu nguyên liệu: `artifacts/acc2-no-produce-1794382182745.png`
- Popup refill và trạng thái sau confirm của lượt mới: `artifacts/acc2-cyber-refill-popup-1794383714969.png`, `artifacts/acc2-cyber-after-confirm-1794383714969.png`
