# Daily skin report (Elite tier V, < 8k) — kế hoạch 2026-11-05

## Yêu cầu

- Mỗi ngày, ~21:00, gửi **1 báo cáo text** vào group Telegram.
- Chỉ thống kê skin **Elite bậc V** có **giá < 8.000**.
- Nhóm **theo từng loại skin**, chia 3 khoảng giá: **2–4k, 4–6k, 6–8k**; > 8k không tính.
- Kèm **giá trung bình** mỗi loại skin (và giá thấp nhất).
- Trong app có màn hình xem báo cáo theo ngày.
- Quét giống hệt bước skin hiện tại (Rarity=Elite, Displayed Only, Price ↑, grid 2×3, **không scroll**).

## Trả lời: LÀM ĐƯỢC — với 1 điều kiện

Phần dễ: lấy giá (đã có `TimerOCR.readNumber`), gom nhóm, đếm, tính TB, gửi Telegram 21:00 (đã có hạ tầng alarm).

Phần khó: **tên skin**. Hiện tại tôi không OCR chữ nên chỉ gửi ảnh — không thể ghi "MK4 Submachine Gun - Velocity" vào báo cáo text.
Ba cách:

| Cách | Ưu | Nhược |
|---|---|---|
| **A. Học template tên (đề xuất)** | Không cần OCR chữ; nhận diện chính xác vì so ảnh chữ với ảnh chữ | Cần **1 lần dán nhãn** 14 tên |
| B. OCR chữ A-Z | Tự động hoàn toàn | Phải xây bộ glyph chữ, dễ sai chính tả, tốn 1–2 buổi |
| C. Chỉ ghi "Skin #1/#2…" | Làm ngay | Bạn phải nhớ # nào là skin nào → không đáp ứng |

**Cách A hoạt động thế nào:**
1. Một lượt “học”: quét 14 skin, với mỗi skin cắt **ảnh tiêu đề tên** (chữ lớn ở panel giữa) →
   lưu `skin_name/<n>.png` + gửi 14 ảnh đó vào Telegram kèm số thứ tự.
2. Bạn nhắn lại danh sách tên theo thứ tự (hoặc nói “giữ nguyên #1..#14”).
3. Mỗi lượt quét sau: cắt đúng vùng tên đó, so với 14 template (NCC) → biết chắc là skin nào
   mà **không cần đọc chữ**. Nếu template mới (skin lạ) → báo “Skin mới #15” để bạn đặt tên.

## Luồng dữ liệu

1. Scan (30 phút/lần) như hiện tại → với mỗi skin: đọc giá ở 6 ô.
   Vì sort **Price ↑**, chỉ cần đọc tới khi gặp giá ≥ 8.000 là dừng (nhanh hơn hiện tại).
2. Mỗi listing có giá < 8.000 → ghi 1 dòng vào `files/skin_ledger.jsonl`:
   `{"ts":..., "acc":"acc2", "skin":"MK4…Velocity", "price":4500}`
3. **Chống đếm trùng**: cùng (skin, price) trong vòng **3 giờ** = 1 listing (listing nằm lâu trên chợ,
   quét 30 phút/lần sẽ gặp lại nhiều lần).
4. 21:00 hằng ngày: đọc ledger của ngày → gom theo skin + khoảng giá → gửi text.

## Mẫu báo cáo

```
📊 SKIN ELITE BẬC V < 8K — 05/11/2026
Nguồn: acc2 · 12 lượt quét · 7 listing

MK4 Submachine Gun - Velocity
  • 2–4k: 1   (thấp nhất 2.300)
  • 4–6k: 1   (4.500)
  • 6–8k: 2   (6.200, 7.100)
  → TB 5.025 · thấp nhất 2.300

AKM Assault Rifle - As…
  • 6–8k: 1   (7.800)
  → TB 7.800

(Không có skin nào khác dưới 8k hôm nay)
```

## Việc phải làm

1. `SkinIdentity`: cắt vùng tên + lưu 14 template + so khớp mỗi lượt (thay cho “skinIdx” hiện tại).
2. `SkinLedger`: ghi/đọc JSONL + dedupe 3h.
3. `DailyReport`: gom nhóm, tính TB/min, dựng text, gửi Telegram.
4. `ReportScheduler`: AlarmManager hẹn **21:00 mỗi ngày** (độc lập với lịch đúc/skin).
5. UI: màn “Báo cáo skin” (hôm nay / 7 ngày) + nút “Gửi báo cáo ngay”.
6. Bridge: `skin_report [date]`, `skin_learn` (lượt học template), `report_send`.

## Chốt với người dùng (2026-11-05 tối)

1. Tên skin: **Cách A** — học template tên (không OCR chữ).
2. Thông báo: **giữ cả hai** — `< 4.000` gửi **ảnh ngay**; `< 8.000` vào **báo cáo ngày**.
3. Giá trị báo cáo: mỗi skin gồm đếm theo 3 khoảng + **TB** + **thấp nhất**.
4. Ngày không có skin: **vẫn gửi tin ngắn**.

## Cập nhật cuối 2026-11-05 (21:40) — theo yêu cầu mới của người dùng

- **Id skin = đúng thứ tự list** (1..14) do người dùng đưa: Mk4, AKM, KC17, MP7, M250, As Val, M7,
  CI-19, AUG, K416, QBZ95, SCAR-H, Vector, M4A1 (đã nạp vào `skin_names`, quét dừng ở `SKIN_COUNT=14`).
- **Bỏ chia khoảng giá**, bỏ TB/thấp nhất. Mỗi skin in từng hạng:
  ```
  1. Mk4
     • Elite A: 7k
     • Elite C: 5k
  ```
  Giá định dạng `k` (7k, 5.2k); nhiều giá cùng hạng → `5k, 6.2k`.
- **Đọc hạng** từ badge “Elite | X” ở góc dưới-trái mỗi ô listing: cắt ô `(cx0+60, cy1-60)-(cx0+140, cy1-14)`
  → chuẩn hoá 24×32 → NCC với template đã học (`files/skin_grade/<n>.png`, tên trong `grade_names`).
  Đã học & gán hạng **A**; S/B/C sẽ tạo template mới khi gặp và cần gán tên (`grade_name key=.. name=S`).
- Bridge thêm: `probe_grade` (mở listing skin 1, in giá + hạng mọi ô), `grade_name`.
- Lệnh hẹn giờ: `dumpsys alarm` xác nhận **DAILY_REPORT 2026-11-06 21:00** đã arm.


**Đã xong & chạy được:**
- Sổ ngày (`skin_ledger.jsonl`), chống trùng 3h, báo cáo text theo skin + 3 khoảng giá + TB + thấp nhất.
- Hẹn **21:00** hằng ngày (`ReportScheduler`), tự arm lại sau khi gửi và sau reboot; UI có
  **XEM BÁO CÁO** / **GỬI BÁO CÁO**; bridge `skin_report`, `report_send`, `report_schedule`.
- `< 4k` vẫn gửi **ảnh ngay** (caption có tên skin); `< 8k` vào sổ.
- Báo cáo hôm nay gửi đúng định dạng, hiện là “Hom nay khong co listing nao duoi 8k” vì hôm nay
  không quan sát được listing < 8k nào sau khi reset sổ.

**Vấn đề còn lại (nhận diện tên):**
- Tiêu đề skin ở panel giữa là **căn giữa**, không căn trái ⇒ hộp cắt cố định bị cắt đầu chữ với tên dài
  và tạo **template trùng** (cùng skin ra 2-3 key: #7≈#9, #8≈#10, #11≈#12).
- Hướng sửa: **auto-trim** vùng chữ (cắt theo bounding box của pixel sáng) trước khi so khớp → không
  phụ thuộc vị trí; sau đó **học lại** 1 lượt để có đúng 14 template sạch, rồi đặt tên.
- Hiện có 12 template (một số trùng) trong `files/skin_tpl/`.

**Bug khác phát hiện & đã sửa trong lúc làm:**
1. `IllegalArgumentException: x + width must be <= bitmap.width()` trong `TimerOCR.readNumber` khi gặp
   frame dọc lúc chuyển cảnh → **crash thread/process**, rất có thể là nguyên nhân AccessibilityService
   bị “Crashed” sáng 2026-11-05. Đã clamp biên + chặn frame không phải 1080p.
2. Hai lượt chạy chồng nhau (wake tự động + lệnh tay) cùng bấm màn hình → thêm **global lock**
   `FlowEngine.busy`, bridge trả `dang chay`, WakeReceiver bỏ qua lượt nếu đang bận.


