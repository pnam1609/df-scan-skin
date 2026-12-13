# Giữ phiên đăng nhập giữa các lượt tự động

> Cập nhật 16/11: yêu cầu giữ game ở lobby giữa các lượt đã được thay bằng thoát game và mở lại khi đến hạn. Xem [bản sửa mới](game-idle-exit-2026-11-16.md).

Trước đây `runAllAccounts()` đăng xuất mọi phiên còn ở lobby trước khi đăng nhập tài khoản cần chạy, rồi đăng xuất và về HOME sau khi xong. Mỗi wake tạo một `FlowEngine` mới, nên biến `currentAccount` trong engine không thể chứng minh tài khoản hiện tại ở lượt kế tiếp.

Flow mới giữ tài khoản cuối ở lobby. Tài khoản chưa có việc đến hạn vẫn được bỏ qua. Khi có việc, flow đưa game về lobby và nhận diện UID thực tế: đúng tài khoản thì dùng tiếp phiên, khác tài khoản hoặc chưa xác định được thì đăng xuất và đăng nhập tài khoản cần chạy. Lỗi logout hoặc login chặn việc thực hiện công việc của tài khoản đích.

`GameSessionIdentity.kt` lưu mẫu 20 chữ số UID sau khi gửi credentials và xác nhận lobby ổn định. Mẫu không bao gồm timestamp bên cạnh UID, được lưu private và gắn với label cùng SHA-256 của Garena ID. Mỗi chữ số phải đạt mức khớp 0,97 và chỉ được khớp duy nhất một tài khoản còn được cấu hình/bật. Phiên không rõ, dữ liệu hỏng, thay Garena ID hoặc layout ngoài 2400×1080 sẽ đi qua đăng nhập bình thường.

`FlowEngine.kt` dùng chung bước kiểm tra này trong vòng tự động, scan thủ công có chỉ định tài khoản và bán giáp có chỉ định tài khoản. Sau chế tác/scan/bán giáp, flow quay về lobby và giữ phiên. Lệnh logout chủ động vẫn đăng xuất như trước.

Các sự kiện `account_session_authenticated`, `account_session_reused`, `account_session_switch_required`, `account_session_retained` dùng chung `CraftEventLog` hiện có, giữ 84 ngày. Log chỉ ghi label và kết quả; không ghi credentials hoặc UID. Bridge có lệnh `account_session account=<label>` để chạy đúng bước chuẩn bị phiên mà không chế tác hoặc scan.

Giữ nguyên danh sách tài khoản động, tài khoản được bật, ngưỡng giá JSON, report daily và lịch scan 28 phút.

Kiểm tra offline: 12 nhóm nhận diện ảnh, gồm 20 biến thể sai một chữ số; 24 ca điều phối trích nguyên method production; build APK thành công. Bằng chứng nằm trong `.recon/session-reuse-2026-11-15/`.

Đã cài APK sau khi lượt tự động trước kết thúc. Sáu ca native thành công, mỗi lệnh tạo `FlowEngine` mới và chạy cùng bước chuẩn bị phiên production:

| Ca | Kết quả | Thời gian |
| --- | --- | --- |
| Đăng nhập acc2 từ màn login | Gửi form một lần, lưu mẫu UID | 74,672 giây, gồm cold load game |
| Gọi lại acc2 | Nhận đúng acc2, không logout/submit | 2,109 giây |
| acc2 → acc3 | Nhận đúng acc2, logout một lần, submit acc3 một lần | 66,625 giây |
| Gọi lại acc3 | Nhận đúng acc3, không logout/submit | 2,015 giây |
| acc3 → acc2 | Nhận đúng acc3, logout một lần, submit acc2 một lần | 63,547 giây |
| Gọi lại acc2 lần cuối | Nhận đúng acc2, không logout/submit | 1,985 giây |

Bằng chứng: `.recon/session-reuse-2026-11-15/native-results.json`, các ảnh `native-02` đến `native-07`, và `session-events.json` chứa tám sự kiện đã ghi bền vững trên thiết bị. Đây là kiểm tra native bước đăng nhập/giữ phiên; chưa dùng các ca này để khẳng định một lượt chế tác/scan đầy đủ bằng APK mới đã hoàn tất. Điều phối công việc đến hạn và việc giữ phiên sau công việc được kiểm tra trong harness production riêng.

Sau thử, máy ở lobby acc2; acc2 và acc3 đều bật; automation, scan và bán giáp vẫn bật; favorite vẫn tắt. Ngưỡng runtime khớp từng byte với JSON root. Alarm scan vẫn đúng mốc `lastSkinStart + 28 phút`: 23:32:22.966 ngày 15/11.

Giới hạn quan sát được khi triển khai: ở lần thử đầu từ HOME sau cập nhật, MIUI đóng tiến trình game nền và từ chối `startActivity` của bridge đang ở nền. Bước chuẩn bị phiên timeout trước đăng nhập, không được tính là pass. Sau khi mở giao diện bridge, chính APK mở game và thực hiện sáu ca native bên trên. Quyền khởi động app từ nền của MIUI chưa được thay đổi; các kết quả giữ phiên không chứng minh cold start từ mọi trạng thái nền sẽ được MIUI cho phép.
