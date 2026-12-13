# Bug tracking Black Site — phiên 2026-11-04

Phạm vi: luồng chế tác trong **BLACK SITE** của app Android `fbot-bridge`
(`com.dfscan.fbotbridge`), tức phần "đúc đồ + nhận đồ + hẹn giờ" mà người dùng đang dùng.
Không bao gồm scan skin / AUCTION (đang keep lại).

Bản đã sửa: **0.4.0-blacksite** (versionCode 4), cài trên bd0f2bac ngày 2026-11-04.

## 1. Bằng chứng đã dùng để truy bug

| Nguồn | Nội dung |
|---|---|
| `adb pull /sdcard/Android/data/com.dfscan.fbotbridge/files/dbg/*` | 12 ảnh lỗi thật của phiên 2026-11-02 19:30–20:47 (no_craft_*, craft_open_*, ocr_fail_*, reorient_lost) |
| `shared_prefs/fbot_accounts.xml` | 6 finish time ghi sai của 11-02 (acc2/acc3) + 4 key legacy |
| Ảnh lịch sử trong `forge-bot/logs/` | `audit-bs-main.png` (11-01: 1 IDLE + 1 READY "!" + 2 BUSY), `cy-sel.png` (QUICK REFILL), `cy-produced.png` (Time Left + STOP), `quickrefill-02.png` (FILL ALL) |
| Đo offline (`forge-bot/*_2026_11_04.py`) | Toạ độ thật của từng vùng UI + điểm NCC của anchor/OCR trên chính các frame lỗi |
| Chạy live qua bridge | `probe` (login→lobby→BLACK SITE), `scan` (trạng thái 4 lò), `craft_state` (mở màn craft, không bấm PRODUCE) |

Các script đo/kiểm chứng nằm trong `forge-bot/`: `audit_2026_11_04.py`, `measure_2026_11_04.py`,
`measure_timers_2026_11_04.py`, `test_card_state_2026_11_04.py`, `measure_button_2026_11_04.py`,
`measure_popup_2026_11_04.py`, `verify_timer_ocr_new.py`, `gen_digit_templates_2026_11_04.py`.

## 2. Chuỗi nguyên nhân gốc (vì sao "nhiều bug" mà nhìn như một)

```
findYellowBadges thấy vòng cung vàng của icon cờ-lê trên lò ĐANG CHẠY
      → báo READY giả
      → mở craft screen của lò bận (nút IN USE, disabled)
      → tap nút hành động (2072,1028) không có tác dụng
      → "Time Left" OCR sai vùng nên null
      → ghi finish = now + duration ước lượng (7h30/9h/15h/18h)
      → scheduler ngủ tới giờ SAI → đồ đã xong nhưng không được nhận
```

Bằng chứng số học: lúc 20:47:38 ngày 11-02, card cyber ghi còn **02:11:53** (→ 22:59),
nhưng prefs lưu `acc3|cyber = 05:47:38` = 20:47:38 + **9h** (duration mặc định của cyber).
Tương tự `acc2|workbench = 04:11:42` (+7h30), `acc2|pharmacy = 14:42:37` (+18h).
Trong khi đó workbench/pharmacy/armor **đọc đúng** vì rơi vào nhánh OCR card (không đi qua craftFlow).

## 3. Danh sách bug và trạng thái

| # | Mức | Bug | Bằng chứng | Cách sửa | Trạng thái |
|---|---|---|---|---|---|
| B1 | P0 | READY giả: `findYellowBadges` bắt vòng cung vàng của icon cờ-lê trên lò đang chạy | Frame 20:47: cyber có cluster vàng 156px tại (349,464) = cung cờ-lê; anchor `badge_ready` = 0.998 trên "!" thật, ≤0.55 trên lò bận | Thay heuristic màu bằng anchor `badge_ready` ≥0.85 trong vùng góc trên-phải card | ✅ |
| B2 | P0 | Ghi đè timer thật bằng duration ước lượng khi không đọc được timer | prefs: `acc3|cyber` +9h, `acc2|workbench` +7h30, `acc2|pharmacy` +18h so với card | Chỉ ghi finish **sau khi xác nhận craft đã bắt đầu**; đọc timer từ card; không đọc được → hẹn xem lại 45 phút (`markRecheck`) | ✅ |
| B3 | P0 | Vùng OCR "Time Left" trên craft screen sai hoàn toàn | Code đọc (2090,868)-(2250,916); thật là x=2033–2154, y=898–930 | Bỏ đọc timer trên craft screen; nguồn sự thật là timer trên card BLACK SITE | ✅ |
| B4 | P1 | `runs.size != 8` quá cứng: icon cờ-lê lọt vùng + dấu ":" rộng 1–2px | Cùng frame: cyber/pharmacy 9 run → null; workbench/armor 8 run → OK | Band-finding chặt hơn + quét mọi cửa sổ 8 run theo hình dạng `DD:DD:DD`, chọn cửa sổ điểm cao nhất | ✅ |
| B5 | P0 | Không có guard "nút hành động không bật" → tap mù vào màn IN USE/STOP | `craft_open_cyber.png` nút IN USE (disabled, y 961–1004) trong khi code tap y=1028; `no_craft_*` là màn UPGRADE | `actionButton()` chỉ trả về nút **xanh** (4682–5254 px khi bật, 0 px khi IN USE/STOP); tap tâm nút; không xanh → thoát, không tap | ✅ |
| B6 | P0 | Không xác nhận popup FILL ALL trước khi tick/mua | `findCheckboxes` quét (400..520, 220..780) trùng danh sách blueprint; tap tổng tiền (1200,877) vô điều kiện | `fillAllOpen()` = nút tổng giá xanh (3417 px trên popup, 0 px ở mọi màn khác); chỉ tick/bấm khi popup thật | ✅ |
| B7 | P1 | Popup Season Pass che lobby sau login → login bị coi là thất bại | Log 17:00 "login acc2 khong len lobby" + ảnh lobby có popup SEASON PASS; đóng X → `probe` thấy lobby | `closeModalX()` (X góc trên-phải) trong vòng chờ lobby/login, trong run_all và probe | ✅ |
| B8 | P1 | `scheduleNext` không clamp: finish trong quá khứ → alarm bắn liên tục | Prefs có 6 finish đã quá giờ; re-arm lúc 17:01 hẹn 17:06 ngay | Clamp `[now+5m, now+4h]` (`ForgeScheduler.scheduleAt`) | ✅ |
| B9 | P1 | WakeReceiver không gán `BridgeService.engine`; service chết → im lặng, mất lịch | `fstatus` rỗng sau wake; code cũ chỉ `runAllAccounts` rồi schedule | Gán `svc.engine`; service null → hẹn lại 5 phút; `finally` luôn `scheduleNext` | ✅ |
| B10 | P1 | Không re-arm sau reboot/update | Log 17:01:47 "boot/update — re-arm schedule" (mới) | `BootReceiver` + `RECEIVE_BOOT_COMPLETED` + `MY_PACKAGE_REPLACED` | ✅ |
| B11 | P1 | Nút DỪNG không dừng bot; log UI luôn rỗng; status nối chuỗi mỗi onResume | Code cũ: `FlowEngine(BridgeService.instance).stopRequested = true` (instance mới) | Dùng `instance.engine`; ticker 2s; `onPause` hủy; status dựng lại từ đầu | ✅ |
| B12 | P0 | BACK mù làm thoát game (thiếu xác thực màn hình trước tap) | `reorient_lost.png` = màn hình chính điện thoại (11-02 10:47) | `identify()` từ **một** frame trước mỗi hành động; luôn CANCEL popup "Exit the game?"; craft/upgrade/obtained/fillall là màn hợp lệ | ✅ |
| B13 | P2 | `rootInActiveWindow == null` bị coi là "điện thoại đang được dùng" → dừng run oan | Guard cũ: `?: ""` rồi so sánh với package | null = không rõ, chỉ dừng khi package khác thật | ✅ |
| B14 | P1 | `openCraftScreen` chờ quá ngắn (3.5s + 2.5s) → no_craft dù anchor khớp 1.000 | `no_craft_cyber/armor.png` là màn UPGRADE, `btn_goto_prod` = 1.000 trên chính 2 frame đó | Vòng lặp 2 lượt, `waitAnchor` 5–8s, `craft_filters` hạ ngưỡng 0.85→0.80 (điểm thật 0.863) | ✅ |
| B15 | P2 | `Vision.findIn` pad = nửa template → trạng thái card lọt sang card bên cạnh | Vùng card cách nhau ~10px, pad tới 52px | Thêm tham số `pad`, card scanner dùng `pad = 0` | ✅ |
| B16 | P0 | OCR đọc sai chữ số: 3→9, 8→6 | `13:50:31` → `19:50:91`; `03:27:25` → `09:27:25`; live `08:53:46` → `06:54:07` | Bổ sung 66 template glyph cắt từ frame đã biết text (11-01, 11-02, live) → đọc đúng 6/6 offline, 4/4 live | ✅ |
| B17 | P2 | Prefs timer có thể ném khi JSON hỏng; `apply()` mất dữ liệu nếu process chết | Code cũ `o.getLong(k)`, `apply()` | `opt` + lọc legacy + `commit()` | ✅ |
| B18 | P3 | versionCode không tăng → không biết bản nào đang cài | `dumpsys` luôn versionCode 1 | versionCode 4, versionName 0.4.0-blacksite | ✅ |
| B19 | P1 | BACK trong lúc game đang load → bật popup "Exit the game?" (3 lần liền ở đầu mỗi account) | Log 16:57 & 17:18: "man hinh la — bam BACK de thoat" ×3 trước khi thấy màn login | Trong 90s đầu không BACK; nếu game không ở foreground thì mở lại game thay vì BACK | ✅ |
| B20 | P0 | OCR "8" vẫn thành "6" ngẫu nhiên dù đã thêm template | Cùng một card cyber: `scan` lần được 08:30:58, lần sau 06:30:44 (14 giây sau) | Chuẩn hoá **mọi glyph và template về lưới 16×24** rồi mới NCC (bỏ `Bitmap.createScaledBitmap` phụ thuộc resampler của máy); template tính vector 1 lần lúc load | ✅ |


## 4. Kiểm chứng live sau khi sửa (2026-11-04)

### 4.1 Chẩn đoán chỉ-đọc (`probe` / `scan` / `craft_state`)

1. `probe` (chỉ đọc): mở game → login acc2 → lobby → BLACK SITE.
   - Lần 1 thất bại vì popup Season Pass → đã sửa B7.
   - Lần 2: `screen=blacksite` + 4/4 lò đọc đúng trạng thái.
2. `scan` trên frame thật, đối chiếu ảnh chụp cùng thời điểm:

   | Lò | `scan` | Ảnh chụp card (17:05:05) |
   |---|---|---|
   | cyber | 08h51m57s | 08:51:34 |
   | workbench | 07h21m51s | 07:21:28 |
   | pharmacy | 06h12m10s | 06:11:47 |
   | armor | 02h11m47s | 02:11:24 |

   Lệch đúng 23 giây giữa hai lần đo ⇒ đọc đúng cả 4 timer (trước đây cyber bị đọc thành 06:54).
3. `craft_state workbench` (mở màn craft của lò đang bận, **không bấm PRODUCE**):
   `action=none(IN USE/STOP)` ⇒ guard B5 hoạt động: bot sẽ không tap vào nút chết.
4. `ForgeScheduler` tự re-arm sau khi cài bản mới (BootReceiver) và wake thật đã chạy
   luồng nhiều tài khoản (log "alarm fired — starting forge loop").
5. Sau khi đổi sang OCR chuẩn hoá 16×24 (B20): screencap 17:28 × `scan` cùng lúc

   | Lò | Ảnh chụp | `scan` | Lệch (giây chờ giữa 2 lần chụp) |
   |---|---|---|---|
   | cyber | 08:26:49 | 08:26:48 | −1 |
   | workbench | 06:56:43 | 06:56:25 | −18 |
   | pharmacy | 05:47:02 | 05:46:41 | −21 |
   | armor | 01:46:39 | 01:46:16 | −23 |

   Lệch tăng dần đúng theo thứ tự lò được quét (mỗi lò ~5s cho 2 frame đối chiếu),
   tức là **không còn lỗi đọc sai chữ số**.

### 4.2 Chạy thật end-to-end (wake 17:06 → 17:21)

Alarm do BootReceiver đặt lại tự bắn và chạy trọn chu kỳ 2 account:

```
=== account acc2 ===            (4 lò đang bận → chỉ reconcile timer)
lobby OK: acc2 → black site stable
cyber 6h44 / workbench 7h13 / pharmacy 6h3 / armor 2h3  → handled=0 → logged out
=== account acc3 ===            (4 lò đều READY "!")
cyber: READY (!) → collected (ledger saved) → insufficient=true btn=(2072,993)
       → FILL ALL: 3 checkbox → PRODUCE sau refill → card con 6h59m → finish ~00:17
workbench: READY → collect → refill 3 → PRODUCE → card 7h59m → finish ~01:18
pharmacy : READY → collect → refill 3 → PRODUCE → card 7h59m → finish ~01:19
armor    : READY → collect → refill 2 → PRODUCE → card 7h59m → finish ~01:20
handled=4 → logged out → scheduled wake at 19:18 (đúng min timer acc2 armor 19:16 + 90s)
loop result: hoan tat 2 account
```

Kết quả prefs sau lượt chạy (đều là giờ thật đọc từ card):

```
acc2|armor 04/11 19:16   acc2|pharmacy 23:17   acc2|cyber 23:56(*)   acc3|cyber 05/11 00:17
acc2|workbench 05/11 00:26   acc3|workbench 01:18   acc3|pharmacy 01:19   acc3|armor 01:20
```

(*) `acc2|cyber 23:56` là lần đọc sai 8→6 **trước khi** áp dụng B20; sau B20 cyber đọc 08:2x.
Đây cũng cho thấy hướng sai an toàn: đọc thiếu giờ ⇒ bot dậy sớm, thấy lò còn bận, đọc lại.

⇒ Chu trình **collect → quick refill → produce → đọc timer thật → ghi finish → hẹn wake kế tiếp**
đã chạy thật trên cả 4 lò, không có thao tác mua/huỷ sai nào ngoài refill dự kiến.

## 5. Requirement mới (2026-11-04): gom lò — 1 lần login cho cả nhóm

**Yêu cầu:** 4 loại lò đúc khác nhau; nếu các lò xong trong vòng ~15 phút thì **đợi lò cuối cùng
xong, login MỘT lần và đúc luôn cả nhóm**; bot chỉ được bấm đúng lò cần đúc, không login rồi đi
bấm từng lò để kiểm tra (dư thừa).

**Đã làm:**

| Thành phần | Thay đổi |
|---|---|
| `AccountsStore` | `groupWindowMs()` (mặc định **15 phút**, lưu prefs `group_window_min`), `wakeInfo()` lưu giờ + lý do báo thức |
| `ForgeScheduler.planNext()` | Gom timer **theo từng account**: các lò có giờ xong cách nhau ≤ window là 1 nhóm; wake = giờ xong **cuối cùng** + 90s. Chọn nhóm sớm nhất; nếu nhóm vượt quá 4h thì wake theo mốc 4h với `reason="cap"` |
| `WakeReceiver` | `reason="cap"` → quét lại toàn bộ 4 lò (self-check 4h); `reason="cluster"` → chỉ xử lý lò tới hạn |
| `FlowEngine.runAllAccounts(forceAll)` | `forceAll=false` (báo thức): lò **tới hạn** = có giờ xong ≤ now+3 phút hoặc chưa có timer. **Account không có lò nào tới hạn ⇒ KHÔNG login**. `forceAll=true` (CHẠY NGAY) ⇒ quét đủ 4 lò |
| `FlowEngine.runForgeInner(targets)` | Chỉ lặp và chỉ bấm đúng các lò trong `targets` |
| UI | thêm ô **"Gom lò (phút)"**, hiển thị **giờ báo thức + lý do** (nhóm lò / quét 4h / thử lại) |
| Bridge | thêm `plan` (xem kế hoạch gom nhóm) và `schedule` (arm lại + trả `wake_at`/`reason`); `run_all` nhận `force` |

**Kiểm chứng live sau khi làm (bản 0.4.0-blacksite):**

```
plan:
  gom lo trong 15 phut
  acc2: armor -> 19:18 04/11
  acc2: pharmacy -> 23:18 04/11
  acc2: workbench -> 00:28 05/11
  acc2: cyber -> 01:58 05/11
  acc3: cyber -> 00:18 05/11
  acc3: workbench+pharmacy+armor -> 01:22 05/11     <- 3 lò cách nhau 1 phút: 1 lần login
  ke tiep: acc2 armor 19:18 04/11 (cluster)

run_all force=false (khi chưa lò nào tới hạn):
  === runAllAccounts: 2 accounts, forceAll=false ===
  acc2: khong lo nao toi han — bo qua, KHONG login
  acc3: khong lo nao toi han — bo qua, KHONG login
  (0 lần login, 0 tap vào lò)

run_all force=true (quét đủ 4 lò, cả 2 account đang bận):
  acc2: cyber 8h12 / workbench 6h41 / pharmacy 5h31 / armor 1h31 — ranked, logged out
  acc3: cyber 6h28 / workbench 7h29 / pharmacy 7h30 / armor 7h31 — ranked, logged out
  scheduled wake at 19:18 (cluster)
```

**Hành vi chi tiết:**

- Lò trong nhóm đã xong nhưng bot dậy sớm (ước lượng lệch): card còn timer ⇒ nhánh BUSY **chỉ đọc
  timer, không bấm** ⇒ tự sửa giờ hẹn.
- Lò tới hạn mà vẫn bận (do bot vừa đúc): đọc timer, ghi lại, không đụng vào nút.
- Không đọc được timer: hẹn xem lại **45 phút** thay vì đoán (hướng sai an toàn: dậy sớm).
- Account không có lò tới hạn: bỏ qua hoàn toàn — không login, không logout, không tap.

## 6. Chưa kiểm chứng / còn lại

- **Auto-sell AUCTION** vẫn OFF (`auto_sell=false`), không thay đổi trong phiên này.
- Độ chính xác OCR: 4/4 đúng trên frame live; sai số còn lại (nếu có) chỉ là vài giây
  hoặc một chữ số lẻ, và cơ chế chọn "2 frame khớp nhau" + dậy sớm an toàn đã bù.
  Nếu gặp lần đọc sai, `dbg/ocr_fail_<lò>.png` được lưu để calibrate tiếp.
- Máy khóa màn hình / không có PIN → bot dừng (như thiết kế).
- Vùng timer/card đã khớp ở Lv.1, Lv.2, Lv.3 và cả trạng thái "Upgrading" của lò;
  nếu game đổi layout nữa thì phải calibrate lại bằng chính các script đo trong `forge-bot/`.
- Chưa quan sát trực tiếp một chu kỳ "cluster" thật (lần tới là 19:18 — chỉ 1 lò; nhóm 3 lò của acc3
  là 01:22). Logic đã kiểm bằng `plan` + `run_all force=false`, nhưng nên xem log 19:18 và 01:22.
