# Account động và hiển thị timer theo name — 09/11/2026

## Hành vi

- UI tạo đúng số account trong mảng cấu hình, bỏ vòng lặp cố định ba dòng và bỏ account mặc định giả. Mảng có hai account thì chỉ có hai form và hai checkbox.
- Field `name` được giữ qua đọc/ghi JSON, import qua bridge, nút LƯU, bật/tắt từng account và khởi động lại app. Tên rỗng sẽ hiển thị `label`.
- `label` tiếp tục là khóa ổn định cho đăng nhập, timer, ledger và chống gửi trùng. Đổi `name` không đổi các khóa đó.
- Timer hiển thị theo thứ tự mảng, mỗi account có bốn dòng Cyber, Workbench, Pharmacy, Giáp. Chưa có timer thì hiển thị rõ thay vì bỏ mất dòng.

Ví dụ cấu hình hiện tại:

```text
1. T1Luc1fer
- Cyber: ...
- Workbench: ...
- Pharmacy: ...
- Giáp: ...

2. MXGxLucifer
- Cyber: ...
- Workbench: ...
- Pharmacy: ...
- Giáp: ...
```

## Thêm account sau này

Chỉnh mảng `accounts` trong `forge-bot/accounts.json`, đặt `label` riêng cho mỗi account và thêm `name`, `garena_id`, `password`, `enabled`. Đồng bộ xuống app:

```powershell
.\scripts\Sync-Accounts.ps1
```

Script kiểm tra label không rỗng/trùng, gửi cấu hình qua bridge cục bộ và chỉ in số account. App tự cập nhật form theo mảng mới; không cần sửa Kotlin hoặc build lại để thêm account. Việc chỉnh file trên PC cần bước đồng bộ này; app vận hành bình thường không cần PC/cáp.

Khi tự động đang bật, account enabled, đủ thông tin nhưng chưa có đủ timer sẽ được hẹn kiểm tra sau khoảng năm phút. Các account disabled hoặc chưa đủ thông tin không được lên lịch. Timer của account đã xóa khỏi mảng không còn tạo alarm. DỪNG toàn bộ tự động vẫn được tôn trọng khi đồng bộ.

Flow đúc vốn đã duyệt toàn mảng account hợp lệ. Ngoài ra đã bỏ việc `scanSkins()` ghi đè nhãn đang chạy thành `acc2`; manual scan xác thực đúng account được chọn trong `skin_account`, còn auto scan giữ nhãn caller đã đăng nhập. Skin market vẫn chỉ chạy trên account scan đã cấu hình, mặc định acc2.

## File source

- `MainActivity.kt`: form động, lưu đủ mảng, giữ tên và switch, nhóm timer theo displayName.
- `AccountsStore.kt`: thêm name/displayName, bỏ fallback ba account giả, giữ name khi lưu.
- `BridgeService.kt`: hai đường import và accounts_get giữ name; set_accounts đặt lại lịch theo cấu hình mới.
- `ForgeScheduler.kt`: account mới/thiếu timer có lịch reconcile; loại timer account đã xóa; plan dùng tên hiển thị.
- `FlowEngine.kt`: bỏ hardcode nhãn scan, xác thực account được chọn cho manual scan.
- `scripts/Sync-Accounts.ps1`: đồng bộ mảng JSON và tên xuống điện thoại.

## Kiểm tra

- Build APK thành công và đã cài lên thiết bị.
- JVM harness dùng các hàm UI production: mảng 0/1/2/5/8 tạo đúng số form; lưu và checkbox giữ name/label/trạng thái. Scheduler kiểm tra account bị xóa, account mới, thiếu một timer, disabled/thiếu thông tin.
- Trên app thật: hai account có hai form, tám field account và tám dòng timer theo tên. Thử tạm mảng năm account tạo năm form và 20 dòng timer. Bấm nút LƯU thật giữ nguyên tên, label và switch. Ba account thử disabled/không có thông tin đăng nhập, không chạy game.
- Đã khôi phục hai account thật và đối chiếu đầy đủ thông tin đăng nhập trong bộ nhớ với file JSON gốc; artifact chỉ lưu tên/nhãn/switch, không lưu password.
- Lượt auto scan đang chạy trước khi cài đã tự hoàn tất 14/14, mở 14, trùng 0, 7,6 phút. Cài APK sau khi lượt đó kết thúc; không chạy flow game mới để kiểm tra UI này.

Kết quả UI thiết bị: `artifacts/2026-11-09-dynamic-accounts/device-ui-results.json`. Kết quả scheduler/UI harness: `artifacts/2026-11-09-review-fixes/core-regression-results.txt`.

## Trạng thái cuối

Đã đồng bộ đúng acc2/T1Luc1fer và acc3/MXGxLucifer từ JSON người dùng. Tự động scan/đúc và auto bán giáp bật lại; favorite tắt. Timer và ngưỡng skin giữ cấu hình hiện tại. Chi tiết trạng thái không nhạy cảm tại `artifacts/2026-11-09-dynamic-accounts/final-state.json`.
