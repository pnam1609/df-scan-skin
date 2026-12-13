# Plan: ngưỡng alert theo súng và hạng S/A/B/C

## Phạm vi đã thực hiện

Đã đổi `skin_limits.json` ở root sang version 2. Mỗi `alert` có bốn số S/A/B/C; `report` vẫn là một số chung cho từng súng. Plan bên dưới đã được triển khai, build/cài APK và đồng bộ runtime v2 sau khi người dùng yêu cầu áp dụng code. Kết quả: [grade-alert-limits-implementation.md](grade-alert-limits-implementation.md).

```json
"QBZ95": {
  "alert": {
    "S": 4000,
    "A": 4000,
    "B": 4000,
    "C": 4000
  },
  "report": 8000
}
```

Người dùng có thể chỉnh riêng bốn số trong `alert`. Các giá trị khởi tạo giữ đúng ngưỡng cũ:

| Nhóm | S | A | B | C | report |
| --- | ---: | ---: | ---: | ---: | ---: |
| defaults và 11 súng thường | 4000 | 4000 | 4000 | 4000 | 8000 |
| M7 | 8000 | 8000 | 8000 | 8000 | 15000 |
| CI19 | 6000 | 6000 | 6000 | 6000 | 12000 |
| VECTOR | 3000 | 3000 | 3000 | 3000 | 6000 |

## 1. Đọc cấu hình tại SkinLimits.kt

- Thay `Limit.alert: Int` bằng cấu trúc bốn hạng, giữ `report: Int`. Cung cấp `alertFor(grade): Int?` và `maxAlert`.
- Version 2 yêu cầu đủ S/A/B/C, các ngưỡng là số nguyên dương trong phạm vi Int. Sai/thiếu trường phải báo đúng đường dẫn, ví dụ `skins.MK4.alert.S`.
- Tiếp tục đọc version 1 bằng cách nhân scalar alert thành bốn mức bằng nhau trong bộ nhớ. Đây là tương thích để cập nhật APK trước rồi mới đồng bộ JSON v2; không tự ghi đè file PC/runtime đang được người dùng chỉnh.
- `defaults` áp theo đúng mã súng chưa khai báo như trước. Một record v2 thiếu hạng là cấu hình lỗi, không âm thầm thay bằng hạng khác/default/max.
- Một listing dùng một snapshot cấu hình cho cả đọc giá, chọn ngưỡng alert và report; tránh trộn hai bản file nếu file thay trong lúc scan.

## 2. Chọn ngưỡng sau khi OCR từng ô

FlowEngine.kt hiện đã OCR giá từng ô và đọc `grade` S/A/B/C trong `readCheapCells()`.

Trình tự sửa:

1. Lấy ngưỡng đọc sơ bộ `max(report, alert.S, alert.A, alert.B, alert.C)` của súng hiện tại. Không dùng report hoặc một hạng riêng làm trần, vì sẽ bỏ sót item đủ alert cao hơn.
2. Đọc giá và hạng cho từng ô dưới trần đó.
3. Với từng ô, lấy `alertLimit = alertFor(cell.grade)` và so sánh **price < alertLimit**. Bằng ngưỡng không cảnh báo.
4. Quyết định kiểm tra tên trên proof, chọn item, favorite theo cờ, OCR Available in và gửi ngay phải dùng điều kiện theo hạng vừa chọn. Điều kiện `cells.any` kiểm tra proof cũng phải đổi theo từng ô, không chỉ sửa chỗ gửi cuối.
5. `Candidate.alertLimit` có thể tiếp tục là một Int đã resolve theo hạng, nên caption vẫn `Elite S/A/B/C`, `Available on ...`, `Warning < <ngưỡng đúng hạng>`.
6. Report so sánh riêng **price < report**, bất kể alert hạng đó cao/thấp hơn. Không tạo bốn ngưỡng report. `SkinData.buildReport()` tiếp tục lọc bằng `.report` chung.

Ví dụ sau khi người dùng chỉnh QBZ95: S=12000, A=7000, B=4000, C=2500, report=8000. S giá 10000 vẫn được đọc và cảnh báo nhưng không vào daily; A giá 7500 chỉ vào daily; C giá 2500 không cảnh báo vì bằng ngưỡng, vẫn vào daily.

Nếu OCR trả `?`, không tự chọn S, C hoặc ngưỡng cao nhất. Có thể đọc lại vùng hạng với số lần giới hạn; nếu vẫn chưa rõ thì ghi `SKIP_UNKNOWN_GRADE`, giữ ảnh/log và bỏ alert item đó. Report vẫn xét theo giá và có thể lưu hạng chưa rõ theo cơ chế hiện tại. Không đặt reservation hay bấm favorite cho alert chưa xác định hạng.

Hiện `SkinData.append()` nằm sau lời gọi gửi trong vòng candidate. Khi triển khai phải tách điều kiện ghi report khỏi nhánh bỏ alert: không dùng `continue` vì grade `?` trước chỗ ghi report, làm mất item vẫn đủ điều kiện daily.

## 3. Giữ chống gửi trùng khi thêm grade

Khóa hiện tại `account|code|price` chưa phân biệt hai item cùng súng/cùng giá nhưng khác hạng. Khi chuyển sang ngưỡng theo hạng, dùng helper chung tạo khóa mới `account|code|grade|price` cho kiểm tra trước OCR, reservation và gửi; tránh ba nơi tự ghép khác nhau.

- Giữ cơ chế reservation trước HTTP và phân biệt SENT/UNCERTAIN đã sửa cho lỗi AKM. Không retry một ảnh khi đã gửi body nhưng mất phản hồi.
- Giữ kiểm tra các key cũ để không phát lại ảnh đã gửi. Key cũ không có grade được giữ chặn theo phạm vi cũ, không đoán grade để migrate. Các record mới có grade sẽ phân biệt được S/A/B/C.
- IN_FLIGHT/UNCERTAIN cũ vẫn phải chặn; không xóa chúng chỉ vì version JSON thay đổi.
- Giữ report/dedup ledger cũ trong phạm vi công việc này; thay đổi ngưỡng alert không tự thay quy tắc đếm listing trong daily.

## 4. Cập nhật các consumer và công cụ

| Chỗ | Cần cập nhật |
| --- | --- |
| SkinLimits.describe | In S/A/B/C và report, không còn formatter giả định alert là Int |
| BridgeService skin_limits | Trả alert object bốn hạng; tùy chọn grade có thể trả resolved alert |
| BridgeService skin_limit_set / SkinLimits.setByName | Cho sửa một hạng; nếu giữ lệnh scalar cũ, quy định rõ scalar cập nhật cả bốn và trả thông tin áp dụng. Ghi v2, không làm mất ba hạng còn lại |
| FlowEngine đường scan chính | Trần max bốn hạng; eligibility per-cell; proof/Available/favorite/caption đúng ngưỡng |
| Các caller cũ processSkin / SkinLimits.alert | Rà cả đường phụ/diagnostic, sửa caller cùng contract hoặc báo không hỗ trợ; không để code scalar cũ quyết định theo max |
| SkinData | Giữ report scalar; bảo đảm snapshot v1/v2 đều đọc được và report không phụ thuộc hạng |
| Sync-SkinLimits.ps1 | Validate version 2 và bốn hạng; có thể giữ đọc v1 để tương thích, thay file runtime nguyên tử như trước |
| Gradle asset | Vẫn đóng gói duy nhất JSON root; chỉ build/cài v2 sau khi parser đã hỗ trợ |

## 5. Kiểm tra và triển khai khi bắt đầu sửa code

- Parser: v1/v2 tương đương khi bốn alert bằng nhau; đủ 14 súng/defaults; thiếu hạng, số âm/chuỗi, mã trùng chuẩn hóa phải báo lỗi.
- So ngưỡng: từng S/A/B/C đúng súng; giá dưới/bằng/trên; alert cao hơn report và ngược lại; trường hợp hạng `?` không báo sai.
- Nhiều ô cùng màn: grade khác nhau dùng ngưỡng khác nhau, không chỉ xét ô đầu. Hai hạng cùng giá không chặn nhau với key mới; cùng key vẫn không gửi trùng.
- Report: giữ một ngưỡng cho súng và tổng/danh sách nhất quán.
- Regression Available on, favorite OFF/ON, gửi ngay và trường hợp timeout sau POST chỉ gửi một lần.
- Kiểm tra output bridge/setter/script, build APK đọc được cả v1/v2. Cài APK trước trong khi runtime vẫn v1; sau đó mới đồng bộ file v2 người dùng đã chỉnh.

APK và script hiện hỗ trợ v1/v2. File root v2 đã được đồng bộ sau khi các kiểm tra parser, setter Android và quyết định từng ô đạt yêu cầu; các mức thử đã được khôi phục theo đúng file root.
