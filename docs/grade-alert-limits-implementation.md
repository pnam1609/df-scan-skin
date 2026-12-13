# Alert theo súng và hạng S/A/B/C — triển khai 09/11/2026

## Hành vi đã áp dụng

- JSON v2: alert gồm S/A/B/C riêng cho mỗi súng, report vẫn một Int. Bốn mức ban đầu bằng ngưỡng cũ của súng. Root JSON không bị thay bằng các mức dùng trong test.
- Parser đọc cả v1 và v2. V1 scalar được mở rộng trong bộ nhớ; v2 bắt buộc đủ bốn hạng, các giá trị nguyên dương. Sai/thiếu hạng báo lỗi rõ ràng.
- Mỗi listing lấy một cấu hình. Trần đọc giá là `max(report, alert.S, alert.A, alert.B, alert.C)`; sau OCR từng ô mới chọn ngưỡng thật theo grade.
- Cảnh báo so sánh `price < alertFor(grade)`; bằng ngưỡng không gửi. Caption nhận đúng `alertLimit` của hạng đó, vẫn giữ Available on và gửi ngay tại listing.
- Report độc lập: ghi ledger trước nhánh skip alert. Hạng chưa rõ không chọn ngưỡng giả và không gửi/favorite, nhưng giá đủ report vẫn được ghi với grade chưa rõ.
- Key mới `account|code|grade|price`: khác hạng cùng giá không bị gộp. Lịch sử/reservation cũ không có hạng vẫn chặn theo phạm vi cũ; không xóa hoặc đoán grade để migrate. IN_FLIGHT/UNCERTAIN và cơ chế không retry sau POST được giữ.
- API bridge query/describe trả đủ bốn mức. Setter có grade chỉ đổi hạng đó, setter scalar cũ đổi cả bốn; toàn bộ file ghi ra v2 và giữ ngưỡng các súng khác.
- Script sync validate v1/v2 và hỗ trợ `-ValidateOnly`.

## File thay đổi

- `SkinLimits.kt`: model/parser/validation/serializer/setter/describe.
- `FlowEngine.kt`: điều kiện và proof per-cell, max read cap, report độc lập, key có grade; các caller phụ cũng dùng cùng ngưỡng/sender thay scalar cũ.
- `SkinAlertDelivery.kt`, `SkinAlertState.kt`: grade-aware key và tương thích key cũ; grade chưa rõ không gửi HTTP.
- `BridgeService.kt`: query/setter theo grade; diagnostic trên ảnh cho biết ngưỡng và quyết định alert/report của từng ô.
- `scripts/Sync-SkinLimits.ps1`: validator và sync nguyên tử như trước.
- Tài liệu JSON, plan và kết quả kiểm tra được cập nhật.

## Kiểm tra

JVM harness dùng source parser và SkinData thực tế:

- V1/v2 tương đương trên đủ 14 súng/defaults khi bốn mức bằng nhau.
- S/A/B/C có mức khác nhau; dưới/bằng/trên; max read cap; unknown grade; alert cao hơn report và ngược lại.
- Alias QBZ, mã template cũ; cấu hình thiếu hạng, số âm/chuỗi/quá Int, sai version/report, mã trùng sau normalize.
- Report thực tế giữ một ngưỡng: giá alert-only không vào daily; unknown grade giá đủ report được giữ; đổi report lọc lại đúng tổng/danh sách.
- Setter toàn bộ/một hạng, invalid không ghi, v1 migrate toàn file không mất mức khác. Primitive rename của bản test được mô phỏng cho Windows; setter production thật được kiểm tra riêng trên Android.

Sender/state harness: S và A cùng giá tạo hai lần gửi riêng; lặp cùng grade bị chặn; grade `?` không gửi; legacy SENT và IN_FLIGHT/UNCERTAIN vẫn chặn; reservation trước HTTP và chống retry timeout giữ nguyên.

Trên Android, không mở game hoặc gửi Telegram để chạy các test dưới:

1. APK mới đọc runtime v1 và trả bốn mức 4000 như cũ.
2. Setter S=30000 migrate cả file sang v2, giữ M7/các súng khác/defaults.
3. Setter C=10000, report=15000, sau đó B=3500 giữ các hạng còn lại.
4. Trên ảnh MK4 thật đã lưu: C giá 12345 được OCR đúng và chỉ đạt report; S giá 27777 chỉ đạt alert ở S=30000. Read cap 30000 không bỏ mất S dù report chỉ 15000.
5. Grade D bị từ chối, file không đổi; scalar setter đặt lại đủ bốn hạng.
6. Khôi phục/sync root JSON v2 rồi đối chiếu query đủ 14 súng và file từng byte.

Build `:app:assembleDebug` thành công, APK đã cài. Các test Android setter/diagnostic dùng cấu hình tạm trong lúc alarm tắt; đã khôi phục toàn bộ về root JSON trước khi bật lịch lại.

## Bằng chứng và trạng thái cuối

`artifacts/2026-11-09-grade-alerts/` chứa kết quả JVM, kết quả setter/ảnh diagnostic Android, bản runtime trước/sau và trạng thái cuối. Test chống trùng theo grade nằm trong `artifacts/2026-11-09-akm-duplicate/state-regression-results.txt`.

Runtime v2 bằng từng byte với `skin_limits.json` root. Tự động scan/đúc bật, auto bán giáp bật, favorite tắt. Các thông tin account và lịch sử gửi không bị xóa. Các lần người dùng chỉnh ngưỡng sau chỉ cần đồng bộ file, không sửa Kotlin/build lại.
