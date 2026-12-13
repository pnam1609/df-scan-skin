# Skin market — khảo sát UI thật (2026-11-04/05)

Thiết bị bd0f2bac 2400x1080, acc2, bản 0.4.0-blacksite. Ảnh trong `.recon/market-2026-11-04/`.

## Luồng đã đi được (không mua gì)

1. **Lobby → MARKET** (top bar, real ~**(1300,76)**).
2. MARKET có rail dọc 3 ô: **MANDELBRICK** / **DELUXE CRATE** (skin cao cấp) / **DELUXE CHARM**.
   Ô DELUXE CRATE ở real ~**(170,277)** (ô rộng x≈103..250; tap x=92 là ra ngoài nên trước đó không ăn).
3. **DELUXE CRATE**: danh sách skin bên trái (mỗi dòng: tên + ảnh + tag "Deluxe"), **FILTER** ở
   real ~**(422,225)**, nút **PURCHASE** ở real ~**(2106,986)**.
4. **FILTER (popup)**: Season dropdown; **View** (Owned / Not Owned); **Tier** = 4 icon kim cương
   (cam / tím / xanh dương / xanh lá) — chọn **cam** (real ~**660,480**); **Type** (Rifle/SMG/Shotgun/
   LMG/MR/SR/Pistol); **OK** real ~**(1200,880)**. Sau khi OK, nút đổi thành "FILTER APPLIED".
5. Chọn 1 skin (real ~**440,355** cho dòng đầu) → **PURCHASE** → màn **danh sách listing**:
   - **FILTER** real ~**(420,132)** → **right drawer** với:
     - **PRICE RANGE** (slider, min hiện 2,050 — max 9,999,999)
     - **RARITY**: All Rarities / **Elite** / **Superior**  ← chọn **Superior**
     - **CONDITION**: All / S / A / B / C
     - **RESET** / **CONFIRM** (real ~**2140,1020**)
   - **Dropdown 1** real ~**(919,135)**: `All` / `Displayed Only` / `Hide Displayed`  ← người dùng muốn **Displayed Only**
   - **Dropdown 2** real ~**(1250,135)**: `Default` / `Rarity ↑` / `Rarity ↓` / **`Price ↑`** / `Price ↓` /
     `Condition ↑` / `Condition ↓`  ← chọn **Price ↑**
   - **Refresh** real ~**(1604,135)**
   - **Grid 2 cột × 3 hàng**, phân trang `Page 1` với `‹ ›` real ~(777,992) / (1163,992)
   - Mỗi ô: **tên súng** ở trên, ảnh ở giữa, **"<Rarity> | <S/A/B/C>"** ở dưới-trái, **giá** ở dưới-phải
     (vd `Elite | S` … `17,000`). Panel phải hiện ID / Rarity / Condition / Elimination Count /
     **Remaining: 24m 52s** (khoá 30 phút trước khi mở bán).

## Hệ quả cho thiết kế

- Game **tự** có filter Rarity và sort **Price ↑** ⇒ chỉ cần đọc vài ô đầu trang 1, không phải cuộn.
- `Displayed Only` = các listing đang trong 30 phút khoá (đúng như người dùng mô tả).
- Giá hiển thị dạng `3,450` (có dấu phẩy) ⇒ đọc bằng template chữ số rồi bỏ dấu phẩy.
- Tên súng: nếu **không OCR chữ**, cách chắc chắn là **gửi ảnh crop của ô** (có sẵn tên + giá) kèm caption.

## Đề xuất v1

1. Vào MARKET → DELUXE CRATE → FILTER tier cam → OK.
2. Lặp từng skin trong list (scroll khi cần): chọn skin → PURCHASE.
3. Lần đầu: FILTER drawer → Rarity = Superior → CONFIRM; dropdown1 = Displayed Only;
   dropdown2 = Price ↑. (Các lần sau kiểm tra lại nhãn, nếu đã đúng thì thôi.)
4. Đọc từng ô: **giá** (digit OCR, bỏ dấu phẩy) — nếu < 4000 thì:
   - chụp crop ô (tên + ảnh + rarity/variant + giá),
   - gửi Telegram **photo + caption** `giá 3,450 · Superior | S`, kèm tên group/account.
5. Chống trùng: lưu `skin_seen` = hash(tên skin trong list hoặc index) + giá; mỗi **loại skin**
   chỉ gửi 1 lần (đúng yêu cầu "1 loại skin quét ra được sẽ gửi 1 lần").
6. Lịch: quét 30 phút/lần, **serialize** với đúc đồ — chạy sau khi đúc xong, cùng 1 lần login;
   nếu không có wake đúc nào trong 30 phút thì đặt alarm riêng cho lần quét.

## Đã chốt & đã chạy thật (23:53 2026-11-04)

- Telegram: bot `@DFScanSkinBot`, group **`-5398536045`** ("Delta force skin scan"). Token/chat lưu trong
  prefs app (`tg_token`, `tg_chat`), không nằm trong source.
- Chốt với người dùng: **ảnh crop ô + caption**, **Displayed Only**, **chỉ acc2**, **rarity = Elite**
  (ban đầu tôi hiểu là Superior — SAI; drawer rarity có **2 cột**: hàng 1 [All Rarities | **Elite**],
  hàng 2 [Superior]; toạ độ đúng của Elite là **(2020, 452)**).
- Kết quả chạy thật: `skin scan: quet 15 skin, gui 1 tin` (một listing Elite giá **2.300** → ảnh + caption
  đã tới group). Thời gian ~10 phút/lượt (15 skin × ~25s).
- Lịch: `skin_enabled` bật; `skin_last` = lần quét gần nhất; wake kế tiếp = min(nhóm lò, skin_last + 30 phút);
  quét chạy **sau khi đúc xong, cùng 1 lần login** (không chạy song song 2 timer).
- Bridge mới: `tg_set token= chat=`, `tg_test`, `skin_scan`, `skin_on`, `skin_off`, `skin_seen_clear`.

### Bài học

- 2 tin đầu tiên gửi nhầm rarity Superior vì tôi tap vào "All Rarities" (ô trái hàng 1). Đã sửa và
  `skin_seen_clear` để quét lại; 2 tin đó là false-alarm, có thể xoá tay trong group.
- Mỗi lượt quét ~10 phút ⇒ với chu kỳ 30 phút vẫn ổn, nhưng nên giữ 15 skin/lượt (3 trang × 5 dòng).

