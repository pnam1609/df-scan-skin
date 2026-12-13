# Cập nhật OCR mở bán, favorite và log craft — 09/11/2026

## Hành vi mới

- Khi listing đủ ngưỡng cảnh báo, flow chọn đúng ô, xác nhận viền chọn, đọc `Available in Xm Ys` từ panel chi tiết hai lần ổn định và cộng với giờ thiết bị. Caption Telegram dùng `Available on HH:mm:ss dd/MM` và `Warning < <ngưỡng>`.
- Bộ OCR bỏ các ký tự thấp hơn dòng chữ số để tránh nhầm chữ `n`, `m`, `s` thành số. Kiểm tra Kotlin trên Android: `5m 6s → 306`, `13m 16s → 796`.
- Kiểm tra viền chọn dùng hai đường trắng dọc liền nhau trong vùng mép ô; tránh lỗi lệch vài pixel giữa hai cột. Hai ảnh thật xác nhận `[trái=true, phải=false]` và `[trái=false, phải=true]`.
- Checkbox **Tự thêm skin vào yêu thích** dùng preference `skin_add_favorites`, mặc định `false`. Khi bật, mỗi item cảnh báo mới được bấm sao một lần sau khi chọn. Cờ tắt chỉ bỏ thao tác sao; OCR và cảnh báo vẫn chạy. Code không kiểm tra màu sao; ảnh live dùng để đối chiếu màu vàng.
- Lịch sử gửi vẫn chống trùng theo account/mã/giá, chỉ ghi sau khi Telegram gửi thành công. Item đã gửi không bị bấm lại sao.

## FILL ALL và NEW PRICING

Sau FILL ALL, code chờ màn PRODUCE hoặc popup. Nếu FILL ALL vẫn mở, chỉ thử xác nhận lại một lần. `ALERT - NEW PRICING` được nhận diện bằng anchor riêng, bấm **Select All (450,870)** rồi nút tổng giá màu xanh, sau đó chờ PRODUCE. Popup này được loại khỏi nhánh đóng X.

Pharmacy acc3 đã chạy thành công qua FILL ALL, PRODUCE và đọc timer `7h59m`, mất khoảng 23 giây cho facility. Lượt đó không xuất hiện NEW PRICING; nhánh tăng giá chưa được xác nhận live sau sửa. Không ép tái hiện; người dùng yêu cầu quan sát log trong 1–2 ngày.

## Log để kiểm tra sau 1–2 ngày

Log lưu trên điện thoại, độc lập với máy tính:

`/sdcard/Android/data/com.dfscan.fbotbridge/files/craft_events/YYYY-MM-DD.jsonl`

Ảnh liên quan nằm trong `craft_events/YYYY-MM-DD/<attemptId>_<label>.png`. Log và ảnh giữ 14 ngày. Mỗi event có giờ local, epoch, timezone, nhãn account, facility, `attemptId` và thời gian đã chạy. Không chứa thông tin đăng nhập.

Chuỗi thành công cần đối chiếu:

1. `new_pricing_detected` + ảnh modal.
2. `tap_begin` / `tap_result` cho `new_pricing_select_all`.
3. `new_pricing_selection` + ảnh sau thao tác.
4. `tap_begin` / `tap_result` cho `new_pricing_confirm`.
5. `purchase_wait`, stage `new_pricing`, result `PRODUCE`.
6. `production_confirmed`, started `true`, rồi `craft_complete` có `cardSeconds` / `finishAt`.

`dispatched=true` chỉ xác nhận lệnh tap đã thực hiện; phải có bước 5–6 mới kết luận flow mua và đúc xong. Nếu timeout/failure, xem `craft_failed`, stage, ảnh cùng `attemptId`. Nếu không có `new_pricing_detected`, chưa có bằng chứng modal tăng giá xảy ra.

Lấy log sau này bằng ADB (không cần ADB để app tự ghi):

```powershell
.\.devtools\sdk\platform-tools\adb.exe pull /sdcard/Android/data/com.dfscan.fbotbridge/files/craft_events artifacts/craft-events-review
```

## Bằng chứng live

| Item | Countdown đọc được | Available on | Kết quả |
| --- | --- | --- | --- |
| MK4 Elite C, 12345 | 15m27s / 927 giây | 17:17:51 09/11 | Sao vàng + toast Marked as Favorites; Telegram SENT |
| MK4 Elite S, 27777 | 3m16s / 196 giây | 17:12:00 09/11 | Sao vàng + toast; Telegram SENT |
| AKM Elite C, 13999 | 13m55s / 835 giây | 17:23:30 09/11 | Sao vàng + OCR + Telegram SENT |
| QBZ95 Elite S, 25000 | 24m17s / 1457 giây | 17:38:12 09/11 | Sao vàng + OCR + Telegram SENT |

Ảnh đối chiếu và diagnostic ở `artifacts/2026-11-09-availability-favorite/`.

Lượt `1794218479937` gửi MK4 12345 rồi phát hiện lỗi viền cột phải. Đã sửa và chạy lại `1794218860585`; MK4 12345 được nhận `ALREADY_SENT`, không gửi/favorite lần hai. Lượt cuối hoàn tất **14/14**, mở 14 listing, **0 mở trùng**, bỏ qua 30 hàng đã thấy, mất **534262 ms / 8,9 phút**. Gửi 3 cảnh báo mới tại tiến độ 1/14, 2/14 và 10/14; không đợi hết lượt. Các candidate test đều trên ngưỡng report, nên không ghi vào daily.

Đã đối chiếu ảnh cả 4 item: sao vàng và countdown khớp số OCR. `favorite-countdown-proof.png` gom các vùng đối chiếu; `scan-summary.json`, `alert-events.jsonl` giữ quyết định và thời điểm gửi.

## Trạng thái bàn giao sau test

- APK mới đã build/cài thành công; checkbox favorite đặt trước phần trạng thái/log để dễ thao tác.
- Favorite **OFF** trên preference và trên checkbox thật; mặc định source cũng là `false`. Chỉ bật lại khi người dùng yêu cầu hoặc tự chọn checkbox.
- JSON runtime đã khôi phục và bằng từng byte với `skin_limits.json` ở root (SHA256 `6b972ada130d5c673dc0940400db28b8e6d8a4b600bdb2e8eb3c9f75607e35e1`). Default 4000/8000, M7 8000/15000, CI19 6000/12000, VECTOR 3000/6000.
- `skin_enabled=true`, `auto_sell=true`; lịch tự động đã arm. `skin_last=1794218860569`, `wake_at=1794220660569`, chênh đúng 1800000 ms / 30 phút. Scan tiếp theo **17:37:40 09/11**.
- Không còn manual flow chạy tại lúc bàn giao. Log craft được ghi tại điện thoại dù rút cáp; đã kiểm tra file JSONL tồn tại sau restart service. NEW PRICING chưa gặp lại trong lượt live sau sửa, cần xem chuỗi event thực tế sau 1–2 ngày như yêu cầu.

## File source

- `FlowEngine.kt`: chọn ô, cờ favorite, OCR thời gian, NEW PRICING, log từng action và trạng thái craft.
- `MarketAvailabilityOCR.kt`: đọc phút/giây và phân biệt listing đã mở bán.
- `SkinAlertDelivery.kt`: caption giờ mở bán, giữ điều kiện giá và chống gửi trùng.
- `CraftEventLog.kt`: JSONL và ảnh bền vững, giữ 14 ngày.
- `ForgeVision.kt`, `anchors/pricing_alert_title.png`: nhận diện modal tăng giá.
- `MainActivity.kt`: checkbox favorite trước phần trạng thái/log.
- `BridgeService.kt`: cờ favorite, diagnostic OCR, event service khởi động; engine có `@Volatile` để status/stop thấy đúng engine đang chạy.

Ngưỡng 30000 chỉ dùng cho test trên file runtime; mốc report từng súng được giữ nguyên. File `skin_limits.json` ở root không sửa.


## Sau review cùng ngày

Đã sửa OCR bỏ sót chữ số, DỪNG tự bật lại lịch, giờ scan UI bị trôi và NEW PRICING xuất hiện lại. Chi tiết kiểm tra và trạng thái mới nhất: docs/review-fixes-2026-11-09.md. Lịch 17:37:40 ở phần bàn giao phía trên là checkpoint trước lần cập nhật này.
