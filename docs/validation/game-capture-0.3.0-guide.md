Historical guide:0.3.0 installation was blocked by Play Protect. Current0.3.1 omits the observer/game-capture capability, so the steps below do not apply. See the wave05 review; do not change device protections to follow this old guide.

# Thử chụp chợ — DFScanSkin0.3.0

Bản này tự mở game và lấy cặp ảnh cục bộ để hiệu chuẩn. Chưa tự điều hướng bộ lọc, phân tích các ảnh game này, gửi Telegram hoặc chạy30 phút/lượt. Bạn không cần tự chụp rồi tải ảnh lên.

1. Cài cập nhật `Download/DFScanSkin-0.3.0.apk` trên điện thoại.
2. Trong DFScanSkin, chọn **Mở Cài đặt trợ năng**, tìm **DFScanSkin — Xác nhận cửa sổ game**, đọc và cấp quyền nếu đồng ý. Quay lại app; trạng thái cần báo đã bật/kết nối. Ứng dụng hiện chỉ kiểm tra cửa sổ game, chưa gửi thao tác bấm.
3. Chuẩn bị game ở màn hình chợ cần hiệu chuẩn một lần, rồi quay lại DFScanSkin. Đây là đầu vào hiệu chuẩn ban đầu; luồng quét cuối cùng vẫn là tự động.
4. Chọn **Bắt đầu phiên chụp trò chơi**. Cấp quyền thông báo để có nút Dừng khi ở game, rồi chấp thuận hộp thoại chụp Android bằng **Start now**. Mỗi phiên cần xác nhận mới.
5. App sẽ mở lại Delta Force. Khi màn hình chợ hiện, giữ nguyên khoảng 10 giây rồi quay lại DFScanSkin xem kết quả. Trong lúc chụp, mở ứng dụng khác/kéo lớp phủ/khóa màn hình có thể dừng phiên và xóa cặp dở. Muốn dừng có thể dùng thông báo của phiên.
6. Báo trạng thái và mã chẩn đoán nếu có. Không gửi token hay dữ liệu đăng nhập. Ảnh vẫn ở vùng riêng của app; bộ theo dõi không phân biệt chợ với các màn hình khác của game, vì vậy chỉ bắt đầu từ màn hình đã chuẩn bị.

Khi mở 0.3.0, app cũng làm mới catalog để đối chiếu GPT 5.6. Chẩn đoán chỉ lưu tên/slug model và thời điểm, không lưu token hoặc thông tin tài khoản. Root kiểm tra bản ghi sau khi bạn mở app; chưa tự đổi sang model khác.

Kết quả còn cần kiểm chứng trên POCOF3: mở game thành công, đúng chiều ảnh và nội dung chợ, phản ứng khi rời game/khóa/thu hồi quyền, khôi phục phiên, và giới hạn lớp phủ mà Android quan sát được. Bản build110 kiểm thử không thay thế thử nghiệm này.
