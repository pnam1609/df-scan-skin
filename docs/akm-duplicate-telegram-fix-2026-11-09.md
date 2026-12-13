# AKM gửi Telegram trùng — 09/11/2026

## Bằng chứng và nguyên nhân

Lượt gần nhất `1794231015056` bắt đầu 20:30:15, hoàn tất 14/14, mở 14 listing, không mở trùng. Chỉ có một candidate AKM Elite A giá **2500**, account acc2, alert limit 4000. Các lượt 19:57, 19:25, 18:53, 18:20 không có candidate AKM cảnh báo.

Log thiết bị:

| Giờ | Sự kiện |
| --- | --- |
| 20:31:41.746 | Một `ALERT_BEGIN`, AKM 2500, tiến độ 2/14 |
| 20:32:02.910 | SocketTimeoutException khi đọc response headers sau POST |
| 20:32:25.757 | SocketTimeoutException khi đọc response headers lần tiếp |
| 20:32:32.968 | `ALERT_RESULT SENT` |

Code cũ biến mọi exception thành chuỗi rỗng. `postWithRetry()` coi chuỗi rỗng là lý do gửi lại tới bốn lần. Vì vậy một lần xử lý candidate đã tạo ba lần POST trong khoảng 51 giây. Telegram có thể nhận ảnh ở một POST mà app không nhận được phản hồi; lần POST tiếp tạo thêm tin. Điều này giải thích hai tin người dùng thấy, dù summary chỉ ghi một lần SENT. Không có message ID từ các phản hồi mất nên không xác định được riêng từng POST đã tạo tin nào.

Bằng chứng ở `artifacts/2026-11-09-akm-duplicate/`: summary, alert_events và logcat đã lọc, không lưu token.

## Sửa

`Telegram.kt`:

- Trả kết quả có cấu trúc: `SENT`, `FAILED`, `UNCERTAIN`, số lần thử và message ID nếu có.
- Chỉ retry lỗi trước lúc bắt đầu ghi body, hoặc Telegram trả 429 rõ ràng.
- Lỗi/timeout sau khi bắt đầu ghi body, reply thiếu/sai, lỗi proxy/server trả `UNCERTAIN`, không POST lại.
- Tắt redirect tự động; giữ fixed-length streaming.
- Log metadata tại `files/telegram_delivery/YYYY-MM-DD.jsonl`, gồm thời điểm, endpoint, lần thử, stage, outcome, HTTP code, message ID. Không ghi URL/token/body/caption.

`SkinAlertState.kt`, `SkinAlertDelivery.kt`, `FlowEngine.kt`:

- Commit reservation `IN_FLIGHT` theo account/mã/giá **trước khi gửi HTTP**.
- Khi xác nhận thành công, lưu SENT/message ID và giữ tương thích lịch sử `skin_seen` cũ.
- Khi chưa rõ kết quả, giữ `UNCERTAIN`; lượt sau không gửi lại cùng key. Nếu process chết giữa chừng, IN_FLIGHT cũng được giữ để tránh phát lại.
- Chỉ lỗi chắc chắn chưa gửi/rejected mới xóa reservation để có thể thử lại ở lượt sau.
- Scan tiếp tục với trạng thái UNCERTAIN riêng, không tính thành SENT. Candidate đã gửi hoặc có reservation không cần chọn lại/OCR countdown/favorite.
- Log trạng thái theo key ở `files/skin_delivery_events/YYYY-MM-DD.jsonl`, giữ 14 ngày. Các reservation chưa rõ không bị tự xóa theo tuổi để rồi gửi lại.
- Lệnh debug `skin_seen_clear` xóa lịch sử xác nhận trong cả hai chỗ, giữ reservation chưa rõ.

Caption, cách tính Available on, ngưỡng alert/report và gửi ngay tại candidate được giữ nguyên. Khi kết quả mạng không xác định, app ưu tiên không phát lại; không thể coi đó là xác nhận Telegram đã nhận. Log UNCERTAIN là điểm cần đối chiếu nếu người dùng không thấy tin.

## Kiểm tra

JVM harness dùng nguyên `Telegram.kt`, máy chủ HTTP thật cục bộ và JSON parser:

- Máy chủ nhận body rồi đóng kết nối/mất reply: UNCERTAIN, đúng một POST.
- Máy chủ nhận body nhưng không phản hồi trong 20 giây: UNCERTAIN, đúng một POST; tái hiện cùng loại lỗi log AKM.
- 429 có retry_after: thử lại an toàn, nhận SENT và message ID; 400 bị từ chối không retry.
- Reply 200 sai định dạng, 5xx, redirect: không gửi lại. Redirect không được tự theo.
- Kết nối bị từ chối trước body: vẫn thử lại và trả FAILED.

Kiểm tra sender/state dùng nguyên source cùng fake network collaborator và prefs trên đĩa:

- Reservation tồn tại trước network call.
- Timeout và process interruption không gửi lại sau khi tạo Context mới/khởi động lại.
- Known failure có thể thử lại; SENT/lịch sử cũ chặn trùng.
- Commit reservation thất bại thì không gửi HTTP.
- Ngưỡng strict `< limit` được giữ; xóa confirmed không xóa UNCERTAIN/IN_FLIGHT.

Kết quả: `artifacts/2026-11-09-akm-duplicate/regression-results.txt`. Script tái hiện: `.recon/telegram-duplicate/check_delivery.py`.

## Trạng thái bàn giao

Build thành công, APK mới đã cài. Đã xác nhận key lịch sử `acc2|AKM|2500` còn nguyên để không phát lại tin cũ. Không gửi thêm ảnh Telegram hoặc khởi chạy scan game trong lượt xác minh này. Lịch scan/đúc đã bật lại, skin enabled, auto bán giáp bật, favorite tắt.
