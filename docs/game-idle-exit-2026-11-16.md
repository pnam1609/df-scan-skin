# Thoát game sau mỗi lượt công việc

Yêu cầu ngày 16/11 thay thế việc giữ game ở lobby giữa các lượt: game phải thoát khi hết công việc và được app mở lại khi đến hạn. Không đăng xuất tài khoản chỉ để kết thúc lượt.

`FlowEngine.closeGameAfterWork()` quay về lobby, về HOME rồi yêu cầu Android dừng riêng tiến trình nền của `com.garena.game.df`. Cần hai quan sát liên tiếp có package khác game; root accessibility bị thiếu không được tính là game đã về nền. Trước lệnh dừng, kiểm tra lại Stop, CAPTCHA và foreground sau khi chờ `Activity.onStop` ổn định. Lỗi được ghi vào `CraftEventLog` và không ngăn trả khóa chạy.

Máy hiện tại đã xác minh Android 13/API 33. Source thêm quyền normal `KILL_BACKGROUND_PROCESSES` và gọi `ActivityManager.killBackgroundProcesses()`; Android 14 trở lên bị chặn trước thao tác UI vì API chỉ cho phép app dừng tiến trình của chính nó. API không trả kết quả PID nên log ghi `game_process_stop_requested`; việc tiến trình game thực sự biến mất phải được xác minh native riêng. [Tài liệu Android](https://developer.android.com/reference/android/app/ActivityManager#killBackgroundProcesses(java.lang.String)).

Thử native đầu tiên đã loại bỏ phương án BACK→OK: ở lobby, BACK mở **Log out?**, không phải **Exit the game?**. Chốt kiểm tra `exit_title` từ chối bấm OK nên không đăng xuất; phương án cuối không dùng nút OK của dialog này.

Vòng tự động chỉ gọi cleanup một lần sau toàn bộ các tài khoản có việc đến hạn. Không thoát giữa acc2 và acc3 hoặc khi chưa có phiên nào được chuẩn bị thành công. Scan thủ công, bán giáp thủ công và chế tác thủ công cũng dùng cùng cleanup. Lệnh chẩn đoán `account_session` vẫn chuẩn bị phiên để quan sát; `game_close` gọi đúng helper thoát production. Bán giáp thủ công được bổ sung khóa busy/running để cleanup không đụng vào lượt tự động khác.

Quyền mở game từ nền trên máy hiện tại đã được xác minh từ framework MIUI của chính thiết bị: `OP_BACKGROUND_START_ACTIVITY = 10021`. Ban đầu Fbot Bridge có mode `ignore`; đã đổi riêng quyền này sang `allow` để phục vụ việc mở lại game sau khi thoát. Không đổi các quyền overlay/auto-start khác. MIUI đã reset quyền này sau khi cài APK, nên quy trình triển khai kiểm tra và khôi phục lại sau cài đặt. Mẫu UID vẫn nằm trong private preferences để nhận diện tài khoản khi game lên lobby; việc game có yêu cầu đăng nhập lại sau khi thoát được xác minh bằng thử native.

Kiểm tra offline cho phương án API cuối: **35/35 PASS**, trích nguyên source production. Bao phủ SDK/permission, Stop/CAPTCHA trước và trong cleanup, root thiếu/chập chờn, foreground quay lại, lỗi ActivityManager, một lần đóng sau nhiều account, zero-work/auth failure và khóa bán giáp. `account_session` chỉ chuẩn bị phiên và không replan, nên kiểm tra phiên không dịch alarm. Build APK cuối thành công. Bằng chứng nằm tại `.recon/game-idle-exit-2026-11-16/`.

Thống kê 12 lượt gần nhất trước khi cài: 11 lượt hoàn tất cả 15 skin bậc V và 6 skin bậc IV, trung bình 735,345 giây (12 phút 15 giây), nhỏ nhất 709,071 giây, lớn nhất 756,307 giây. Một lượt dừng tại Tier IV đã được loại khỏi thống kê lượt hoàn chỉnh. Lượt 08:41 ngày 16/11 mất 732,664 giây. Đây là thời gian `scanSkins()`, không gồm mở game/đăng nhập hoặc cleanup thoát ở ngoài scanner.

Kiểm tra native ngày 16/11 đã xác nhận:

- 09:37:49.019: APK về launcher và gọi API dừng game. Kiểm tra PID sớm trong 10 giây chưa thấy process kết thúc, nên lần kiểm tra ngắn ban đầu báo chưa đạt.
- 09:38:17.232: log hệ thống xác nhận PID game `23208` bị dừng bởi MIUI, sau yêu cầu khoảng **28,213 giây**. Trên máy này không nên mô tả việc dừng process là tức thì; cửa sổ game rời foreground trước đó.
- 09:39:50.183: alarm thật của app tự kích hoạt từ nền; 09:39:50.267 Android tạo PID game mới `5862`. Không mở Bridge/Game bằng lệnh PC để hỗ trợ lần cold launch này. Lệnh kiểm tra `account_session` dự kiến chưa chạy vì chốt của script thấy game đã được alarm mở lại.
- 09:41:21.707: vòng tự động nhận đúng UID acc2, ghi `action=reuse`, rồi bắt đầu scan. Không submit credentials hoặc logout lại.

Bằng chứng: `native-final-evidence.json`, `native-03-actual-alarm-evidence.txt` và `native-03-actual-alarm-status.json`. Đây là bằng chứng process đã dừng và native alarm tự mở lại đúng account; các đường gọi cleanup cuối pass được kiểm tra bằng harness production. Tại thời điểm chốt kiểm tra, lượt auto mới đang scan bình thường, chưa dùng mốc bắt đầu này để khẳng định cả lượt mới đã hoàn tất.

Sau cài, acc2/acc3 vẫn bật; automation, skin và auto-sell bật; favorite tắt; ngưỡng runtime khớp từng byte JSON root. Mốc scan kế tiếp tính từ lần bắt đầu mới là 10:09:21.709 ngày 16/11 (chu kỳ 28 phút). Quá trình triển khai đã xác nhận và khôi phục lại quyền MIUI mở activity từ nền sau khi Package Manager reset quyền trong lần cập nhật APK.
