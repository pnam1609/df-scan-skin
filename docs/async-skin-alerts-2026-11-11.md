# Gửi skin alert nền, nhận diện theo lượt scan — 11/11/2026

Khóa cũ `account|gun|grade|price` khiến listing mới cùng giá ở lượt sau bị chặn bởi lịch sử `SENT`. Khóa mới là `v2|runId|account|gun|grade|price|cellId`, với `cellId` lấy từ vị trí ô trong grid. Cùng giá ở lượt scan sau hoặc hai ô khác nhau trong một lượt đều là hai occurrence. Chỉ enqueue/retry lại đúng occurrence mới được chống gửi trùng. Lịch sử cũ được giữ để kiểm tra, không được dùng để chặn occurrence mới.

`FlowEngine` chụp/đọc Available in như trước, lưu ảnh và metadata vào outbox bền vững rồi tiếp tục scan. `SkinAlertDelivery.send()` không gọi HTTP. Sender native chạy ở thread riêng, có một worker duy nhất, vẫn gửi khi `FlowEngine.busy=true`; mỗi lần thêm queue đều đánh thức sender ngay. JobScheduler lưu công việc phục hồi khi mất mạng, process chết hoặc khởi động lại máy. Không cần máy tính/cáp để thực hiện gửi.

Sender gửi text trước để lấy `message_id`, rồi gắn ảnh bằng `editMessageMedia` vào đúng ID đó. Receipt được lưu trước khi chuyển state. Retry ảnh tiếp tục edit cùng ID, không tạo text/photo message mới. Budget chung là tối đa **5 retry** cho cả text và ảnh, ngoài lần text đầu và lần gắn ảnh đầu. Mỗi transport call chỉ có một HTTP request; không có vòng retry ẩn. Deadline tôn trọng `retry_after`, backoff 1/5/15 phút. Lỗi cấu hình hoặc Telegram từ chối vĩnh viễn dừng sớm, không thử vô ích đủ năm lần.

Nếu Telegram đã nhận text nhưng response bị mất trước khi app biết `message_id`, kết quả vẫn mơ hồ; Telegram API hiện dùng ở đây không cung cấp khóa idempotency để đảm bảo tuyệt đối không trùng khi retry initial text. Trường hợp hết retry nhưng còn mơ hồ được ghi `FAILED`/`lastOutcome=UNCERTAIN` và daily hiển thị **❌ ALERT UNCONFIRMED**. Trường hợp biết text ID nhưng ảnh lỗi hiển thị **❌ PHOTO FAILED**, kèm `text delivered`.

Daily ưu tiên phần failure/pending trước danh sách giá, có gun, grade, giá chính xác, account, giờ phát hiện, reason và retry count. Alert lỗi vẫn xuất hiện dù giá cao hơn ngưỡng report riêng. Các nhãn **❌ ALERT FAILED**, **❌ ALERT UNCONFIRMED**, **❌ PHOTO FAILED** và **⏳ PENDING** giúp nhìn rõ trạng thái trong app và Telegram plain text. Khi danh sách quá dài, report báo rõ số record bị rút gọn. State lỗi và JSONL delivery giữ 84 ngày; record pending không bị dọn.

Ledger daily cũng bỏ suy luận “cùng giá trong 3 giờ là một listing”: chỉ trùng `occurrenceId` mới bị bỏ. Tổng listing đếm occurrence; phần nhóm giá theo gun/grade vẫn giữ giá duy nhất để report dễ đọc. Ledger cũ không có ID vẫn đọc được.

Scan summary dùng `deliveryMode=ASYNC_OUTBOX` và `alertsQueued`, không báo số enqueue là số đã gửi thành công. Kết quả gửi cuối được đọc từ outbox/daily.

Đã build APK thành công và kiểm tra Kotlin production bằng harness cho:

- Cùng gun/grade/price ở lượt mới, hai ô cùng giá và exact occurrence replay.
- Enqueue listing kế tiếp khi sender đang bị giữ ở network; concurrent drains không gửi hai lần.
- Lần đầu + đúng năm retry, budget dùng chung text/ảnh, restart/receipt recovery và `retry_after`.
- Worker chạy khi scan busy, coalesce concurrent kicks, drain thêm candidate trong lúc gửi.
- Daily failure trên ngưỡng report, pending/photo failure/uncertain, ngày local và truncation.
- Ledger giữ cùng giá ở lượt mới, phân biệt grade/account/cell và chỉ bỏ exact ID.

Kết quả: `artifacts/2026-11-11-async-skin-alerts/` và `artifacts/2026-11-11-telegram-reliability/`.

Đã kiểm tra thêm ranh giới lịch 21:00: daily vẫn nhóm giá theo ngày local, nhưng phần delivery mang theo pending cũ và failure phát sinh từ 21:00 hôm trước để lỗi hết retry sau báo cáo không bị mất khỏi báo cáo hôm sau. Test cả ranh giới local Calendar/DST đã pass.

Theo yêu cầu bổ sung, acc2 đã được tạm tắt để người dùng kiểm tra kho; scan được chuyển sang acc3. Sau khi người dùng xử lý đầy kho, acc2 đã bật lại trong runtime và `forge-bot/accounts.json`, lựa chọn scan cho lượt sau đã trở lại acc2; lượt acc3 đang chạy được phép hoàn tất. Thông tin đăng nhập và timer được giữ. Getter tài khoản scan bỏ qua account tắt và chọn account bật có thông tin hợp lệ. Không thêm automation xử lý đầy kho.

## Bằng chứng native sau cập nhật

- Acc2 tự chạy lại pass `1794389166668`: Cyber/Workbench/Pharmacy/Armor đều có `production_confirmed=true` và `craft_complete` lúc 16:27–16:28; armor có `da list 1 armor` lúc 16:29. Không có `craft_failed` acc2 nào sau lần này trong snapshot log tới khoảng 21:38.
- Scan acc2 `1794407668903` phát hiện MP7 Elite C giá 3.500, alert limit 4.000. Key là `v2|1794407668903|acc2|MP7|C|3500|263_196`.
- Enqueue từ 21:36:53.795 tới 21:36:53.972, **177 ms**. Sender gọi sendMessage lúc 21:36:53.999; HTTP mất **45.478 ms** nhưng scan đã mở M250 lúc 21:37:14 và hoàn tất M250 lúc 21:37:25, trước khi HTTP text xong lúc 21:37:39.481.
- Telegram xác nhận message **349** và edit ảnh cùng ID thành công lúc 21:37:41.932, không retry (`retryCount=0`). Outbox sau đó 0 chờ/0 lỗi.
- Lượt scan này kết thúc **15/15**, mở 15 listing, **0 mở trùng**, bỏ qua 23 hàng đã biết, `alertsQueued=1`, khoảng **7,8 phút**. Pass account kết thúc không có failure.
- File `native-alert-events.jsonl`, `native-state-events.jsonl`, `native-transport-events.jsonl`, `native-scan-status.json` lưu trong thư mục artifact async nêu trên. Không thay ngưỡng hay tạo alert giả để kiểm tra live.

Bản daily cuối đã cài lúc engine rảnh sau lượt scan trên. Snapshot `final-runtime-state.json` xác nhận cả acc2/acc3 bật, scan chọn acc2, automation/scan/auto-sell bật, favorite tắt, outbox trống. Scan tiếp theo được đặt **22:04:28 11/11 (+07)**. Bằng chứng lỗi mô phỏng/retry được kiểm tra trên harness; không ép Telegram thật lỗi năm lần trên điện thoại.
