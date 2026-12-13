# Tổng hợp thay đổi trong chat — DFScanSkin / skin scan

Cập nhật ngày 09/11/2026. Phạm vi là app `fbot-bridge` (`com.dfscan.fbotbridge`). Tài liệu tổng hợp những sửa đổi trong chat, lý do sửa và bằng chứng đã có; việc viết summary không chạy lại app, scan hay Telegram.

## 1. Bài toán ban đầu

Flow mở lần lượt các hàng đang thấy, vào listing rồi mới nhận diện tên. Cửa sổ sau scroll chồng lên cửa sổ trước nên bot phải mở lại skin đã xử lý mới biết là trùng. Cách suy tên từ thứ tự hàng cũng không ổn vì mỗi swipe dịch chuyển khác nhau. OCR đọc được tên trên hàng chưa chứng minh hàng đó đang được chọn; trạng thái chọn được thể hiện bằng viền trắng.

Mục tiêu là đi đủ 14 skin, tránh mở listing trùng, dùng cùng điều hướng cho scan và verify, giữ đúng các bước lọc và gửi cảnh báo ngay khi đủ điều kiện.

## 2. Sửa điều hướng và chống mở trùng

Thêm `SkinListVision.kt` và sửa `FlowEngine.kt`:

- Đọc vị trí các hàng thực trên ảnh, lấy ảnh chữ của thanh tiêu đề và phát hiện viền trắng focus. Loại preview vũ khí đang chuyển động và viền chọn khỏi dấu hiệu so khớp chữ.
- Chờ callback gesture hoàn tất, sau đó chờ hai quan sát danh sách ổn định. Tránh swipe chồng nhau và dùng ảnh còn đang cuộn.
- Cuộn về đầu đến khi danh sách thật sự không đổi sau một swipe hoàn tất, thay cho 22 swipe cố định.
- Hàng mới được chọn bằng một tap nếu chưa focus; xác nhận viền trắng đúng hàng rồi mới tap PURCHASE một lần.
- Sau PURCHASE, chờ listing tải và nhận diện được tên, tối đa 10 giây. Tên skin thật vẫn được xác nhận từ listing.
- Sau khi xử lý thành công mới lưu mã skin cùng ảnh chữ của hàng vào dữ liệu completed của lượt chạy.
- Cuộn ngắn `800 → 640`; đối chiếu ít nhất hai hàng chung, có thứ tự, để đo độ dịch thực tế. Chỉ mang mã completed sang hàng có ảnh chữ và vị trí Y khớp với độ dịch đã xác nhận. Hàng đó được bỏ qua trước khi mở listing.
- Hàng bị cắt được để lại cho cửa sổ sau. Trường hợp vị trí mơ hồ hoặc mở trùng ngoài dự kiến thì dừng và giữ ảnh lỗi, không đoán tên từ số thứ tự và không tự quay home để quét lại từ đầu.

Điểm chính của cách sửa là đo trạng thái sau mỗi scroll và kiểm tra focus, không yêu cầu swipe phải dịch đúng một số hàng cố định. Các lượt thành công đã đi hết trong một lần mở danh sách, không cần home-restart giữa lượt.

Một lỗi raster khi focus VECTOR cũng được sửa: chấp nhận thay đổi nhỏ của ảnh chữ chỉ khi có đúng viền trắng, đúng vị trí hàng và ít nhất hai hàng lân cận vẫn khớp. Không dùng riêng hàng đang chọn để kết luận cả cửa sổ không đổi.

## 3. Gộp scan và verify vào một flow

Cả hai chế độ đi qua `skinScanManual()` → `scanSkins()`. Bỏ thuật toán điều hướng độc lập của `verifyPass`/`scanPass`; lệnh bridge được nối về flow chung.

| Chế độ | Hành vi |
| --- | --- |
| `skin_scan` | Điều hướng, filter từng skin, đọc giá, cảnh báo tức thời và ghi dữ liệu báo cáo |
| `skin_scan verify_only=true` | Cùng điều hướng/nhận diện; bỏ filter listing, đọc giá và ledger; chụp ô đầu trước filter để gửi proof |
| `verify_skins` | Alias tương thích của `verify_only=true` |
| `review=true` | Giữ ảnh/bằng chứng tại máy, không gửi Telegram và không ghi ledger |
| `verify_skips=true` | Chẩn đoán: cố ý mở những hàng dự kiến bỏ qua để đối chiếu; mặc định tắt |

Lý do gộp là để kết quả verify kiểm tra đúng điều hướng production. Sửa navigation một lần có hiệu lực cho cả scan và verify. `verify_send` chỉ gửi proof verify đã lưu, không điều khiển game hay chạy lại scan.

## 4. Sửa các bước filter

- Bổ sung `applyCollectionTierV()` sau khi người dùng chỉ ra bước chọn bậc V còn thiếu. Flow đọc trạng thái checkbox, chỉ giữ tier V, bỏ các tier khác và OK một lần. Nếu V đã chọn thì không toggle tắt. Kết quả được ghi bằng `collectionTierVApplied` trong summary.
- Việc này cần thiết vì danh sách chưa lọc có thể chứa nhiều hơn 14 skin, và thứ tự sau khi lọc V có thể khác danh sách trước đó.
- Bỏ shortcut coi giá OCR tăng dần là bằng chứng đã filter. Shortcut này từng làm M7 bỏ qua filter. Normal scan hiện áp Elite / Displayed Only / Price ↑ cho từng skin mới; verify-only bỏ phần filter listing/giá.

Các sửa login landscape, TOS/password, tọa độ filter listing, mốc chặn giá dưới 2000 và vị trí kéo x≈400 đã có trong tài liệu bàn giao ban đầu. Chúng không phải thay đổi mới của chat này.

## 5. Sửa nhận diện tên, giá và hạng

- `SkinCode.kt`: thu vùng so khớp tên listing vào dòng chữ. Artwork trắng của ASVAL lọt vào vùng cũ từng làm nhận diện thất bại.
- Thêm `MarketPriceOCR.kt` để đọc giá market. Tách và chuẩn hóa từng chữ số, loại nhiễu do viền trắng card được chọn, sửa vùng cột phải bị cắt mất chữ số cuối. Nếu không nhận diện chắc một chữ số thì bỏ kết quả, không xóa chữ số đó làm giá bị ngắn thành giá rẻ giả. `TimerOCR` không thay đổi.
- Thêm `MarketGradeOCR.kt` và bốn ảnh mẫu S/A/B/C trong assets. Chỉ đọc chữ cuối badge; template tự học cũ từng nhận S thành B.
- Sửa tra ngưỡng bằng mã ổn định như `M7`/`CI19` trực tiếp, thay vì đi qua map ID template số rồi rơi về mặc định. ID số cũ vẫn được hỗ trợ qua tên tương ứng.
- Sửa tên hiển thị của dữ liệu dùng mã ổn định, ví dụ `MK4` thay cho `Skin #MK4`.

## 6. Tách điều kiện cảnh báo và báo cáo ngày

Theo yêu cầu test, ngưỡng cảnh báo mặc định được tăng tạm từ 4000 lên 10000 rồi 25000. Ngưỡng báo cáo mặc định vẫn là 8000; các ngưỡng riêng của VECTOR/M7/CI19 được giữ.

Scanner đọc các giá dưới `max(alertLimit, reportLimit)`, sau đó xét hai điều kiện độc lập:

- `price < alert`: đủ điều kiện cảnh báo tức thời, còn chịu kiểm tra chống gửi trùng.
- `price < report`: đủ điều kiện lưu vào dữ liệu báo cáo ngày.

Ví dụ ở cấu hình test 25000/8000, giá 19999 đủ cảnh báo nhưng không vào daily. Giá 6500 đủ cả hai. Mọi ngưỡng dùng so sánh nhỏ hơn; bằng ngưỡng không đủ điều kiện. Mốc report là ngưỡng giá cho báo cáo, không phải quota số tin gửi trong ngày.

## 7. Sửa thời điểm gửi Telegram

Trong giai đoạn kiểm thử, có lượt dùng review mode và gửi ảnh giá sau khi quét xong. Người dùng chỉ ra cách này chưa đúng yêu cầu gửi ngay.

Đã sửa normal scan gọi `SkinAlertDelivery.send` đồng bộ ngay trên listing hiện tại, trước ghi report, BACK hay chọn skin tiếp theo. Tên được đối chiếu từ chính frame đã filter dùng để đọc giá. Đã xóa lệnh `skin_alerts_send` và implementation gửi batch `sendReviewedRun`; `verify_send` vẫn chỉ dành cho proof verify.

Giữ chống gửi trùng theo account / mã skin / giá; chỉ đánh dấu đã gửi sau khi Telegram thành công. Ghi thời điểm bắt đầu/kết thúc gửi, kết quả và tiến độ N/14 trong `alert_events.jsonl` để đối chiếu thứ tự thực thi.

## 8. Khôi phục ngưỡng và chuyển sang JSON

Theo yêu cầu cuối, source đã khôi phục:

| Nhóm/súng | Báo ngay, giá dưới | Báo cáo ngày, giá dưới |
| --- | ---: | ---: |
| 11 súng mặc định | 4000 | 8000 |
| VECTOR | 3000 | 6000 |
| M7 | 8000 | 15000 |
| CI19 | 6000 | 12000 |

Tạo file nguồn duy nhất ở root project: `F:\Workspace\DFScanSkin\skin_limits.json`, khai báo đủ 14 mã. Ví dụ có thể sửa dòng QBZ thành `"QBZ95": { "alert": 3500, "report": 7000 }`.

- `SkinLimits.kt` đọc JSON thay ngưỡng hardcode; file runtime trên điện thoại ưu tiên hơn asset đóng gói. Nếu runtime chưa có thì dùng asset; runtime đã có nhưng sai thì báo lỗi rõ ràng. SharedPreferences cũ không ghi đè JSON.
- Mỗi listing lấy cùng một bản cấu hình cho alert/report. Báo cáo ngày dùng một bản cho cả tổng và danh sách, tránh hai phần đọc ngưỡng khác nhau khi file được thay.
- `SkinData.kt` và các lệnh xem/chỉnh ngưỡng của `BridgeService.kt` dùng cùng cơ chế. Setter cũ ghi chính JSON runtime.
- `scripts/Sync-SkinLimits.ps1` kiểm tra JSON rồi chép file xuống điện thoại bằng file tạm và thay thế; không mở app hay chạy scan.
- `fbot-bridge/app/build.gradle.kts` chép riêng JSON từ root vào assets sinh trong build. Đã bỏ bản JSON cũ ở `app/src/main/assets` để chỉ có một file nguồn cần chỉnh.
- `defaults` chỉ áp cho mã không có dòng riêng. Vì đã khai báo đủ 14 mã, đổi ngưỡng một súng thì chỉnh chính dòng đó.

Lần đầu cần cài APK có code đọc JSON. Các lần sau chỉ sửa JSON và đồng bộ, không cần sửa Kotlin/build lại. Sửa file PC chưa tự thay cấu hình trên điện thoại. Phần JSON và cấu hình build mới chưa build/cài/chạy theo yêu cầu chỉ sửa source.

## 9. Kết quả đã kiểm chứng và giới hạn

| Lượt | Kết quả thực tế |
| --- | --- |
| Verify review `1794166887755` | 14/14, mở 14 listing, 0 trùng, bỏ qua 20 hàng đã thấy, 4.6 phút |
| Scan có filter, review `1794167574569` | 14/14, mở 14, 0 trùng, bỏ qua 20 hàng, 7.4 phút; ảnh xác nhận filter listing |
| Scan có Collection V, review `1794172679611` | 14/14, mở 14, 0 trùng, bỏ qua 21 hàng, 7.3 phút; xác nhận Collection tier V |

14 proof của lượt verify đã được đối chiếu nhãn, gửi sau khi người dùng cho phép, và người dùng xác nhận đúng. Hai lượt đầu chưa chứng minh Collection đã lọc V; lượt thứ ba mới ghi nhận rõ bước đó.

Regression trên Android dùng ảnh lỗi thật đã đối chiếu các giá MK4 22222/69696/33333, AKM 19999, ASVAL 13999, ô trống và hạng A/S/B. Kiểm tra nhận diện tên gồm 28 ảnh từ hai full pass cũ, 5 listing mới và ảnh ASVAL lỗi.

Lượt Collection V hoàn chỉnh có MK4 / Elite C / 6500: đã gửi thành công một ảnh Telegram sau review và ghi đúng một entry vào ledger/báo cáo. Đây là bằng chứng đọc giá, so ngưỡng và ghi/gửi đúng candidate; không phải bằng chứng gửi ngay trong khi scan.

Sau sửa thời điểm gửi ngay, lượt live mới được bắt đầu nhưng dừng theo yêu cầu người dùng trước khi hoàn thành, chưa có cảnh báo mới. Vì vậy chưa có full 14/14 live mới chứng minh toàn bộ đường gửi ngay sau sửa. Không chạy thêm để viết summary này.

Trạng thái để lại từ lần dừng: engine và lịch skin/forge đã tắt, app đã force-stop. APK đang cài vẫn là bản trước JSON với ngưỡng test 25000; source hiện tại là cấu hình khôi phục 4000/8000 cùng các ngưỡng riêng.

## 10. File liên quan

| File | Thay đổi chính |
| --- | --- |
| `FlowEngine.kt` | Điều hướng chung, focus/scroll/skip, Collection V, filter mỗi skin, đọc giá và gửi tức thời |
| `SkinListVision.kt` | Hàng, viền focus, ảnh chữ và đo độ dịch giữa cửa sổ |
| `SkinCode.kt` | Nhận diện tên listing không bị artwork ASVAL gây nhiễu |
| `MarketPriceOCR.kt` | Đọc giá listing market |
| `MarketGradeOCR.kt`, `assets/market_grades` | Đọc hạng S/A/B/C bằng mẫu có nhãn |
| `SkinAlertDelivery.kt` | Gửi/kiểm tra điều kiện/chống gửi trùng; bỏ đường gửi batch giá |
| `SkinLimits.kt` | Đọc/kiểm tra JSON, hỗ trợ stable code và setter tương thích |
| `SkinData.kt` | Tên stable code và báo cáo theo ngưỡng JSON |
| `BridgeService.kt` | Scan/verify alias, cờ diagnostic, lệnh xem/chỉnh ngưỡng, bỏ lệnh gửi batch giá |
| `skin_limits.json` ở root | Ngưỡng của 14 súng và defaults |
| `scripts/Sync-SkinLimits.ps1` | Đồng bộ JSON lên điện thoại |
| `fbot-bridge/app/build.gradle.kts` | Đóng gói JSON nguồn từ root vào APK |

Tài liệu đối chiếu: `docs/skin-navigation-flow.md`, `docs/skin-price-alert-test-2026-11-09.md`, `docs/skin-limits-json.md`. Tài liệu test 25k mô tả cấu hình tạm của giai đoạn test; ngưỡng mới nhất trong source nằm ở JSON root.


## 11. Cập nhật tiếp ngày 09/11: availability, favorite và craft

Trạng thái lịch/APK ở mục 9 là trạng thái tại lần bàn giao trước. Sau lần làm tiếp này: APK mới đã cài; scan cuối 14/14, mở14, trùng0, 8,9 phút; cảnh báo gửi ngay có giờ Available on; checkbox favorite mặc định OFF và đã tắt lại sau test. Ngưỡng runtime khôi phục đúng JSON root, lịch scan/forge đã bật lại.

Đã xử lý modal NEW PRICING bằng Select All → Confirm và thêm log JSONL/ảnh giữ14 ngày để đối chiếu sau1–2 ngày. Nhánh modal chưa gặp lại live sau sửa; không coi đó là pass live.

Chi tiết source, ảnh sao vàng, runId, cấu hình cuối và cách đọc log: docs/availability-favorite-craft-log-2026-11-09.md.
