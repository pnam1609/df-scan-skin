# Bổ sung K437 và sửa xác nhận focus M7 — 10/11/2026

## Phạm vi tài khoản

Người dùng chọn **tạm bỏ qua acc3** sau khi Garena hiện CAPTCHA. Đã đặt `enabled=false` cho acc3 trong cấu hình runtime của app và `forge-bot/accounts.json`. Giữ nguyên thông tin đăng nhập, tên, số lượng tài khoản và các timer đã lưu. Scheduler và vòng chạy dùng cờ này để bỏ qua acc3; acc2 tiếp tục chạy chế tác và scan skin.

## K437 trở thành skin cần quét thứ 15

Người dùng xác nhận Tier V vừa thêm K437 ở đầu danh sách. Vì vậy K437 được thêm vào bộ mã bắt buộc, thay cho việc chỉ lưu ảnh như một mục chưa nhận diện:

- `FlowEngine.kt`: bộ quét có 15 mã. Tiến độ, điều kiện hoàn thành, kết quả scan, kiểm tra verify và số ảnh verify lấy từ `SKIN_ORDER.size`. Summary ghi thêm `requiredCodes` và `requiredCount` để kết quả có ngữ cảnh bộ mã của lượt chạy.
- `skin_limits.json`: thêm K437 với alert S/A/B/C đều **4.000**, report **8.000**. Các giá trị có thể chỉnh riêng theo grade như các khẩu khác.
- `assets/skin_strip/K437.png`: mẫu tên lấy đúng vùng `(272,192) → (945,240)` trên ảnh listing K437 thực tế.
- `SkinIdentity.loadStrips()`: bổ sung mẫu đóng gói trong APK làm fallback. Mẫu cùng mã đã hiệu chỉnh trong thư mục external vẫn được ưu tiên. Không giảm ngưỡng nhận diện tên.
- `SkinData.buildReport()`: K437 đứng đầu thứ tự section báo cáo, trước MK4. `nameOf()` đã hỗ trợ mã chữ bằng fallback sẵn có nên không cần thêm ngoại lệ; không đổi cách lọc hoặc ngưỡng report.

Nhánh lưu ảnh mục chưa nhận diện vẫn hữu ích nếu game thêm một skin khác trong tương lai. Mục chưa nhận diện không được tính vào số mã hoàn thành và không phát sinh alert/report; thiếu mã bắt buộc vẫn báo lỗi.

## Nguyên nhân và cách sửa lỗi focus M7, M250/MP7

Lượt chạy trước dừng ở M7 dù ảnh cho thấy viền trắng đã chọn đúng hàng. Kiểm tra bằng chính Kotlin production trên Android xác nhận:

| Dữ liệu | Trước sửa | Sau sửa |
| --- | --- | --- |
| Focus M7 | Đúng hàng Y=728 | Đúng hàng Y=728 |
| Điểm đối chiếu chữ M7 trước/sau chọn | 0,9313819688642033 | 0,9998574123315911 |
| `sameWindowWithAnchors` | false | true |
| Dịch chuyển cửa sổ | 0 | 0 |

Nguyên nhân nằm ở cách cắt chữ để tạo signature. Dòng pixel thưa ở phần chân chữ M7 có 4 pixel trắng trước khi chọn và 8 pixel sau khi chọn. Điều kiện cũ cần ít nhất 5 pixel trắng mỗi dòng, nên chiều cao vùng chữ đổi từ 18 sang 19 pixel. Việc co giãn hai vùng có chiều cao khác nhau làm điểm đối chiếu giảm dưới ngưỡng 0,94.

Thay đổi đầu tiên tại `SkinListVision.textSignature()` cho dòng thuộc glyph chỉ cần ít nhất **2 pixel trắng**. Thay đổi này sửa được cặp M7 trên, nhưng **chưa đủ để giải quyết mọi lần đổi focus**. Lượt native tiếp theo `1794298511115` dừng ở 5/15 khi chọn M250: hàng MP7 vừa mất focus đổi điểm bắt đầu vùng chữ 1 pixel. Vì phép xác nhận kiểm tra cả cửa sổ, thay đổi của hàng MP7 làm cửa sổ bị từ chối dù M250 đã được chọn đúng.

Bản sửa cuối giữ signature cắt thích ứng cho kiểm tra ổn định và đối chiếu chuyển động. Mỗi hàng có thêm `focusSignature` từ vùng chữ cao 24 pixel, bắt đầu tại `barY + 4`, chỉ dùng để đối chiếu lần đổi focus:

- `sameWindowWithAnchors()` giữ kiểm tra số hàng và sai số Y; cần ít nhất hai hàng lân cận không đổi focus, có signature gốc đạt ngưỡng mạnh. Fallback chỉ áp dụng cho hàng có trạng thái focus thay đổi, không cho một hàng bất kỳ thay nội dung.
- `focusSimilarity()` lấy kết quả phù hợp của signature gốc hoặc signature focus. `FlowEngine` dùng hàm này khi xác nhận hàng vừa chọn, cùng kiểm tra viền focus duy nhất và tọa độ hàng.
- Các ngưỡng nhận diện tên, đối chiếu chuyển động và focus không giảm. Signature focus không được dùng để thay signature chuyển động trong `overlapShift()`.

Thử nghiệm thay toàn bộ signature bằng vùng cao cố định đã làm hỏng 4 cặp cuộn lịch sử, nên cách đó không được áp dụng. Fallback giới hạn ở chuyển trạng thái focus giải quyết hiện tượng cắt chữ mà không đổi hợp đồng đối chiếu cuộn.

Kết quả Android trên cùng cặp MP7 mất focus/M250 được chọn:

| Dữ liệu | Trước fallback focus | Sau fallback focus |
| --- | --- | --- |
| Signature gốc MP7 Y=621 → 622 | 0,9365685291666331 | 0,9365685291666331 |
| `focusSimilarity` | Chưa có | 0,9998117565613521 |
| `sameWindowWithAnchors` | false | true |
| Dịch chuyển cửa sổ | 0 | 0 |

Giá trị signature gốc giữ nguyên cho thấy bản sửa không thay đổi dữ liệu dùng để đo chuyển động; chỉ bước xác nhận đổi focus dùng thêm bằng chứng phù hợp.

## Xác nhận lobby và màn tổng kết mùa

Đường chạy scan thủ công đã dùng cùng điều kiện lobby gồm PREPARE và tab BLACK SITE tại vị trí đã hiệu chỉnh; sau đăng nhập cần hai frame lobby ổn định trước khi tiếp tục. `backToLobby()` cũng dùng hai dấu hiệu này.

Ảnh loading cuối lượt lỗi trả về null với cả matcher cũ lẫn mới. Bằng chứng này chưa chứng minh matcher cũ nhận sai ảnh loading; thay đổi trên thống nhất và làm rõ điều kiện sẵn sàng, tránh kết luận quá mức về nguyên nhân frame chuyển tiếp.

`LoginVision.seasonContinueButton()` chỉ trả nút Continue khi cùng thấy tiêu đề **FINAL RANK** và dòng **Press to Continue**. Helper được dùng ở bước mở game và sau submit đăng nhập để xử lý màn tổng kết mùa đã gặp trong ảnh lỗi. Mẫu không chứa số mùa hoặc hình cấp bậc thay đổi.

## Kiểm tra đã hoàn thành

- Kotlin production của `SkinIdentity`: 14 mã cũ vẫn đúng, K437 đúng trên hai ảnh thực tế, ảnh trống vẫn chưa nhận diện; fallback đóng gói và ưu tiên mẫu external đều pass. Android xác nhận K437 và ngưỡng alert/report đúng.
- Kotlin production của `SkinData`: K437 dùng tên fallback đúng và xuất hiện section đầu dù ledger ghi MK4 trước; report nhận giá 7.500, loại giá bằng ngưỡng 8.000, giữ nguyên toàn bộ cấu hình/ngưỡng sau khi tạo báo cáo. Kết quả: `artifacts/2026-11-10-stalled-automation/k437-report-results.txt`.
- Corpus 37 ảnh danh sách: số hàng, trạng thái focus và clipped được giữ; 6 ảnh có Y thay đổi 1 pixel, nằm trong sai số hình học hiện có. Cả 10 cặp cuộn và 14 cặp focus lịch sử đều pass. Cặp M7 lỗi đã pass lại trên Android với số liệu trong bảng.
- Fallback focus cuối: 25 frame lịch sử giữ nguyên signature chuyển động và hình học so với bản min-2; 10 cặp cuộn và 14 cặp focus vẫn pass, cửa sổ bị dịch bị loại, đối chiếu sai hàng cao nhất khoảng 0,92273 vẫn dưới 0,94. Cả cặp M7 và cặp MP7/M250 mới đều pass; cặp mới đã được xác nhận bằng Android.
- Matcher tổng kết mùa: ảnh thật và trường hợp dịch vị trí pass; 16 ảnh màn khác, chỉ có tiêu đề hoặc chỉ có dòng Continue đều bị loại.
- Matcher lobby hai dấu hiệu: nhận đúng lobby hiện tại/lịch sử, loại loading, provider login và tổng kết mùa.

Bằng chứng chính:

- `artifacts/2026-11-10-stalled-automation/focus-before-fix-native.json`
- `artifacts/2026-11-10-stalled-automation/focus-after-fix-native.json`
- `artifacts/2026-11-10-stalled-automation/focus-glyph-regression-results.txt`
- `artifacts/2026-11-10-stalled-automation/m250-focus-before-fix-native.json`
- `artifacts/2026-11-10-stalled-automation/m250-focus-after-fix-native.json`
- `artifacts/2026-11-10-stalled-automation/focus-secondary-production-results.txt`
- `artifacts/2026-11-10-stalled-automation/k437-identity-results.txt`
- `artifacts/2026-11-10-stalled-automation/k437-native-identity.json`
- `artifacts/2026-11-10-stalled-automation/season-vision-results.txt`
- `artifacts/2026-11-10-stalled-automation/lobby-vision-results.txt`

## Sửa mất dấu hàng sau cuộn và thanh tên Vector bị bỏ sót

Lượt native `1794299623807` đã đi qua 13/15 mã và dừng khi mở lại QBZ95. Ở cửa sổ 9, QBZ95 tại Y=690 và SCARH tại Y=870 đã xử lý xong. Sau chuyển động được đo là −189 pixel, cửa sổ 10 nhận các hàng Y=321, 501, 681; vị trí QBZ95 dự kiến là 501 nhưng nhãn đã biết không được giữ, nên app mở lại listing QBZ95 và dừng theo guard chống trùng. Summary ghi `opened=14`, `duplicateOpens=1`, `completed` gồm 13 mã. Lượt này không được tính là pass.

Không có ảnh cửa sổ trước/sau cuộn của chính lần mất nhãn được lưu ở chế độ production, nên chưa đủ bằng chứng để quy chính xác lần mất nhãn QBZ95 cho một nhánh duy nhất. Hai điểm yếu trong code đã được xác định: map dùng index của cửa sổ trong khi frame sau BACK có thể bỏ sót hàng, và từng nhãn đã biết tiếp tục bị lọc bằng signature riêng dù chuyển động toàn cửa sổ đã được xác nhận. Chênh lệch raster có thể khiến một hàng đúng bị bỏ nhãn; việc đếm/index hàng không phải danh tính vật lý của nó.

`FlowEngine.scanSkins()` hiện lưu nhãn theo tọa độ Y đã quan sát. Sau một chuyển động được `overlapShift()` xác nhận bằng ít nhất hai anchor có thứ tự, toàn bộ tọa độ đã biết được dịch theo cùng độ dịch đo được, kể cả tọa độ đang ngoài màn hình hoặc thanh tên tạm thời không được phát hiện. Hàng mới chỉ nhận nhãn khi có một tọa độ đã biết nằm trong sai số 4 pixel. Không suy tên từ số thứ tự tuyệt đối trong danh sách.

Cửa sổ bất biến đầu trang là cơ sở đo trước/sau cuộn; frame cuối sau BACK không còn thay index cho map đó. Trước khi cuộn, app xác nhận frame quay về không tự dịch quá 2 pixel. Sau cuộn phải đo được chuyển động đi xuống danh sách; cuối danh sách, chuyển động ngược, vị trí ghép không duy nhất hoặc hai mã cùng vị trí đều báo lỗi. Khi mở kiểm tra lại một hàng trong `verifySkips`, nhãn được đặt lại tại tọa độ vừa xác nhận và xóa tọa độ cũ trong sai số để không tạo hai key cho cùng hàng. Log SCROLL ghi cả hàng trước/sau và map nhãn trước/sau để có thể truy nguyên lượt tiếp theo.

Ảnh sau BACK còn cho thấy Vector thật ở Y=861 dù `SkinCode.barRanges()` chỉ trả ba thanh tên. Pixel của thanh Vector bị chữ chia thành ba đoạn nâu Y=861–871, 874–880 và 883–890, dài 11/7/8 pixel. Code cũ loại mọi đoạn dưới 14 pixel trước bước nối đoạn, nên cả ba đoạn bị bỏ. Bản sửa nối các đoạn theo khoảng cách tối đa 6 pixel trước, rồi áp lại điều kiện chiều cao 14 pixel. Chúng trở thành đúng thanh 861–890; giữ nguyên tiêu chí màu và khoảng nối.

Kiểm tra Kotlin production trên ảnh thật khôi phục hàng Vector Y=861 và giữ nguyên ba hàng cũ. Corpus 41 ảnh lịch sử/hiện tại/màn khác giữ nguyên mọi hàng đã phát hiện, signature, focus và clipped; hai ảnh lịch sử `window_9.png`/`focus_12.png` cũng khôi phục thanh cuối thật tại Y=927. Không có hàng mới trên các ảnh negative. Android xác nhận lại danh sách gồm bốn hàng 321, 501, 681, 861, lưu tại `artifacts/2026-11-10-stalled-automation/vector-bars-fixed-native.json`.

Test `.recon/nov10-login-stall/check_unknown_listing.py` trích trực tiếp lookup tọa độ, nhánh phân loại, cập nhật tọa độ và carry từ source mới: PASS giữ nhãn QBZ95 khi signature riêng yếu nhưng chuyển động đã biết, giữ tọa độ ngoài màn hình, hàng tạm mất xuất hiện trở lại, re-snap trong verify không nhân đôi key; tọa độ mơ hồ và hai mã cùng vị trí đều bị loại. Test cũng giữ kiểm tra thiếu mã bắt buộc, mismatch và trùng ngoài dự kiến. Phần UI/filter/network bên trong nhánh skin đã biết dùng spy; đây là kiểm tra quyết định/tracking, không thay thế lượt game đầy đủ. Bằng chứng:

- `artifacts/2026-11-10-stalled-automation/skin-failed-1794299623807/summary.json`
- `.recon/forge-optimization/check_bar_merge_production.py`
- `artifacts/2026-11-10-stalled-automation/bar-merge-production-results.txt`
- `.recon/nov10-login-stall/unknown-results.txt`

## Trạng thái lượt chạy đầy đủ

**Lượt scan native `1794300500051` trên acc2 đã hoàn tất 15/15.** Đây là scan bình thường có filter và đọc giá, không phải verify-only hay review-only. Summary ghi:

- `requiredCodes` khớp chính xác `completed`, theo thứ tự từ K437 đến M4A1.
- `opened=15`, `duplicateOpens=0`, `skipped=22`: mỗi khẩu chỉ mở listing một lần; 22 hàng gặp lại ở vùng cuộn chồng được bỏ qua trước khi mở.
- Filter Collection chỉ Tier V đã xác nhận; tổng thời gian 415.199 ms, khoảng **6,9 phút**.
- `alerts=0` trong lượt này. M7 C giá 8.000 bằng ngưỡng alert riêng 8.000 nên không cảnh báo, nhưng đủ điều kiện report dưới 15.000. SCARH C giá 2.050 dưới ngưỡng 4.000 được ghi `ALREADY_ATTEMPTED`: lần gửi trước có trạng thái `UNCERTAIN` do timeout mạng nên app giữ khóa chống gửi lại. Lượt pass này không xác nhận một cảnh báo Telegram mới đã được giao.

Bằng chứng đầy đủ: `artifacts/2026-11-10-stalled-automation/scan15-pass-1794300500051/summary.json`. Các lượt `1794298511115` dừng 5/15 và `1794299623807` dừng 13/15 vẫn là các lượt lỗi trước sửa, không được tính là pass.

Snapshot runtime sau lượt pass tại `artifacts/2026-11-10-stalled-automation/scan15-runtime-check.json` xác nhận acc2 bật, acc3 tắt; automation, scan skin và auto-sell đều bật; add favorite tắt. Alarm đã đặt **16:00:47 10/11/2026**, scan kế tiếp **16:18:20 10/11/2026** (UTC+07).

**Workbench đã PASS trong lượt chạy từ alarm thật.** Kết quả và timer mới được ghi ở mục Xác nhận cuối sau alarm tự động bên dưới.

## Xác nhận cuối sau alarm tự động

Sau lượt scan production `1794300500051` đạt 15/15, root bật lại automation và chờ alarm thật, không gửi lệnh chạy chế tác thủ công:

- Android ghi nhận alarm `WAKE_FORGE` lúc **16:00:47.467 10/11/2026 +07:00**, reason `cluster`, `fullPass=false`.
- Sau bước chờ tải game 90 giây, pass tự động `1794301337581` chạy với **1 account**, chỉ `acc2: workbench`, `skinDue=false`. Acc3 không được đăng nhập.
- App tự logout phiên cũ, đăng nhập acc2, xử lý TOS/form/Register Later, nhận đồ Workbench, refill, PRODUCE và đọc timer mới 7h29m. Finish lưu **23:33:50 10/11**.
- Kết thúc lúc **16:04:25.741**: `attempted=1 completed=1 skipped=0 failures=`; acc2 đã logout. Đây là kết quả native từ alarm, không phải script bấm từng bước.
- Runtime cuối: `automation_enabled=true`, `skin_enabled=true`, `auto_sell=true`, `skin_add_favorites=false`; acc2 enabled, acc3 disabled. Credentials, tên và timer acc3 được giữ nguyên.
- Alarm tiếp theo **16:18:20 10/11**, reason `skin`, đúng 30 phút sau mốc bắt đầu scan **15:48:20**. Receiver hiện vẫn có bước tải game 90 giây trước khi gọi engine; giờ alarm không phải cam kết engine bắt đầu ngay cùng giây.

Đã xác nhận một lượt scan production 15/15 và một lượt chế tác tự động hoàn tất sau bản sửa. Chưa chạy hai lượt scan tự động cách nhau 30 phút trong lần kiểm tra này. Telegram có hai delivery trước đó timeout tại RESPONSE_HEADERS nên đã giữ UNCERTAIN, không tự gửi lại; không coi chúng là đã được Telegram xác nhận.

Bằng chứng bổ sung: `artifacts/2026-11-10-stalled-automation/final-runtime-check.json`, `craft-events-final.jsonl`, `automatic-final-pass.jsonl`, `scan15-pass-1794300500051/summary.json`. Kết quả cuối của lượt chế tác tự động ở mục này đã PASS.
