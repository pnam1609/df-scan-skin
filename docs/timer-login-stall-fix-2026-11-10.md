# Timer đến hạn nhưng chưa đúc đồ/scan skin — 10/11/2026

> Cập nhật tiếp theo: người dùng xác nhận K437 là skin Tier V mới và tạm bỏ qua acc3. Bộ quét đã được nâng lên 15 mã; lượt native `1794300500051` hoàn tất 15/15 trong 6,9 phút, mở 15 listing và không mở trùng. Chi tiết bản sửa cuối, snapshot runtime và trạng thái kiểm tra alarm chế tác ở [k437-and-m7-focus-fix-2026-11-10.md](k437-and-m7-focus-fix-2026-11-10.md). Các mốc và kết quả dưới đây được giữ làm bằng chứng lịch sử của các bước sửa trước đó; chưa dùng kết quả scan để khẳng định lượt chế tác tự động sau alarm đã pass.

## Nguyên nhân đã xác định

Alarm vẫn chạy và chọn đúng công việc đến hạn. Log ghi nhận alarm lúc 12:53, sau đó `runAllAccounts` chọn `acc2: cyber, armor + skin scan`. Vì vậy lỗi trong bằng chứng hiện có nằm sau scheduler, trước bước chế tác và scan: cả hai account không vượt qua được đăng nhập.

Ảnh provider login hiện tại có điểm NCC của anchor cũ `login_guest_land` khoảng **0.8472278274**. Bước nhận diện ban đầu chấp nhận ngưỡng **0.80**, nhưng vòng xác nhận ngay trước khi bấm Garena lại đòi **0.85**. Cùng một màn hình vì thế được nhận là login ở bước đầu rồi bị loại ở bước tiếp theo. Anchor cũ chứa phần nền chuyển động quanh nút trắng; nền thay đổi làm điểm giảm dù nút Garena vẫn đúng vị trí.

Một nhánh lỗi khác đã xuất hiện trong log: điền được hai trường nhưng không tìm thấy `Login Now`. Code cũ luôn gửi BACK sau khi điền để ẩn bàn phím. Khi bàn phím không mở, BACK có thể đóng cả WebView. Khi thử sửa bằng cách kiểm tra `svc.windows`, thiết bị MIUI vẫn có thể trả trạng thái không có IME trong lúc Gboard thực tế đang che nút Login Now. Ảnh `submit-timeout.png` lưu lại trạng thái này. Do đó chỉ dựa vào danh sách accessibility windows để quyết định BACK không giải quyết đầy đủ vấn đề.

Ngoài ra, `collectEditables()` cũ lấy mọi editable trong active window, không giới hạn package hoặc loại field. Test host tái hiện được việc hàm ghi credentials thu cả field của app bridge. Và `runAllAccounts()` cũ luôn trả `hoan tat 2 account` kể cả khi cả hai account đều đăng nhập thất bại, khiến kết quả trông như thành công.

Sau khi sửa hai bước trên, kiểm thử live phát hiện thêm màn đăng ký thông tin tùy chọn xuất hiện sau xác thực. Màn này có tiêu đề `Đăng ký thông tin người dùng` và nút `Đ.KÝ SAU`; không phải form username/password. Trong lần thử, accessibility `ACTION_CLICK` trả thành công nhưng màn vẫn giữ nguyên, nên kết quả action đó không chứng minh đã đóng form.

Ở lần đăng nhập acc3 tiếp theo, game hiển thị CAPTCHA thật. Đây là trạng thái cần người dùng hoàn thành trên thiết bị; code không giải hoặc thao tác vào thử thách. XML được lưu tại `artifacts/2026-11-10-stalled-automation/captcha.xml` để xác nhận trạng thái bằng các control verification đã quan sát.

## Các thay đổi trong source

- `LoginVision.kt` và `anchors/login_garena_button.png`: nhận nút Garena bằng phần logo/chữ ổn định, bỏ nền chuyển động. Anchor mới 300×60 dùng ngưỡng 0.90; ảnh kẹt hiện tại đạt 1.0 và trả tâm nút `(570, 903)`. Các bước nhận diện login, chờ login, xác nhận logout và bấm provider dùng cùng helper này.
- `LoginVision.submitButton()`: tìm dải đỏ rộng, có chiều cao đủ của nút Login Now và bấm vào tâm. Không còn chọn pixel đỏ đầu tiên bất kỳ trên màn hình. Caller phải xác nhận đang có form credential của game; nút được chờ ổn định trước khi bấm.
- `FlowEngine.collectEditables()`/`loginFormVisible()`: chỉ nhận `android.widget.EditText` đang hiển thị, enabled, editable, thuộc package `com.garena.game.df`. Form cần cả trường password và trường không phải password. Username/password được chọn theo thuộc tính password thay vì thứ tự node.
- `loginAccount()`: ghi bằng `ACTION_SET_TEXT`, yêu cầu action thành công, xác nhận username đúng giá trị và password đủ độ dài qua dữ liệu masked của accessibility. Sau đổi focus, lấy lại node password từ cây mới. Không dùng fallback ghi text vào field focus bất kỳ. Không ghi giá trị credentials vào log.
- TOS chỉ được xử lý trên màn provider; nếu form credential đã mở thì bỏ qua bước TOS.
- Bàn phím được ẩn bằng `svc.softKeyboardController.setShowMode(SHOW_MODE_HIDDEN)`, không dùng BACK. Chờ form và nút Login Now hiện ổn định; khôi phục show mode cũ trong `finally`, kể cả khi lỗi hoặc bị dừng.
- `skipOptionalRegistration()`: chỉ xử lý cây thuộc game có đúng tiêu đề đăng ký nói trên và nút `Đ.KÝ SAU` đang hiển thị, enabled, đúng loại Button. Lấy bounds từ node rồi bấm tâm nút bằng gesture native; không dựa vào kết quả `ACTION_CLICK` của WebView. Helper được gọi cả sau submit và khi mở game để phục hồi trường hợp còn sót form từ lượt trước. Không điền thông tin đăng ký hoặc bấm nút đăng ký.
- `LoginAccessibility.verificationRequired(root)`: chỉ nhận diện, không click. Yêu cầu root và Button thuộc package game, Button hiển thị/enabled, có một trong bốn nhãn verification đã ghi nhận trong XML. Helper nhận ownership và recycle root cùng mọi node con đã lấy. Caller dùng kết quả để báo cần người xác minh và dừng an toàn thay vì BACK hoặc thử bấm vào CAPTCHA.
- `runAllAccounts()`: ghi số account attempted/completed/skipped và các stage thất bại. Lỗi đăng nhập, startup, forge hoặc scan không còn biến thành thông báo hoàn tất tất cả account. Một account forge lỗi không chặn việc thử account đến hạn tiếp theo; nếu scan đang đến hạn trên account đó thì vẫn thử scan.
- Ghi sự kiện bền vững qua `CraftEventLog`: `account_pass_start`, `account_pass_failed`, `account_pass_completed`, `automation_pass_finished`, kèm `passId`, stage và kết quả. Forge chỉ được tính thành công với kết quả `ok, ...`; scan cần `quet 14/14 ...`.

Không đổi ngưỡng giá trong JSON, khoảng scan 30 phút hoặc cách chọn facility đến hạn để chữa lỗi đăng nhập này. Việc điều hướng và chạy công việc nằm trong APK, không phụ thuộc script trên máy tính để bấm từng bước trong game.

## Kiểm tra đã hoàn thành

- Build `:app:assembleDebug` thành công.
- Chạy đúng Kotlin production của `LoginVision` bằng fixture ảnh thật: **15 ảnh** provider/form/lobby/craft/listing/loading/compliance/portrait đều cho kết quả mong đợi; kiểm tra thêm anchor bị dịch vị trí và vạch đỏ quá mỏng. Kết quả: `artifacts/2026-11-10-stalled-automation/login-vision-results.txt`.
- Chạy test host trích nguyên `collectEditables()` và `loginFormVisible()` từ source cuối: PASS form username/password thật, thứ tự field đảo, root vắng, package bridge, password thiếu/ẩn/disabled và màn native provider. Bản cũ thất bại tại trường hợp writer nhìn thấy field khác package; bản mới pass. Script: `.recon/nov10-login-stall/check_login_nodes.py`; kết quả: `.recon/nov10-login-stall/node-results.txt`.
- Cùng harness chạy nguyên `skipOptionalRegistration()` với cấu trúc XML thật `post-submit.xml`, chỉ giữ hai nhãn cần thiết trong fixture, bỏ nội dung field khác: PASS bấm tâm bounds nút thật `(1736, 206)`; package khác, thiếu tiêu đề, thiếu nút, nút disabled hoặc ẩn đều không bấm. Đây là kiểm tra quyết định và tọa độ của helper; việc game thực sự chuyển màn sau gesture vẫn được theo dõi live.
- Chạy đúng `LoginAccessibility.kt` với fixture CAPTCHA thật đã bỏ nội dung không cần thiết: PASS từng control verification độc lập, cả cây thật, root rỗng và ownership/recycle. Các màn credential bình thường, đăng ký tùy chọn, provider và app bridge đều trả false; control ẩn/disabled/sai package/sai class cũng trả false. Test không gọi action hoặc giải CAPTCHA.

Các host test kiểm tra nhận diện ảnh và boundary của node, không thay thế một lượt vận hành game hoàn chỉnh.

## Listing ngoài bộ 14 mã bắt buộc

Trong lượt native `1794292382098`, acc2 đã nhận và đúc lại Cyber/Armor, đăng bán giáp, rồi scan dừng ngay listing đầu. Ảnh `skin-failed-1794292382098/failure.png` cho thấy K437, ngoài `SKIN_ORDER` hiện gồm 14 mã. Code cũ chỉ nhận listing khi mã nằm trong bộ này, nên một listing đã tải đúng vẫn bị báo chưa nhận diện tên sau 10 giây.

Nhánh mới giữ ảnh listing không nhận diện được sau thời gian chờ, với điều kiện title PURCHASE và dải tên có chữ. Mục đó được lưu vào `unidentifiedListings` cùng ảnh riêng để xem lại, được gắn marker theo hàng đã đo và bỏ qua khi gặp lại vùng cuộn chồng, kể cả `verifySkips=true`. Nó không vào nhánh filter/đọc giá/alert/report và không tăng `seen`. Luồng vẫn BACK và xác nhận quay lại list trước khi chuyển hàng. Điều kiện hoàn tất vẫn bắt buộc đủ cả 14 mã cũ; một skin bắt buộc bị bỏ qua do nhận diện thất bại vẫn khiến lượt quét báo thiếu, không thành pass giả.

Test `.recon/nov10-login-stall/check_unknown_listing.py` trích guards phân loại, điều kiện skip và đoạn carry marker từ production Kotlin hiện tại rồi compile/chạy: PASS mục lạ trước 14 mã, marker qua cuộn chồng chỉ mở một lần cả ở verifySkips, thiếu một mã bắt buộc vẫn fail, mismatch mã và trùng ngoài dự kiến vẫn fail. Bên trong nhánh xử lý skin đã biết, thao tác UI/filter/network được thay bằng spy để kiểm tra nhánh có được gọi; test này không xác minh xử lý giá hoặc game chuyển màn. Kết quả `.recon/nov10-login-stall/unknown-results.txt`.

Đây là sửa lỗi xử lý mục ngoài bộ quét; không tự thêm K437 vào bộ mã hoặc tự đặt ngưỡng cho nó. Lượt quét native sau bản sửa vẫn đang được root theo dõi và chưa được ghi nhận pass trong mục này.

## Trạng thái xác minh live

Bản APK cuối đã build và cài thành công ngày 10/11/2026. Kết quả thực tế:

- Lượt native `run_all force=false`, passId `1794292154576`: vượt qua Garena/TOS/form và Register Later, vào đúng acc2. Nhận và đúc lại Cyber cùng giáp; timer mới lần lượt khoảng 19:31 10/11 và 03:31 11/11. Đăng bán một giáp thành công. Không điều khiển từng bước bằng ADB.
- Scan `1794292382098` xác nhận filter Collection chỉ Tier V nhưng dừng tại K437 ngoài bộ nhận diện, trước khi quét mã nào. Sau đó nhánh generic unidentified đã sửa, host regression PASS và cài APK mới; **chưa xác minh lại native đủ 14/14 sau sửa nhánh này**.
- Acc3 gửi đăng nhập được nhưng Garena mở CAPTCHA. Đã yêu cầu người dùng xử lý trực tiếp trên điện thoại. Chưa đúc lại các facility quá hạn của acc3.
- Lượt kiểm tra native sau bản cuối lúc 13:43 nhận CAPTCHA ngay, lưu `login_verification_required`, trả `DUNG` và giữ nguyên thử thách. Không bấm thử thách hoặc báo hoàn tất giả.
- Đã khôi phục `automation_enabled=true`, `skin_enabled=true`, `auto_sell=true`. Alarm kế tiếp 13:48:09 10/11. Mốc scan kế tiếp tính theo lần bắt đầu 13:33 là 14:03:02; CAPTCHA còn mở sẽ được ghi nhận và dừng trước điều hướng. Cần tiếp tục kiểm tra trọn lượt sau khi người dùng xử lý CAPTCHA.

Bằng chứng: `artifacts/2026-11-10-stalled-automation/live-pass.jsonl`, `craft-events.jsonl`, `skin-failed-1794292382098/summary.json`, `skin-failed-1794292382098/failure.png`, `submit-timeout.png`, `captcha.xml`; host kết quả ở `.recon/nov10-login-stall/node-results.txt` và `unknown-results.txt`.
