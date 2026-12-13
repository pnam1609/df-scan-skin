# Sửa cảnh báo Telegram bị kẹt — 10/11/2026

## Nguyên nhân và giới hạn bằng chứng

KC17 Elite C giá 2.800 và SCAR-H Elite C giá 2.050 đều dưới ngưỡng alert 4.000. Giá SCAR-H được report làm tròn thành 2k1; giá gốc dùng để so ngưỡng vẫn là 2.050.

Hai lần gửi ảnh cũ đã ghi xong request body nhưng timeout khi chờ response header sau khoảng 20,8 giây. Không có HTTP status hay `message_id` xác nhận. Code chống trùng giữ `UNCERTAIN` vĩnh viễn, nên các lượt quét sau không gửi lại. Report được ghi độc lập trước HTTP nên vẫn hiện cả hai listing.

Log không xác định được nguyên nhân mạng/server cụ thể. Hai ảnh chỉ khoảng 147–151 KB; không có bằng chứng ảnh quá lớn hoặc multipart sai. Kiểm tra `getMe` trên điện thoại và máy tính đều thành công trước khi cài bản sửa.

## Hành vi mới

- Ghi metadata và bản sao ảnh vào outbox riêng của app trước khi gửi mạng. Việc khởi động lại hoặc xóa bằng chứng của lượt scan không làm mất ảnh đang chờ.
- Gửi ngay nội dung cảnh báo nhỏ bằng `sendMessage`; chỉ coi thông báo được xác nhận khi có `message_id` dương.
- Lưu ID vào receipt trên đĩa và state trước khi gắn ảnh. Gắn ảnh bằng `editMessageMedia` vào chính tin nhắn đó. Telegram hỗ trợ thêm media vào tin nhắn text theo [Bot API](https://core.telegram.org/bots/api#editmessagemedia).
- Nếu bước gắn ảnh lỗi hoặc mất phản hồi, giữ ID và thử sửa lại cùng tin nhắn. Phản hồi `message is not modified` ở bước edit được coi là ảnh đã áp dụng.
- Nếu bước gửi text chưa được xác nhận, giữ pending và thử lại sau 1/5/15 phút, không khóa vĩnh viễn. Thử lại giới hạn hai mục mỗi lượt worker; các lượt dùng lease và khóa để tránh chạy đồng thời.
- JobScheduler lưu tác vụ có điều kiện kết nối mạng, có thể phục hồi sau process death/reboot. Worker không điều hướng game và không cần USB hay máy tính. Khi app/service mở lại cũng kiểm tra pending.
- Job phục hồi được đăng ký ngay sau khi lưu outbox, trước HTTP đầu tiên. Thời gian `retry_after` dài từ Telegram được lưu thành mốc thử lại, không giữ một thread ngủ nhiều phút hoặc thử sớm hơn server cho phép.
- Tăng thời gian chờ phản hồi HTTP từ 20 lên 60 giây. Log thêm thời gian/request bytes; không ghi token, URL chứa token, caption hoặc credentials.
- UI hiện số mục chờ thông báo, chờ ảnh và lỗi. Lỗi cấu hình hoặc Telegram từ chối rõ ràng được giữ dưới dạng lỗi để kiểm tra, không gắn nhãn đã gửi.
- Những cảnh báo đã xác nhận vẫn được chống trùng theo account/khẩu/grade/giá. Daily report và JSON ngưỡng không đổi.

Nếu Telegram đã nhận một lần gửi text nhưng phản hồi bị mất hoàn toàn, Bot API không có khóa idempotency được dùng trong giao thức này để bảo đảm vừa gửi đến cuối cùng vừa tuyệt đối không trùng. Bản sửa ưu tiên phục hồi thông báo sau backoff; ảnh luôn dùng ID đã biết khi có xác nhận. Không cam kết mọi lỗi mạng đều biến mất.

## Hai cảnh báo cũ đã gửi lại thành công

Người dùng đã yêu cầu gửi lại hai tin bị miss. Recovery đối chiếu đúng code/grade/account/giá/capturedAt/tên ảnh với manifest của lượt scan cũ; không lấy ảnh bất kỳ cùng giá. Tin hồi phục có thêm dòng `Captured at` của lần phát hiện cũ.

| Cảnh báo | Gửi nội dung | Gắn ảnh vào cùng ID | Kết quả |
|---|---|---|---|
| KC17 C — 2.800 | 16:49:28.773, HTTP 200, ID **338** | 16:49:31.449, HTTP 200, ID **338** | SENT |
| SCAR-H C — 2.050 | 16:49:31.898, HTTP 200, ID **339** | 16:49:34.412, HTTP 200, ID **339** | SENT |

Giờ ở bảng là Asia/Ho_Chi_Minh, ngày 10/11/2026. Mỗi mục có `textAttempts=1`, `photoAttempts=1`; hàng chờ cuối bằng 0. Gọi worker thêm hai lần không phát sinh HTTP mới hoặc thêm tin nhắn.

Runtime cuối vẫn bật automation, scan và auto-sell; acc2 enabled, acc3 disabled; favorites vẫn tắt. Không chạy lại scan hoặc chế tác thủ công để gửi hai tin này.

## Source và kiểm tra

Source thay đổi: `Telegram.kt`, `SkinAlertState.kt`, `SkinAlertDelivery.kt`, `TelegramOutboxWorker.kt`, `BridgeService.kt`, `MainActivity.kt`, nhánh kết quả delivery trong `FlowEngine.kt` và khai báo JobService trong manifest.

- `:app:assembleDebug`: thành công; APK đã cài lên điện thoại.
- Transport test chạy Kotlin production với HTTP server thật cục bộ: response chậm 25 giây vẫn một POST, multipart PNG thật khoảng 150 KB/UTF-8/CRLF đúng, mất response không tự lặp POST tạo ảnh, retry edit cùng ID, message-not-modified, 429 và lỗi 400. Không có test hook trong production để đổi endpoint.
- State/outbox test chạy code production với disk-backed Context: lưu trước HTTP, pending qua restart, retry ảnh không gửi lại text, phục hồi hai loại timeout, bảo vệ commit thất bại, receipt phục hồi ID, legacy manifest sai/thiếu không gửi nhầm ảnh, confirmed/legacy dedup và ngưỡng grade/giá.
- Kiểm tra thêm job được đăng ký trước HTTP và trường hợp server yêu cầu chờ một giờ: state giữ đúng deadline, không gửi sớm; phản hồi 429 chờ lâu trả về outbox thay vì chặn worker.
- Worker test chạy code production với Android stubs: giữ job đã đặt sớm hơn, network/backoff/lease, busy flow, đồng thời, callback sau stop và cleanup wakelock.
- Native: hai tin và hai edit đều HTTP 200 với ID như bảng; sau hai lần kick thêm không có request mới.

Bằng chứng tại `artifacts/2026-11-10-telegram-delivery-fix/`: `transport-regression-results.txt`, `outbox-regression-results.txt`, `worker-regression-results.txt`, `native-telegram-delivery.jsonl`, `native-alert-events.jsonl`, `native-delivery-verification.json`.

Script kiểm tra: `.recon/telegram-delivery-fix/check_transport.py`, `check_outbox.py`, `check_worker.py`, `check_native_delivery.py`.
