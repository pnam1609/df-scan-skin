# Chỉnh ngưỡng skin bằng JSON

File nguồn duy nhất trên PC: `F:\Workspace\DFScanSkin\skin_limits.json`.

## Cấu trúc version 2

`alert` có ngưỡng riêng theo hạng **S/A/B/C** của từng súng. `report` vẫn là **một số chung** cho súng đó. Cả hai điều kiện đều so sánh **nhỏ hơn**; bằng ngưỡng thì không tính.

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

Ví dụ muốn đổi từng hạng QBZ95, có thể sửa S=7000, A=5000, B=3500, C=2500 và report=7000. File hiện tại chưa dùng các số ví dụ này; bốn hạng đều được khởi tạo bằng mức cũ.

| Nhóm | Mỗi alert S/A/B/C ban đầu | report |
| --- | ---: | ---: |
| VECTOR | 3000 | 6000 |
| M7 | 8000 | 15000 |
| CI19 | 6000 | 12000 |
| 11 súng còn lại và defaults | 4000 | 8000 |

JSON có đủ 14 mã súng. Sửa chính record trong `skins` để đổi một súng. `defaults` chỉ dùng cho mã chưa có record; không ghi đè các dòng súng đã khai báo.

Dùng số nguyên, ví dụ `3500`; không ghi `3k5`, `3.500`, chuỗi `"3500"`, comment hoặc dấu phẩy cuối. Giữ đủ bốn khóa S/A/B/C trong mỗi `alert`. Alert có thể lớn hơn report vì đây là hai điều kiện độc lập.

## Trạng thái áp dụng

Đã triển khai code, cài APK và đồng bộ JSON v2 lên điện thoại. Parser vẫn đọc được v1 bằng cách mở rộng alert chung thành bốn mức bằng nhau. File hiện tại giữ ngưỡng cũ cho cả bốn hạng; bạn có thể chỉnh từng mức sau này.

Các lần chỉnh ngưỡng tiếp theo chỉ cần sửa file và chạy:

```powershell
.\scripts\Sync-SkinLimits.ps1
```

Có thể chỉ kiểm tra file, không đồng bộ:

```powershell
.\scripts\Sync-SkinLimits.ps1 -ValidateOnly
```

Đường dẫn runtime vẫn là:

```text
/sdcard/Android/data/com.dfscan.fbotbridge/files/skin_limits.json
```

App ưu tiên JSON runtime; nếu chưa có thì dùng asset được Gradle chép từ file root. Sửa file trên PC chưa tự thay file trên điện thoại. Một listing nên dùng một snapshot cấu hình cho alert/report; report tiếp tục dùng ngưỡng chung, không tách thành bốn mức.

App OCR giá/hạng từng ô và chọn đúng mức theo súng+hạng. Hạng `?` không gửi alert, nhưng vẫn được ghi report nếu đủ giá. Cùng súng và cùng giá nhưng khác hạng được chống trùng riêng; lịch sử cũ chưa có hạng vẫn được giữ để tránh phát lại ảnh cũ.

Lệnh bridge `skin_limits code=QBZ95 grade=S` trả cả bốn mức và `alertLimit` của S. `skin_limit_set name=QBZ95 grade=S alert=7000 report=8000` chỉ đổi S và đặt report theo số truyền vào, giữ ba hạng còn lại. Bỏ `grade` sẽ đặt cả bốn alert bằng số `alert`, để tương thích lệnh cũ. Setter ghi JSON runtime; đồng bộ từ PC sau đó sẽ dùng lại file PC.

Chi tiết triển khai/kiểm tra: [grade-alert-limits-implementation.md](grade-alert-limits-implementation.md).

## Skin bậc IV

`tierIV.skins` dùng identity gồm cả súng và collection, ví dụ `aug_bespoke_design` khác `aug_mandate_of_heaven`. Có sáu identity đang quét: AUG/CI-19/Desert Eagle Bespoke Design và AUG/P90/SR-25 Mandate of Heaven.

```json
"p90_mandate_of_heaven": {
  "alert": { "S": 300, "A": 280, "B": 250 },
  "report": { "S": 400, "A": 400, "B": 400, "C": 400 }
}
```

Tier IV chỉ dùng Displayed Only và Price tăng dần. Một hạng không có trong `alert` sẽ không gửi cảnh báo; vì vậy C mặc định chỉ vào daily. `report` cần đủ S/A/B/C. Các mức dùng so sánh nhỏ hơn, nên S250 được alert dưới300 và cũng vào daily dưới400; C230 chỉ vào daily.

Alert Tier IV chọn đúng listing để đọc countdown, gửi `Available on HH:mm:ss dd/MM`, và bấm favorite khi checkbox tương ứng bật. Checkbox mặc định tắt.

Daily lọc lại dữ liệu đã ghi theo ngưỡng JSON hiện tại của từng identity và hạng. Ví dụ đổi report.C từ400 xuống200 thì C230 đã ghi sẽ không còn trong báo cáo. Script đồng bộ kiểm tra cả phần Tier IV trước khi upload; chuỗi số hoặc thiếu hạng report sẽ bị từ chối.
