# Sửa sau review Tier IV — 14/11/2026

## Thay đổi source

1. `FlowEngine.kt`: alert Tier IV chọn đúng card, dùng cùng bước `availableAt()` như Tier V để đọc countdown và cộng vào giờ hiện tại; lưu timestamp vào observation/Candidate. Favorite tuân theo checkbox hiện có, mặc định tắt. Đã bỏ bypass `requiresAvailability=false`.
2. Recovery cuộn dừng kéo ngược ngay khi tìm lại overlap, kể cả0/±1/±2 px. Nếu còn cùng/cửa sổ phía trước, thử kéo ngắn có giới hạn cho đến khi có tiến độ xuống. Không tiêu hao vòng quét ngoài để quay đi quay lại hàng cũ; không chấp nhận kết quả cuối vẫn cuộn ngược.
3. `TierIvMarketVision.kt`: ba Bespoke cũng bắt buộc xác nhận collection, tương tự ba Mandate. Thêm anchor chữ Bespoke; tên súng CI-19 rút gọn không còn đủ để chấp nhận skin.
4. `SkinData.kt`: daily Tier IV lọc lại ledger theo identity+hạng bằng một snapshot JSON hiện tại, gồm cả tổng số listing. Đổi C400 xuống200 loại C230 đã ghi; không đổi ngưỡng Tier V.
5. `Sync-SkinLimits.ps1`: kiểm tra cả schema Tier IV trước upload, gồm số nguyên dương, report đủ S/A/B/C và identity sau normalize. Kết quả được đối chiếu với parser Android thực tế.

Test live phát hiện thêm chữ Desert Eagle có điểm khớp chi tiết0.947 nhưng bị bộ lọc ảnh thô bỏ sớm. Chỉ phần xác nhận preview Tier IV được cho refine trước rồi vẫn áp ngưỡng0.86; mặc định của `Vision` không đổi. Tên collection ở cuối marquee dài có thể chưa hiện sau4.5s, nên ngân sách chờ preview là8s, yêu cầu hai frame xác nhận.

## Kiểm tra

- Build offline `:app:assembleDebug` thành công, APK cuối đã cài.
- 11 ca recovery dùng block production và `SkinListVision.overlapShift` thật, gồm0/+1/-2, giới hạn retry và vòng đời bitmap.
- 60 đối chiếu preview collection đúng/sai trên ảnh thật, gồm Desert Eagle live, AUG Bespoke/Mandate cùng súng và SR-25 có tên collection còn bị che.
- Hàm production chọn card/availableAt và OCR được kiểm tra trên ảnh IV22m23s,21m18s, listing đã mở bán, favorite bật/tắt và từ chối đọc ô chưa được chọn.
- 17 ca validator sync được đối chiếu parser Android; regression daily kiểm tra đổi ngưỡng, biên bằng ngưỡng, identity riêng và tương thích JSON cũ.
- Trên app, đổi P90 report.C400→200 loại C230 khỏi daily, giữ S250; cấu hình được khôi phục sau phép thử.
- Recovery được kích hoạt live trong lượt1794593158349: ba bước kéo ngược tìm lại shift-381 rồi tiếp tục V15/15. Lượt này dừng có chủ đích sau khi tìm được lỗi preview; không được tính là full pass.
- Full pass trên APK cuối, run1794594243565: Tier V15/15, IV6/6,12.3phút,15 listing V mở,0 mở trùng,23 hàng V bỏ qua. Hai alert V được Telegram xác nhận SENT.

## Xác nhận giờ mở bán Tier IV

Lượt bổ sung1794595212695 dùng alert test tạm2000 cho riêng CI-19 Bespoke, favorite bật. CI-19 được chọn theo từng card; bốn alert đều SENT với một lần gửi text và ảnh, message377–380:

| Condition | Giá | Available on (UTC+7) | Telegram |
| --- | ---: | --- | ---: |
| B | 750 | 02:14:39 14/11 | 377 |
| A | 800 | 01:52:35 14/11 | 378 |
| S | 800 | 02:06:16 14/11 | 379 |
| S | 900 | 02:16:57 14/11 | 380 |

Ảnh detail B750 hiển thị countdown26m8s; ảnh S900 hiển thị28m17s. Cả hai thấy sao vàng và toast `Marked as Favorites`, đúng card đang chọn. Hai item cùng giá800 có timestamp khác nhau. Lượt bổ sung được dừng có chủ đích sau khi xác nhận gửi, khi người dùng hỏi về ngưỡng test2000; không tính nó là full pass thứ hai.

Các tin750/800/900 là tin thử với ngưỡng tạm2000, không phải ngưỡng vận hành. Chúng không có nhãn TEST riêng trong caption, đã gây nhầm và được giải thích với người dùng. Không còn tin test chờ gửi.

## Trạng thái cuối

- Đã khôi phục chính xác bytes JSON runtime trước test; root `skin_limits.json` không bị đổi ngưỡng test.
- Đã đối chiếu cả JSON runtime và asset trong APK thực đang cài: sáu identity IV đều alert S<300,A<280,B<250,không C; daily S/A/B/C<400.
- Favorite checkbox OFF; các item đã favorite trong test vẫn là item đã thêm yêu thích.
- Skin scan, automation chế tác, auto-sell ON; acc2/acc3 enabled.
- Wake kế tiếp02:10:12 14/11/2026, đúng30phút sau thời điểm bắt đầu scan bổ sung. Không còn queue Telegram pending/error.

Evidence chi tiết nằm trong `.recon/luna-review-fixes/`: `final-summary.json`, `iv-alert-test-summary.json`, `restored-verification.json`, `live-report-check.json`, `ci19-B-750-detail.png`, `ci19-S-900-detail.png` và các thư mục regression.
