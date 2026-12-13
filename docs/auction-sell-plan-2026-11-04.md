# AUCTION sell — đã triển khai (2026-11-04)

Mục tiêu người dùng: **chỉ bán GIÁP**, và chỉ bán **đúng món giáp vừa chế tác xong** (không bán cả kho giáp).
Câu hỏi đặt ra: *không có AI/OCR thì có biết bấm vào ô nào để bán không?*

## 0. Trạng thái: ĐÃ CHẠY THẬT (bản 0.4.0-blacksite)

| Bước | Kết quả đo trên máy |
|---|---|
| Tìm giáp trong lưới | match **0.632** tại (1361,769_viewport), cách đáy 1 trang |
| Bấm vào ô | form LIST mở đúng món: **"Elite Vest (New)"**, Quantity **1/4**, giá đã điền sẵn **379,450** (Lowest Price) |
| Xác nhận lần 2 (preview trong form) | **0.836** ⇒ đúng món, cho phép bấm LIST |
| Bấm LIST | form đóng ngay, không có popup xác nhận thứ 2 ⇒ `sell: da LIST 1 armor` |
| Dry-run (auto_sell=off) | dừng đúng trước LIST, không bán |

Luồng đã cài: `sortStash()` (bấm SORT trước khi nhận giáp) → `collectReady()` (lưu icon theo **account**) →
đúc lò giáp tiếp → `sellArmorOnce(dryRun)` (AUCTION → SELL → cuộn đáy → quét 4 trang lên → tap ô →
verify form bằng preview ≥0.65 → LIST).

Ngưỡng: lưới **0.62** (giáp đúng 0.63–0.69; món khác loại cao nhất 0.55), preview **0.65** (đo 0.84).

## 1. Trả lời ngắn

**Có.** Không cần AI đọc ảnh: mỗi lần nhận đồ, app chụp và lưu **icon của đúng món đó**
(`files/ledger/<account>_<facility>.png`, cắt từ popup OBTAINED). Bán = dò icon đó trên lưới kho,
rồi bấm vào ô khớp — thuần template matching.

## 2. Bằng chứng đo được (2026-11-04, acc3, bản 0.4.0)

| Hạng mục | Kết quả |
|---|---|
| Màn SELL | đúng như người dùng mô tả: rail dọc **PURCHASE / SELL / RECORDS**; ô SELL ở (101..238, 224..332); lưới kho bên phải, header "SELECT AN ITEM TO LIST" |
| Vị trí giáp | **ở trang cuối cùng của kho** (ô to 2×2, hiện `95.0/95.0`), đúng như người dùng nói |
| Nhưng | acc2 thì cuối kho là **đạn/medkit**, không có giáp ⇒ không thể chỉ nhìn "cuối kho", phải quét cả kho |
| Match icon giáp | **0.690** tại (1926,554) — crop trùng khớp icon ledger |
| Ứng viên nhì | 0.671 tại (1370,434) — **cũng là chính món giáp đó** (bản sao thứ 2, "Elite Vest Ahsarah") |
| Món khác loại | "PremVest" chỉ **0.552**; các ô khác ≤ 0.47 |
| Độ sáng ô | ô giáp ~70 (sáng); ô khoá/mờ thấp hơn rõ rệt |

Ảnh bằng chứng: `.recon/auction-2026-11-04/cand_0_0.69.png` (ô đúng),
`.recon/auction-2026-11-04/cand_2_0.55.png` (món khác loại), `probe_sell_acc3.png` (trang cuối kho).

**Kết luận kỹ thuật:** icon matching định vị đúng, nhưng ngưỡng cũ 0.72 là **quá cao** (đúng chỉ 0.69),
và khoảng cách với món khác loại chỉ ~0.14 ⇒ phải có bước xác nhận thứ hai, không được bán chỉ vì "score cao nhất".

## 3. Kế hoạch bán (1 món, đúng món vừa đúc)

**Điều kiện chạy:** chỉ facility `armor`, chỉ ngay sau khi `collectReady()` nhận giáp xong
(trước khi đúc lò giáp tiếp theo). Không bán gì khác.

1. **Chụp identity**: icon 190×190 từ popup OBTAINED + lưu kèm account (`ledger/<account>_armor.png`).
   Hiện file chỉ theo facility nên acc2/acc3 ghi đè lẫn nhau — phải sửa.
2. **Vào chợ**: về lobby → tab AUCTION (786,996) → rail SELL (170,278) → xác nhận header
   `auction_select` trước khi làm gì tiếp.
3. **Quét kho**: cuộn từ đầu tới cuối, mỗi trang chấm điểm icon ở 9 scale (0.55–2.0) như hiện tại.
   Ghi lại **tất cả** ứng viên ≥ 0.55 kèm toạ độ, độ sáng ô, trang.
4. **Chọn**: ưu tiên ứng viên **cuối cùng** (món mới nhận nằm ở cuối) trong nhóm có score ≥ `T_best - 0.08`;
   bỏ ứng viên ô tối (khoá) hoặc ô không đúng cỡ ô lớn (giáp chiếm 2×2).
5. **Mở form**: tap ô → xác nhận form LIST mở (`btn_list` anchor).
6. **Xác nhận lần 2**: ảnh preview lớn trong form phải khớp icon ledger với score **cao hơn** (ảnh to, sạch);
   Quantity = **1**; giá pre-fill = Lowest Price.
7. **Bấm LIST** → xác nhận popup/`SLOTS n/9` tăng → về lobby → vào lại BLACK SITE.
8. **Ghi sổ**: `pending_sell` = account + hash icon + thời điểm; chỉ xoá sau khi xác nhận đã list.
   Nếu lỗi giữa chừng: lần sau **không** bán lại (tránh bán 2 lần), chỉ log + để người dùng kiểm tra.

**Dừng & không bán khi:** không có ứng viên ≥ 0.62; ô tốt nhất bị tối; form LIST không mở;
preview trong form không khớp; hoặc có ≥ 2 ứng viên **khác icon** cùng điểm cao (không phân biệt được).

**Chế độ:** `auto_sell=false` mặc định ⇒ chạy dry-run: đi hết các bước tới trước nút LIST, chụp ảnh + log
"would list <score> tại (x,y)", rồi thoát. Bật thật sau khi người dùng xem 2–3 lần dry-run.

## 4. Quyết định đã áp dụng (theo yêu cầu người dùng)

1. **Giá**: không chỉnh gì — game đã điền sẵn giá thấp nhất (Lowest Price); chỉ bấm LIST.
2. **Số lượng**: **1** món/lần (form mặc định 1/N).
3. **Không chắc** (score thấp / preview không khớp): **dừng, không bán**.
4. Bán **ngay trong lượt login** vừa nhận giáp (sau khi đúc lò giáp tiếp), thêm ~2 phút/lần.

## 5. Đã làm sẵn / còn lại

**Đã làm:**
- `sortStash()` — vào AUCTION → SELL → bấm **SORT** trước khi nhận giáp, để món mới luôn nằm cuối kho
  (đúng ý người dùng: kho có ô trống ở đầu thì món mới sẽ fill vào đó).
- Icon ledger **theo account** (`<account>_armor.png`) — acc2 giáp tím, acc3 giáp vàng Elite Vest.
- `sellArmorOnce(dryRun)` + `formShowsItem()` (xác nhận bằng preview lớn trong form).
- Bridge: `sell` (có `account`), `auto_sell on|off`, `alarm_on/off`; UI có nút **AUTO BÁN GIÁP: BẬT/TẮT**.
- Không bao giờ bán lò khác armor (`sellForTest` từ chối facility ≠ armor).

**Còn lại:**
- Popup xác nhận sau LIST: lần chạy thật **không xuất hiện** (form đóng ngay). Nếu game update thêm popup,
  code đã có nhánh bấm `compliance_ok` (nút xanh) và nếu không thấy thì dừng, không bấm bừa.
- Chưa có sổ cái chống bán trùng nhiều lượt (mỗi lần chỉ bán 1 món gắn với 1 lần collect, nên rủi ro thấp).
- Chưa xử lý trường hợp kho đầy slot listing (9/9) — khi đó LIST sẽ báo lỗi; cần theo dõi log.
