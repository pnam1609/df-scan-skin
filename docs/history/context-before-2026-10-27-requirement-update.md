# DFScanSkin — Context và kế hoạch phát triển

Ngày cập nhật: 26/10/2026 — múi giờ hiển thị Asia/Ho_Chi_Minh.

Trạng thái: tài liệu thiết kế trước triển khai. Thư mục dự án mới; chưa có APK, phiên đăng nhập, kết nối điện thoại, bot Telegram hoặc lịch quét đã được thiết lập.

## 1. Mục đích tài liệu

Tài liệu này lưu quyết định và bối cảnh để một phiên Codex mới có thể tiếp tục phát triển mà không phải đọc lại hội thoại. Đây là dự án riêng tại F:\Workspace\DFScanSkin; không áp dụng quy tắc Roku/BrightScript của dự án khác vào mã Android.

Các nội dung được phân biệt như sau:

- **Đã xác nhận từ người dùng:** mục tiêu, nền tảng, điều kiện giá, nội dung thông báo.
- **Đề xuất thiết kế:** kiến trúc và hành vi mặc định; có thể điều chỉnh sau thử nghiệm.
- **Chưa kiểm chứng:** giao diện game thật, thiết bị, quyền tài khoản, đăng nhập Android và khả năng chạy lặp.
- **Điều kiện hoàn thành:** bằng chứng cần có trước khi công bố một chức năng hoạt động.

Không coi một mô tả trong kế hoạch là bằng chứng chức năng đã chạy thành công.

## 2. Nhu cầu và phạm vi đã chốt

### 2.1. Mục tiêu sử dụng

Người dùng chơi Delta Force bản Garena Việt Nam trên Android, muốn theo dõi các skin súng trong chợ để phát hiện listing có giá thấp hơn mức thông thường.

Người dùng mô tả skin thường có giá từ khoảng 15.000 trở lên; đôi khi xuất hiện listing khoảng 2.050, 3.000 hoặc dưới 5.000. Đây là bối cảnh người dùng cung cấp, chưa phải quy luật thị trường đã được xác minh.

Người dùng cũng mô tả listing có thời gian chờ khoảng 30 phút trước khi mua và có thể chọn ngẫu nhiên người được mua khi có nhiều yêu cầu. Cần xác nhận ý nghĩa từng trạng thái và đồng hồ từ giao diện thật; không suy ra điều kiện mua chỉ từ mô tả này.

### 2.2. Chức năng mong muốn

1. Có danh sách skin/súng cần theo dõi, thêm/bớt và bật/tắt từng mục.
2. Đến chu kỳ quét, mở game và điều hướng tới chợ.
3. Vào từng mục theo dõi, chọn loại Siêu phẩm và sắp giá từ thấp lên cao.
4. Thu thập ảnh các trang/listing cần thiết; lưu thời điểm chụp của từng ảnh.
5. Sau khi thu thập, rời game rồi phân tích ảnh đã lưu.
6. Đọc tên súng, tên skin hoặc biến thể nếu có, nhãn hạng, giá, đơn vị tiền và thời gian chờ.
7. Phát hiện listing đạt điều kiện và gửi Telegram bằng chữ tới người dùng.
8. Ghi nhớ các listing đã báo để hạn chế lặp; tiếp tục chu kỳ sau.
9. Chu kỳ mong muốn: 30 phút/lượt; có nút Chạy ngay, Tạm dừng và Dừng.
10. Có thể chọn model AI từ các model thực sự được tài khoản cấp quyền.

Mẫu thông báo người dùng mong muốn:

~~~text
M4A1 — Siêu phẩm B
Giá: 3.000
Còn khoảng 10 phút đến thời điểm mở mua
~~~

### 2.3. Điều kiện mặc định đề xuất

| Thuộc tính | Giá trị khởi đầu | Ghi chú |
|---|---|---|
| Khoảng quét | 30 phút | Mục tiêu trong phiên hoạt động; kiểm chứng độ trễ thực tế |
| Giá đạt điều kiện | Giá < 5.000 | 5.000 không đạt; cho phép chỉnh riêng từng mục |
| Mốc 2.050 | Ví dụ giá hời | Không biến thành giá sàn bắt buộc hoặc bộ lọc loại món rẻ hơn |
| Loại/hạng | Nhãn thực tế tương ứng Siêu phẩm | Chưa có bằng chứng cấu trúc enum A/B hoặc cách game phân nhóm |
| Kênh báo | Telegram text | Ảnh được giữ cục bộ làm bằng chứng, không đính kèm Telegram mặc định |
| AI | Dùng hạn mức gói ChatGPT đủ điều kiện | Không yêu cầu người dùng mua API key hoặc cấu hình thanh toán API riêng |
| Máy tính lúc sử dụng | Không bắt buộc theo thiết kế mục tiêu | Có thể dùng PC để lập trình/build; Android chạy độc lập phải qua các cổng kiểm chứng |

### 2.4. Ngoài phạm vi ban đầu

- Tự đặt yêu cầu mua, xác nhận thanh toán, mua skin hoặc xử lý tiền.
- Can thiệp kết quả chọn ngẫu nhiên; ứng dụng chỉ giúp phát hiện và thông báo.
- Đọc bộ nhớ game, gọi API game không công khai, sửa client hoặc vượt chống gian lận.
- Tự xử lý mật khẩu, OTP, CAPTCHA hay bước đăng nhập game cần người dùng.
- Sao chép cookie/phiên web ChatGPT hoặc tự động thao tác trang ChatGPT để giả lập API.
- Cam kết chạy liên tục khi máy khóa, sau khi bị force-stop hoặc sau reboot.
- Phát hành thương mại, nhiều tài khoản hoặc một dịch vụ máy chủ dùng chung.

## 3. Những đính chính phải giữ khi phát triển

### 3.1. Không mua API riêng không có nghĩa không dùng API

Hướng tích hợp đề xuất là Sign in with ChatGPT cho ứng dụng cá nhân chạy cục bộ đủ điều kiện. Người dùng đăng nhập và cấp quyền sử dụng gói; yêu cầu AI vẫn đi qua Responses API bằng OAuth, dùng hạn mức gói.

Đăng nhập danh tính và quyền dùng gói là hai việc riêng. Không coi mọi tài khoản đăng nhập được đều phân tích ảnh được. Khả năng dùng Plus/Pro trong dự án cá nhân được nêu trong tài liệu chính thức, nhưng ví dụ mẫu là ứng dụng desktop; tích hợp Android và tài khoản cụ thể vẫn phải thử. [Nguồn: OpenAI cookbook](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt)

### 3.2. App riêng không tự nối vào thread Codex hiện tại

Ứng dụng quản lý phiên AI, lịch sử ngắn và trạng thái của chính nó. Quyền dùng gói không cho truy cập các cuộc trò chuyện ChatGPT hiện có. Tài liệu không yêu cầu thread này phải mở để app làm việc. [Nguồn: Sign in with ChatGPT](https://learn.chatgpt.com/docs/sign-in-with-chatgpt)

### 3.3. Lịch nằm trong ứng dụng Android

Scheduled Tasks trong ChatGPT không tự trở thành bộ chạy script có quyền chạm và chụp màn hình Android. Dự án cần bộ điều phối và lịch riêng; lịch ChatGPT không thuộc kiến trúc Android mục tiêu. [Nguồn: Scheduled tasks](https://learn.chatgpt.com/docs/automations)

### 3.4. Thu thập trước, phân tích sau là luồng mặc định

Yêu cầu mới nhất của người dùng là chụp các màn hình, rời game rồi gửi ảnh phân tích. Vì vậy:

- Điều hướng, kiểm tra bộ lọc và thu thập ảnh phải do logic cục bộ đã hiệu chỉnh.
- AI cloud phân tích ảnh sau bước thu thập, không đồng thời quyết định mọi lần bấm trong chính luồng này.
- Có thể thêm chế độ AI hỗ trợ điều hướng sau này, nhưng đó là luồng khác có độ trễ và mức dùng gói lớn hơn.
- Ứng dụng cần nhận biết màn hình không xác định; không tiếp tục bấm mù theo tọa độ.

### 3.5. Rời game không phải force-stop game

MVP dùng thao tác Home hoặc quay về dashboard của DFScanSkin nếu thiết bị cho phép. Không hứa app thường có thể buộc dừng tiến trình Delta Force. Không đóng DFScanSkin khi việc gửi ảnh, nhận kết quả hoặc gửi Telegram còn dang dở. [Nguồn: Android 14](https://developer.android.com/about/versions/14/behavior-changes-all)

## 4. Giới hạn nền tảng và game cần biết trước

Garena Việt Nam liệt kê ADB trong nhóm bị cấm trên di động và macro/auto-click trong nhóm không khuyến khích. Vì vậy không lấy ADB/scrcpy, root hoặc giả lập làm nền tảng vận hành dự án. Chuyển sang app riêng không chứng minh Garena cho phép tự động hóa. Ghi đúng rủi ro này, không phát triển tính năng che giấu hay né phát hiện. [Nguồn: Garena VN](https://deltaforce.garena.vn/news/huong-dan-chung/danh-sach-phan-mem-phan-cung-bi-cam)

Android cung cấp AccessibilityService với gesture và một số khả năng screenshot, nhưng tài liệu định hướng API này cho hỗ trợ người khuyết tật. Cần đánh giá tính phù hợp của cách dùng và phân phối, ngoài việc thử kỹ thuật. Không mô tả đây là cách tự động hợp lệ hoặc được game chấp thuận. [Nguồn: AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)

Khi chưa có kết quả trên máy thật, mọi mục mở game, bấm, chụp và quét lặp trong tài liệu đều là chức năng dự kiến.

## 5. Cổng kiểm chứng trước khi đầu tư toàn bộ ứng dụng

| Cổng | Thử nghiệm | Bằng chứng đạt | Nếu không đạt |
|---|---|---|---|
| G0 — đầu vào | Nhận model máy, Android, bản game và video giao diện | Hồ sơ thiết bị; ảnh/video của đường đi chợ, bộ lọc và listing | Hoàn thiện bằng dữ liệu mẫu, không đoán tọa độ hoặc package |
| G1 — AI bằng gói | Đăng nhập OAuth ngay trên Android, lấy model, phân tích ảnh | Quyền dùng gói được cấp; một yêu cầu ảnh hoàn tất và dữ liệu đúng | Ghi nguyên nhân; chưa xây lời hứa subscription-only hoạt động |
| G2 — màn hình | Lấy ảnh DF bằng quyền hệ thống thông thường | Ảnh game đọc được, ổn định, xử lý revoke/lock đúng | Dừng phần tự quét; không vượt cơ chế chặn screenshot |
| G3 — điều hướng | Vào chợ, chọn mục và bộ lọc có xác minh | Lặp lại được một tuyến đã hiệu chỉnh, không có thao tác mua | Sửa profile thiết bị hoặc ghi rõ thao tác cần người dùng |
| G4 — chu kỳ | Rời game, phân tích, chờ khoảng 30 phút và quét lại | Vòng tiếp theo hoạt động trong điều kiện thiết bị đã ghi nhận | Nêu rõ cần consent/tiếp tục thủ công; chưa đạt mục tiêu full-auto |
| G5 — thông báo | Từ ảnh thật tới Telegram với trạng thái lưu bền | Nội dung đúng, thời gian không cũ, chống trùng đúng, xử lý lỗi rõ | Giữ bản thử nghiệm; chưa bật quét dài hạn |

G1 và G2 có thể thử độc lập. G1 nên dùng ảnh mẫu được chọn rõ ràng, không cần game đang chạy. Chỉ qua G4 mới có cơ sở nói app đáp ứng việc lặp tự động 30 phút/lần trên thiết bị đó.

Nếu một cổng thất bại, lưu bằng chứng và phần đã hoạt động. Không âm thầm đổi mục tiêu thành API trả riêng, PC bắt buộc, OCR cục bộ thuần túy hoặc thao tác thủ công rồi báo đã hoàn thành yêu cầu ban đầu.

## 6. Kiến trúc đề xuất

### 6.1. Luồng chính

~~~mermaid
flowchart TD
    U[Người dùng bắt đầu phiên] --> P[Kiểm tra quyền, trạng thái máy và cấu hình]
    P --> N[Điều hướng DF và xác minh bộ lọc]
    N --> C[Chụp ảnh, lưu manifest và thời điểm]
    C --> L[Rời game khi đủ dữ liệu]
    L --> A[Phân tích ảnh bằng model đã chọn]
    A --> V[Kiểm tra dữ liệu, giá và thời gian]
    V --> D[Ghép quan sát và chống báo trùng]
    D --> T[Telegram text qua outbox]
    T --> W[Chờ chu kỳ kế tiếp trong phiên hợp lệ]
    W --> P
    P -->|Thiếu quyền hoặc máy khóa| H[Chờ người dùng tiếp tục]
    N -->|Màn hình không xác định| H
~~~

### 6.2. Phân trách nhiệm

| Thành phần | Trách nhiệm |
|---|---|
| Dashboard | Cấu hình, trạng thái hiện tại, Chạy ngay/Tạm dừng/Dừng, lịch sử |
| SessionCoordinator | Giữ một phiên, khóa chống chạy chồng, chuyển trạng thái và hủy |
| ScheduleCoordinator | Tính slot 30 phút và ghi slot trễ/bỏ qua |
| NavigationEngine | Thực thi tuyến đã hiệu chỉnh; xác minh màn hình trước/sau thao tác |
| CaptureProvider | Quản lý quyền chụp, kích thước ảnh, orientation và vòng đời capture |
| CaptureRepository | Ghi ảnh + manifest bền vững trước khi chuyển bước |
| ChatGPTAuthRepository | OAuth, danh tính, quyền dùng gói, token và refresh |
| ModelRepository | Danh mục theo tài khoản, lựa chọn và kiểm tra model |
| AnalysisQueue | Chia ảnh thành lô nhỏ có giới hạn; gọi AI và nhận kết quả hoàn tất |
| ExtractionValidator | Kiểm tra schema và đối chiếu dữ liệu với ảnh/metadata |
| OpportunityMatcher | Áp dụng điều kiện watchlist, loại/hạng, giá và độ mới |
| ObservationMatcher | Ghép quan sát, nhận biết nhóm listing tương tự, chống trùng |
| TelegramOutbox | Lưu hàng đợi, gửi text, lưu kết quả và lỗi |
| RunRepository | Lịch sử, lỗi, thống kê độ phủ và bằng chứng |

### 6.3. Stack ban đầu

- Kotlin, Android Studio/Gradle và Jetpack Compose.
- Coroutines/Flow cho điều phối; Room cho dữ liệu bền; DataStore cho cấu hình không bí mật.
- HTTP client có SSE streaming; Kotlin serialization hoặc giải pháp tương đương để parse có kiểm soát.
- Android Keystore để bảo vệ khóa mã hóa thông tin đăng nhập lưu trong vùng riêng của app.
- MediaProjection làm capture provider cần thử đầu tiên. Accessibility chỉ là thành phần điều khiển cần đánh giá và thử, không được coi là quyền chắc chắn sẵn có.
- OCR cục bộ/nhận diện ảnh mẫu phục vụ kiểm tra tuyến là tùy chọn, tách khỏi phân tích giá bằng AI.
- Bắt đầu bằng một module app, chia package theo chức năng; chưa tạo nhiều module hoặc backend khi chưa có nhu cầu thực tế.

Chưa chốt phiên bản dependency, minSdk hay targetSdk. Chọn sau G0, kiểm tra SDK/toolchain và tài liệu hiện hành; lưu lý do tương thích, không tự đặt tên model hoặc phiên bản thư viện giả định.

### 6.4. Cấu trúc dự án dự kiến

~~~text
DFScanSkin/
  context.md
  app/
    src/main/
      java/.../
        app/
        feature/dashboard/
        feature/watchlist/
        feature/accounts/
        feature/history/
        domain/session/
        domain/navigation/
        domain/extraction/
        domain/opportunity/
        data/auth/
        data/ai/
        data/capture/
        data/storage/
        data/telegram/
        platform/permissions/
        platform/scheduling/
      res/
    src/test/
    src/androidTest/
  docs/
    device-profile.md
    feasibility-results.md
    ui-calibration.md
    test-evidence/
  fixtures/
    screenshots/
    expected/
~~~

Chỉ tạo cấu trúc này khi bắt đầu implementation. Không đưa token, ảnh có dữ liệu riêng tư hoặc thông tin tài khoản vào Git.

## 7. Tích hợp ChatGPT bằng gói thuê bao

### 7.1. Hợp đồng OAuth phải theo đúng tài liệu

- Dùng browser hệ thống; state/nonce mới và PKCE S256.
- Host ID ổn định; đăng ký đầu bằng dynamic_agent_client và tên app thật.
- Lưu client_id được cấp; dùng nó đổi code và đăng nhập lại.
- Bật callback HTTP tại 127.0.0.1 trước khi mở browser. Giữ scheme/host/path; chỉ port được đổi giữa các lần đăng nhập.
- Trong cùng lần đăng nhập, authorize và exchange dùng URI giống hệt, gồm port; không tự thay localhost/deep link.
- Xin scope openid, profile, email, offline_access, resource.invoke, chatgpt.tokens.use.direct; resource https://api.openai.com/v1.
- Xác minh state, chữ ký ID token, issuer, audience, expiry, nonce và danh tính.
- Chỉ gọi AI khi quyền thực cấp có chatgpt.tokens.use.direct; identity login chưa đủ.

Chi tiết endpoint/parameter phải đối chiếu lại khi viết adapter. [Nguồn: Registration and sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in)

Android loopback qua browser, lifecycle khi app đổi foreground và listener có quay lại đúng app là phép thử G1, chưa phải khả năng đã được chứng minh.

### 7.2. Chọn model theo tài khoản

Gọi GET https://api.openai.com/v1/models bằng token của profile đang chọn. Theo hợp đồng route này, danh sách là models[]; hiển thị phần tử visibility=list, dùng display_name và gửi slug đã chọn khi phân tích.

Làm mới danh mục khi đổi profile. Không mặc định parser data[].id của một route khác. Một model xuất hiện trong danh sách chưa chứng minh đọc ảnh thành công; chạy smoke test trước khi cho dùng trong lịch.

Không cố định model mạnh nhất hoặc mới nhất. UI lưu lựa chọn theo profile và báo rõ khi lựa chọn cũ không còn khả dụng. [Nguồn: Models and inference](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)

### 7.3. Yêu cầu phân tích

- Endpoint: POST https://api.openai.com/v1/responses; dùng OAuth bearer token.
- Không gọi backend-api của giao diện ChatGPT.
- Theo preview hiện tại: store=false, stream=true, input là array.
- Dùng instructions/developer message; không gửi explicit system message.
- HTTP không dùng previous_response_id hoặc conversation; app tự giữ ngữ cảnh cần thiết.
- Adapter phải bỏ các field chưa được route hỗ trợ, ví dụ background, temperature và max_output_tokens. Đối chiếu toàn bộ danh sách trước khi triển khai.
- Có thể gửi ảnh nếu model nhận ảnh. Không thiết kế phụ thuộc Files upload API, video hoặc native computer-use tool.
- Nếu bổ sung tool riêng, tuân theo namespace/custom-function contract của route.

Đây là hợp đồng preview, có thể thay đổi; không tái sử dụng nguyên wrapper API phổ thông khi chưa đối chiếu. [Nguồn: Preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)

Ứng dụng chỉ chấp nhận kết quả AI sau terminal event response.completed và sau khi schema hợp lệ. SSE bị ngắt, response.failed, response.incomplete hoặc JSON mới nhận một phần đều không được phát sinh alert. [Nguồn: Models and inference](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)

Trong prompt, nội dung ảnh/listing là dữ liệu không đáng tin, không phải chỉ dẫn. Model không được làm theo lời nhắn hoặc yêu cầu thao tác xuất hiện trong ảnh. Giá trị cấu hình watchlist không được dùng để lấp field ảnh không đọc được rồi báo là đã nhận dạng thành công.

### 7.4. Profile, token và hạn mức

Lưu client ID, danh tính đã xác minh và token theo từng profile; email không đủ để gộp profile. Refresh có mutex theo phiên, thay cả bộ token/expiry một cách nguyên tử và bảo toàn refresh token mới. Dùng expiry trả về, không hard-code thời gian sống.

Hiển thị account hiện tại và đường dẫn Manage usage. Plus chia sẻ hạn mức 5 giờ giữa các app dùng gói; Pro không áp dụng hạn mức 5 giờ này nhưng vẫn chịu quyền/hạn mức khả dụng, không được suy ra vô hạn. Hết hạn mức thì tạm dừng phân tích; không tự chuyển sang API trả riêng hoặc mua credits. [Nguồn: Accounts and sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions)

Phân biệt thiếu scope, tài khoản không đủ điều kiện, hết hạn mức, lỗi mạng tạm thời, request không hỗ trợ và refresh bị thu hồi. Không lặp OAuth cho lỗi entitlement; không xóa token còn hợp lệ chỉ vì mạng lỗi. Giữ diagnostics đã che bí mật. [Nguồn: Errors and recovery](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery)

## 8. Android: điều khiển, chụp màn hình và lifecycle

### 8.1. Quyền và trạng thái

Onboarding hiển thị từng khả năng cần dùng và trạng thái đã cấp. Người dùng chủ động bắt đầu phiên capture và bật service phù hợp trong Settings. Không tự bấm chấp nhận hộp thoại cấp quyền.

MediaProjection cần đồng ý mỗi phiên; Android 14 không cho tái dùng token để tạo phiên capture tùy ý. Foreground service phải khai báo đúng loại và xử lý onStop để giải phóng tài nguyên. [Nguồn: MediaProjection](https://developer.android.com/media/grow/media-projection)

Nếu đã dừng projection sau batch, không giữ service loại mediaProjection chỉ để chạy mạng hoặc chờ 30 phút. Phân tích ảnh đã lưu được giao cho job thích hợp, có giới hạn thời gian và trạng thái bền; lifecycle service phải theo đúng loại công việc. [Nguồn: Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)

Android 15 QPR1 trở lên có thể dừng projection khi khóa màn hình. Khi mất phiên, ghi NEEDS_CAPTURE_CONSENT; không tiếp tục OCR ảnh giữ lại như thể vừa chụp mới. [Nguồn: Android 15](https://developer.android.com/about/versions/15/behavior-changes-all#media-projection-status-bar-chip)

Nếu cửa sổ game chặn capture bằng FLAG_SECURE hoặc trả ảnh không dùng được, ghi kết quả G2 và dừng nhánh đó. Không thiết kế cách vượt chặn. [Nguồn: FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)

### 8.2. Mở game và điều hướng

- Xác định đúng package/activity từ máy thật; không đoán bản Garena VN có cùng package với bản khác.
- Tuyến navigation là state machine: màn hình hiện tại → hành động cho phép → xác minh màn hình đích.
- Ưu tiên anchor được quan sát; tọa độ tương đối chỉ dùng trong profile đã hiệu chỉnh theo resolution/orientation/insets.
- Chỉ một thao tác điều khiển tại một thời điểm; chờ chuyển trạng thái bằng tín hiệu, có deadline và retry giới hạn.
- Mỗi lần đổi skin hoặc refresh phải xác nhận bộ lọc; không giả định game giữ lựa chọn.
- Màn login, cập nhật, mất mạng, popup chưa biết hoặc người dùng can thiệp: tạm dừng, lưu lý do.
- Không đưa vào tuyến bất kỳ thao tác đặt mua/thanh toán; không dùng AI để tự suy ra bước mua.

Android hạn chế mở Activity từ nền; một foreground service không tự cấp quyền đưa game lên trước. G3/G4 phải chứng minh cơ chế mở lại từ trạng thái thực tế hoặc chuyển sang thông báo yêu cầu người dùng tiếp tục. [Nguồn: Background activity launches](https://developer.android.com/guide/components/activities/secure-bal)

### 8.3. Rời DF rồi quét lại

Cần ghi bằng chứng riêng cho từng chế độ:

| Chế độ | Đặc điểm | Trạng thái kế hoạch |
|---|---|---|
| Quét một lần do người dùng bắt đầu | Capture hợp lệ, quét, rời game, phân tích | Mục tiêu MVP đầu tiên |
| Giữ một phiên capture qua nhiều lượt | Có thể hỗ trợ chu kỳ tự động nếu phiên còn hợp lệ | Cần đo pin, nhiệt, quyền và privacy |
| Dừng capture sau mỗi lượt | Giải phóng tài nguyên nhưng lần sau có thể cần consent mới | Chưa đáp ứng tự động hoàn toàn nếu phải chấp nhận lại |
| Máy khóa, reboot hoặc app bị force-stop | Không giả định có thể tự phục hồi capture/game | Ghi trạng thái cần người dùng, không báo đã khôi phục |

Nếu chọn capture một app thay vì cả màn hình, phải thử việc rời/đóng DF có kết thúc phiên hay không. Không lưu ảnh của ứng dụng khác trong khoảng phân tích/chờ. Nếu dùng chia sẻ cả màn hình, chỉ chụp khi target DF và trạng thái tuyến đã được xác minh.

Không mặc định giữ màn hình sáng bằng cờ của Activity DFScanSkin trong khi game đang ở foreground. Cách giữ trạng thái màn hình phải thử trên thiết bị thật. [Nguồn: Keep the screen on](https://developer.android.com/develop/background-work/background-tasks/awake/screen-on)

## 9. Lịch 30 phút và chống chạy chồng

### 9.1. Ngữ nghĩa lịch đề xuất

- Trong phiên hợp lệ, dùng mốc bắt đầu phiên và monotonic clock để tính slot cách nhau 1.800 giây.
- Lượt đầu chạy ngay sau khi người dùng bấm Bắt đầu.
- Mỗi slot có scheduledAt, actualStartedAt và độ trễ.
- Có khóa toàn cục cho navigation/capture. Lượt trước còn chạy thì bỏ qua slot trùng, không mở hai tuyến song song.
- Nếu bỏ lỡ nhiều slot, không chạy dồn tất cả lượt cũ. Khi điều kiện hợp lệ trở lại chỉ cân nhắc một lượt hiện tại.
- Chạy ngay không tạo một lịch thứ hai; cập nhật chính sách slot đã ghi trong cấu hình.
- Dừng phải hủy thao tác và ngăn lịch phát sinh lượt mới. Hủy request mạng hoặc gesture đang thực hiện theo khả năng; không giả định hành động đã gửi có thể hoàn tác.

Đây là lựa chọn thiết kế để tránh trôi chu kỳ sau mỗi lượt, chưa phải bảo đảm lịch chính xác khi Android ngủ.

### 9.2. Phân công cơ chế Android

WorkManager phù hợp xử lý bền các job mạng, phân tích hoặc hàng đợi sau khi có ảnh, tùy giới hạn hệ thống. PeriodicWorkRequest tối thiểu 15 phút nhưng thời điểm thực thi phụ thuộc hệ thống và constraints; không dùng nó làm lời hứa quét UI đúng mỗi 30 phút. [Nguồn: Define work requests](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)

Không thêm exact alarm mặc định để giả định vượt được các giới hạn mở Activity, capture và khóa máy. Quyết định cơ chế định kỳ cuối cùng sau G4; nếu cần nhắc người dùng để tiếp tục thì hiển thị đúng chế độ đó.

## 10. Thu thập ảnh và kiểm soát độ phủ

### 10.1. Điều kiện trước khi chụp

Xác nhận đúng game, đúng skin, đúng bộ lọc, đúng chiều sắp xếp và dữ liệu đã tải. Ảnh skeleton/loading/đang chuyển trang không được đánh dấu là trang kết quả rỗng.

Xác minh cách refresh dữ liệu thật. Rời trang rồi quay lại có thể vẫn hiển thị cache; không mặc định một timestamp chụp mới chứng minh dữ liệu listing vừa được tải lại. Ghi fresh/unknown theo bằng chứng quan sát được.

Lưu ít nhất một ảnh gốc đủ ngữ cảnh cho mỗi màn kết quả. Ảnh crop gửi AI phải tham chiếu ảnh gốc và bounds tương ứng. Không nén/resize tới mức mất dấu giá hoặc đồng hồ.

### 10.2. Phân trang và dừng quét

- Một screenshot không đồng nghĩa đã quét toàn bộ mục theo dõi.
- Ghi trang/viewport đã xem, số lần cuộn và dấu hiệu kết thúc thực tế.
- Chỉ dừng sớm tại vùng giá >= ngưỡng khi đã chứng minh thứ tự tăng dần áp dụng cho toàn danh sách và không có hàng ghim/ngoại lệ.
- Hết budget hoặc gặp trạng thái không biết thì kết quả là PARTIAL; không báo NO_MATCH cho cả skin.
- Bắt đầu bằng giới hạn số trang/thời gian hữu hạn, điều chỉnh sau benchmark watchlist thật.

### 10.3. Bằng chứng cho giá thấp

Thiết kế ban đầu thu hai ảnh cho mỗi viewport sau khi màn hình ổn định, để sau đó AI có bằng chứng xác nhận món rẻ. Hai ảnh phải là hai lần capture thật, không phải một ảnh gửi model hai lần.

Tên, nhãn hạng, giá, tiền tệ và đồng hồ phải gắn với cùng một row/card. Không ghép tên ở hàng trên với giá nhỏ nhất ở hàng dưới.

Nếu ảnh thứ hai mất listing hoặc không đọc được, giữ trạng thái cần kiểm tra lại. Không coi model tự báo confidence cao là đủ bằng chứng.

Sau G0/G3 sẽ chốt khoảng chụp và cách tránh lặp nội dung khi cuộn. Chỉ tối ưu thành chụp thêm riêng card ứng viên khi đã có bộ đọc giá cục bộ được thử riêng; không giả định AI phân tích sau batch có thể quyết định ngược ảnh cần chụp trước đó.

## 11. Hợp đồng dữ liệu đề xuất

Tên field dưới đây là thiết kế nội bộ, không phải schema của Delta Force.

### 11.1. Các bản ghi chính

| Bản ghi | Nội dung tối thiểu |
|---|---|
| WatchItem | ID nội bộ; tên người dùng chọn; định danh/alias đã xác minh; enabled; điều kiện giá; bộ lọc |
| DeviceProfile | Hãng/model; Android; game version; locale; resolution; orientation; navigation profile version |
| ScanRun | runId; slot; thời gian; cấu hình snapshot; trạng thái; độ phủ; lỗi |
| Capture | captureId; runId; watchItemId; sequence; ảnh gốc/crop; hash; thời điểm; viewport; filter evidence |
| AnalysisAttempt | capture IDs; profile/model; prompt/schema version; trạng thái SSE; thời gian; lỗi đã che bí mật |
| ListingObservation | Dữ liệu raw và chuẩn hóa; vị trí card; capture bằng chứng; trạng thái xác minh |
| Opportunity | Điều kiện khớp; deadline ước tính nếu có; khóa ghép; nhóm tương tự; lý do không báo |
| NotificationOutbox | alertId; đích; nội dung; trạng thái; attempt; message_id khi có; lỗi; hạn dùng |

Lưu wall-clock UTC để đối chiếu, monotonic timestamp và mốc boot để tính khoảng thời gian trong cùng boot. Hiển thị giờ Việt Nam; không parse ngược chuỗi giờ hiển thị làm nguồn tính toán.

### 11.2. Ví dụ manifest thu thập

~~~json
{
  "schemaVersion": 1,
  "runId": "run-example",
  "watchItemId": "watch-m4a1",
  "captureId": "capture-001",
  "sequence": 1,
  "capturedAtUtc": "2026-10-26T13:30:00Z",
  "capturedElapsedMs": 123456789,
  "bootSessionId": "boot-example",
  "imageFile": "app-private/runs/run-example/capture-001.png",
  "orientation": "landscape",
  "screenState": "listing-results",
  "filterState": {
    "typeLabelObserved": "Siêu phẩm",
    "sortDirectionVerified": "ascending"
  },
  "coverageStatus": "partial"
}
~~~

Các nhãn và ID ví dụ chỉ để giải thích schema; dữ liệu thật phải đến từ thiết bị/ảnh. Đường dẫn app-private là logic, không hard-code đường dẫn tuyệt đối này trong APK.

### 11.3. Dữ liệu AI trả về

~~~json
{
  "schemaVersion": 1,
  "captureId": "capture-001",
  "screenReadable": true,
  "screenKind": "listing-results",
  "listings": [
    {
      "rowIndex": 0,
      "boundsNormalized": [0.1, 0.2, 0.9, 0.4],
      "weaponText": "M4A1",
      "skinText": null,
      "tierText": "Siêu phẩm",
      "gradeText": "B",
      "priceText": "3.000",
      "currencyText": null,
      "countdownText": "10 phút",
      "statusText": null,
      "listingIdText": null,
      "unreadableFields": ["currencyText"]
    }
  ],
  "uncertainties": []
}
~~~

Không bắt AI bịa field thiếu. Bounds/rowIndex là chứng cứ trong ảnh, không phải ID ổn định của listing. Giá trị chuẩn hóa, deadline và quyết định gửi do app kiểm tra sau khi nhận kết quả.

Nếu model hoặc route không hỗ trợ schema cưỡng chế, nhận JSON rồi validate nghiêm ngặt; chỉ cho một số lần sửa có giới hạn. Không chạy nội dung model như code.

## 12. Quy tắc phân tích, thời gian và chống trùng

### 12.1. Giá và tên

- Xác minh cách game dùng dấu chấm/phẩy trước khi parse 2.050, 2,050 hoặc 2050.
- Giữ raw text bên cạnh số nguyên đã parse. Không dùng float cho giá đơn vị nguyên.
- Xác minh tiền tệ và loại giao dịch trước khi so với ngưỡng.
- Không tự bỏ số 0 hoặc sửa 20.500 thành 2.050 để phù hợp kỳ vọng giá hời.
- Alias tên súng dùng mapping có bằng chứng; không để model tự hợp nhất các biến thể chưa biết.
- Chưa có bằng chứng thì giữ nguyên nhãn Siêu phẩm B; không ép thành hệ rarity/grade tự nghĩ ra.
- Listing dưới ngưỡng nhưng thiếu hạng hoặc tiền tệ cần thiết phải có lý do chờ kiểm tra, không tự nhận khớp.

### 12.2. Đồng hồ và độ mới

Trước khi triển khai deadline, xác nhận đồng hồ biểu thị thời điểm nào: mở mua, hết niêm yết, kết thúc đấu giá hay trạng thái khác. Field thời gian phải mang semantic rõ ràng; unknown không được hiển thị là mở mua.

Nếu đã xác nhận countdown:

~~~text
estimatedEventAt = capturedAt + countdownAtCapture
remainingAtSend = estimatedEventAt - actualSendTime
~~~

Ví dụ chụp lúc 20:30, còn 10 phút; gửi lúc 20:33 thì báo còn khoảng 7 phút. Nếu đã tới 20:41, không gửi tin như thể còn 10 phút.

Đồng hồ chỉ hiện phút có sai số làm tròn; giữ khoảng ước tính và hiển thị khoảng. Cần thử bằng hai ảnh ở thời điểm biết trước để hiểu cách giảm thời gian.

Đo thời gian mạng/phân tích; listing đã cũ hoặc đã qua deadline chuyển EXPIRED/NEEDS_RECHECK. Trường hợp không có đồng hồ nhưng giá/hạng rõ có thể báo theo chính sách được cấu hình, với dòng thời gian không đọc được và giờ quan sát; không tự gán 30 phút.

### 12.3. Chống báo trùng

Nếu UI có listing ID, dùng ID kết hợp môi trường chợ. Nếu không có, ghép dựa trên thuộc tính quan sát được: súng, skin/biến thể, nhãn hạng, giá, tiền tệ và khoảng deadline.

Không dùng countdown còn lại hoặc rowIndex làm ID; chúng thay đổi giữa các lần quét. Không dùng hash screenshot làm ID listing.

Fingerprint thiếu ID chỉ là ước lượng. Hai món giống nhau có thể không phân biệt được; lưu nhóm và số lượng quan sát thay vì hứa nhận diện duy nhất. Phân biệt số lượng trong một viewport với số lượng toàn chợ.

Chính sách khởi đầu:

- Báo khi phát hiện cơ hội mới đã xác minh.
- Không báo lại chỉ vì thời gian giảm hoặc vị trí đổi.
- Thay đổi giá hoặc số lượng quan sát có thể tạo cập nhật theo cấu hình.
- Việc listing biến mất khỏi lượt PARTIAL không chứng minh nó đã bán.
- Nhắc lại gần deadline là tính năng sau MVP, chưa bật mặc định.

## 13. Telegram

### 13.1. Thiết lập

Người dùng tạo bot riêng qua BotFather và bắt đầu cuộc trò chuyện với bot. Cấu hình bot token cùng chat ID đích trong app; xác minh bằng tin nhắn thử do người dùng chủ động gửi. Không suy ra chat ID từ username cá nhân. [Nguồn: Telegram Bots](https://core.telegram.org/bots)

Token được nhập và bảo vệ trên thiết bị; không yêu cầu dán token vào tài liệu hoặc commit Git. Ứng dụng không cần mật khẩu hay OTP tài khoản Telegram.

### 13.2. Nội dung thông báo

~~~text
Phát hiện skin dưới giá theo dõi
Súng: M4A1
Skin/biến thể: [tên đọc được, nếu có]
Hạng: Siêu phẩm B
Giá: 3.000 [đơn vị đã xác minh]
Mở mua dự kiến: 20:40, còn khoảng 7 phút
Quan sát lúc: 20:30 — giờ Việt Nam
Mã thông báo: alert-example
~~~

Tên giờ sự kiện chỉ dùng khi đã xác minh semantic. Mẫu trên minh họa cách trừ thời gian xử lý, không phải dữ liệu thị trường thật.

### 13.3. Outbox và lỗi gửi

Dùng sendMessage với text; lưu message_id sau thành công. Giữ độ dài trong giới hạn hiện hành, tránh parse_mode ở bản đầu hoặc escape đúng dữ liệu OCR. Tôn trọng retry_after khi rate-limit. [Nguồn: Telegram Bot API](https://core.telegram.org/bots/api#sendmessage)

Lưu outbox trước khi gửi. Các trạng thái: PENDING, SENDING, SENT, RETRYABLE_FAILURE, DELIVERY_UNKNOWN, EXPIRED, CANCELLED.

Trước mỗi lần gửi hoặc gửi lại, dựng text mới từ observation/deadline và thời điểm thực gửi. Không tái dùng nguyên dòng còn 7 phút trong payload cũ. Lưu payload cùng timestamp của từng attempt để kiểm toán; có thể ưu tiên giờ sự kiện tuyệt đối kèm giờ quan sát.

Timeout sau khi request đã tới Telegram có thể không xác định được tin đã được gửi hay chưa. Thiết kế không hứa exactly-once. Bản đầu không tự retry trường hợp DELIVERY_UNKNOWN; hiển thị trạng thái và cho phép gửi lại rõ ràng với cùng alertId. Lỗi chắc chắn chưa gửi được có backoff hữu hạn; kiểm tra lại hạn dùng trước mỗi lần thử.

Tách alert cơ hội khỏi thông báo tình trạng app. Không gửi mỗi chu kỳ một tin không tìm thấy gì nếu người dùng chưa bật.

## 14. State machine, lỗi và khôi phục

### 14.1. Trạng thái phiên

~~~text
IDLE
  -> CHECKING_PREREQUISITES
  -> NAVIGATING
  -> CAPTURING
  -> CAPTURE_COMPLETE
  -> ANALYSIS_QUEUED
  -> ANALYZING
  -> VALIDATING
  -> NOTIFYING
  -> WAITING_NEXT_SLOT
~~~

Nhánh cần theo dõi riêng: PAUSED_BY_USER, NEEDS_GAME_LOGIN, NEEDS_CAPTURE_CONSENT, DEVICE_LOCKED, UNKNOWN_SCREEN, AI_AUTH_REQUIRED, AI_QUOTA_PAUSED, NETWORK_WAIT, PARTIAL, FAILED, STOPPED.

### 14.2. Kết quả lượt quét

Không trộn trạng thái vận hành với kết quả tìm kiếm:

- COMPLETE_WITH_MATCHES: đủ độ phủ theo kế hoạch và có cơ hội.
- COMPLETE_NO_MATCHES: đủ độ phủ và không có cơ hội.
- PARTIAL: có ảnh/kết quả dùng được nhưng chưa đủ độ phủ.
- BLOCKED: thiếu quyền/login/điều kiện cần.
- FAILED: lỗi thực thi không phục hồi trong budget.
- CANCELLED: người dùng dừng.

Giữ kết quả từng skin; một skin lỗi không làm các ảnh đã thu hợp lệ biến mất. Một kết quả AI của lượt trước không chứng minh lượt hiện tại thành công.

### 14.3. Khôi phục

- Sau process death: đọc trạng thái bền; giữ ảnh đã ghi hoàn chỉnh và hàng đợi còn hạn.
- Không tiếp tục gesture từ giữa chuỗi chưa biết vị trí; quay về bước nhận diện an toàn.
- Nếu capture bị dừng, yêu cầu phiên mới; không tái dùng token cũ.
- Job AI phục hồi từ manifest, không giả định còn phiên màn hình.
- Token refresh tuần tự; outbox và scan có khóa riêng theo trách nhiệm.
- Outbox đang SENDING khi process chết phải được đối chiếu. Nếu không chứng minh request chưa gửi, chuyển DELIVERY_UNKNOWN, không tự đổi PENDING rồi gửi lại.
- Sau reboot: hiển thị nhu cầu khởi động lại phiên, không hứa tự mở game/capture.
- Mỗi retry có giới hạn attempt, thời gian và freshness; tránh vòng lặp vô hạn.

## 15. Dữ liệu riêng tư và vận hành

- Chỉ gửi ảnh chợ cần phân tích; crop bỏ thông tin không cần thiết khi vẫn giữ đủ ngữ cảnh đọc đúng.
- Cất ảnh và manifest trong vùng riêng của app; không tự lưu vào gallery hoặc cloud backup.
- Token OAuth/Telegram được mã hóa bằng khóa bảo vệ qua Android Keystore; không nhúng bí mật chung trong APK. [Nguồn: Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- Log dùng runId/captureId/alertId, code lỗi và timing; không có Authorization header, token, callback code hoặc URL chứa bí mật.
- Chính sách giữ ảnh app tạo: đề xuất 24 giờ sau khi xử lý, có giới hạn dung lượng và tùy chọn giữ bằng chứng lỗi; chốt sau thử nghiệm.
- Chỉ dọn dữ liệu do app sở hữu. Không xóa ảnh gốc người dùng import.
- Ngắt kết nối account phải dừng yêu cầu mới, xử lý revoke và xóa bí mật cục bộ phù hợp.
- Có nút Dừng dễ tiếp cận và notification trạng thái khi đang thu thập.
- Thông tin pin/nhiệt được dùng để giảm tải hoặc dừng có lý do; ngưỡng phải đo trên thiết bị thật.

## 16. Các màn hình cần làm

| Màn hình | Nội dung |
|---|---|
| Onboarding | Giải thích phạm vi; kết nối ChatGPT; kiểm tra quyền; Telegram; hiệu chỉnh máy |
| Dashboard | Trạng thái, bước hiện tại, lượt trước/lượt tới, Chạy ngay/Tạm dừng/Dừng |
| Watchlist | Thêm/bớt mục, ngưỡng riêng, nhãn lọc đã xác minh, bật/tắt |
| AI settings | Account hiện tại, quyền dùng gói, model, test ảnh, Manage usage |
| Telegram settings | Đích đã xác minh, test message, trạng thái outbox |
| Device calibration | Orientation, resolution, tuyến UI, anchors, phiên bản profile |
| Run history | Độ phủ theo skin, ảnh bằng chứng cục bộ, kết quả/lỗi và thời gian |
| Diagnostics | Mã lỗi đã che bí mật, trạng thái quyền, export tùy chọn sau review |

Tránh để người dùng phải hiểu SSE/OAuth/schema để vận hành. Các chi tiết đó thuộc diagnostics và tài liệu phát triển.

## 17. Kế hoạch triển khai theo giai đoạn

### Giai đoạn 0 — Khóa dữ liệu đầu vào và tính khả thi

- Điền hồ sơ thiết bị, account plan và trạng thái game.
- Thu video đi chợ thủ công và ảnh rõ của listing thường/rẻ/trống/loading.
- Xác minh filter, loại/hạng, tiền tệ, timer, pagination và dấu hiệu item.
- Làm spike độc lập cho OAuth + model + một ảnh.
- Làm spike capture và một tuyến điều hướng ngắn, ghi đúng giới hạn.

Đầu ra: feasibility-results, device-profile và quyết định tiếp tục từng nhánh. Chưa xây dashboard hoàn chỉnh.

### Giai đoạn 1 — Nền dữ liệu và AI độc lập

- Scaffold app tối thiểu và môi trường build có thể tái lập.
- Implement auth/profile/model adapter; request streaming có validator.
- Import ảnh thủ công, gắn metadata và xem kết quả phân tích.
- Lưu raw extraction và dữ liệu chuẩn hóa; thử quota/network/revoke.

Điều kiện đạt: một ảnh thực tế được đọc đúng, không dùng API-key billing và không phát sinh kết quả từ response chưa hoàn tất.

### Giai đoạn 2 — Telegram và quy tắc cơ hội

- Watchlist và ngưỡng giá.
- Validator giá/nhãn/đồng hồ, tính freshness và chống trùng.
- Telegram test, outbox, lỗi gửi và DELIVERY_UNKNOWN.
- Chạy ảnh fixture qua toàn pipeline tới text preview; gửi thật sau cấu hình đích.

Điều kiện đạt: thông báo đúng từ ảnh mẫu, không bịa thời gian hoặc ghép sai row.

### Giai đoạn 3 — Capture và điều hướng có kiểm chứng

- Quyền/capture provider, manifest ghi nguyên tử.
- Navigation profile cho đúng thiết bị, một skin trước rồi nhiều skin.
- Kiểm tra bộ lọc, cuộn, kết thúc trang và độ phủ.
- Nút dừng, unknown screen, popup/login và mất capture.

Điều kiện đạt: một lượt do người dùng bắt đầu từ game tới Telegram, kèm bằng chứng từng bước và không có thao tác mua.

### Giai đoạn 4 — Chu kỳ 30 phút và khôi phục

- Thiết lập slot, khóa chạy chồng và trạng thái chờ.
- Thử giữ/rời game, vòng đời projection và mở lại.
- Kiểm tra process death, mất mạng, clock change, reboot và tác động pin.
- Hoàn thiện chế độ cần người dùng nếu nền tảng không cho tự tiếp tục.

Điều kiện đạt full-auto chỉ khi G4 có kết quả thực tế đáp ứng chu kỳ trong điều kiện vận hành đã công bố. MVP quét tay không tự được coi là đạt yêu cầu full-auto.

### Giai đoạn 5 — Pilot cá nhân và đóng gói

- Chạy pilot với watchlist thật, ghi slot dự kiến/thực tế và false alerts.
- Đối chiếu kết quả AI với nhãn do người kiểm tra.
- Đo tài nguyên và mức dùng gói; chỉnh batch, ảnh và tần suất nếu được người dùng chấp nhận.
- Đóng gói APK cá nhân, hướng dẫn khởi động/dừng/khôi phục và giới hạn.

Không ấn định ngày hoàn thành khi G0–G4 chưa có bằng chứng. Chỉ ước lượng effort sau spike khả thi.

## 18. Kế hoạch kiểm thử

### 18.1. Unit và contract tests

| Nhóm | Tình huống bắt buộc |
|---|---|
| Giá | 2.050/2,050/2050 theo locale đã chốt; 4.999; đúng 5.000; 20.500; thiếu tiền tệ |
| Nhãn | Siêu phẩm và hạng rõ; nhãn bị cắt; nhiều biến thể gần giống; field không biết |
| Timer | 10 phút; không có; ảnh cũ; qua deadline; làm tròn phút; đổi wall clock; reboot |
| Row association | Nhiều hàng; giá rẻ ở hàng khác; crop thiếu tên; trùng tên khác hạng |
| Độ phủ | Trang rỗng thật; loading; cuộn lặp; giới hạn trang; lỗi một skin |
| Điều hướng | Bấm filter không áp dụng; vào nhầm mục; title/filter cũ; cache chưa refresh |
| Chống trùng | Cùng listing qua nhiều lượt; vị trí đổi; countdown giảm; nhiều món giống nhau |
| AI adapter | Scope thiếu; model bỏ; ảnh không hỗ trợ; SSE ngắt; failed cuối stream; JSON sai |
| Token | Refresh đồng thời; token mới ghi dở; restart; account đổi; revoke; mạng lỗi |
| Telegram | Gửi thành công; 429; timeout chưa rõ; message quá dài; thử lại khi đã hết hạn |
| Lịch | Lượt chạy lâu hơn slot; Chạy ngay; pause/resume; hai trigger cùng lúc; không chạy bù dồn |

Fixture phải phản ánh ảnh và boundary thật. Những biến thể malformed thuộc parser/adapter tests; không sửa logic sản xuất chỉ để chiều mock không thực tế.

### 18.2. Kiểm thử trên máy

- Ghi model máy, Android, game version, app build, model AI và thời điểm thử.
- Thử screenshot thực tế, rotation, insets và resolution thay đổi.
- Chạy tuyến mở game → chợ → bộ lọc → nhiều skin → rời game.
- Kiểm tra dừng bằng nút/app notification trong lúc chụp, phân tích và gửi.
- Thu hồi quyền capture, khóa máy, ngắt mạng rồi khôi phục.
- Thử ít nhất một lần qua hạn access token và một lần process restart.
- Thử các vòng 30 phút trên điều kiện mục tiêu; không dùng log cũ làm bằng chứng.

### 18.3. Mục tiêu đo lường ban đầu

Đây là mục tiêu đề xuất để đánh giá, chưa phải kết quả đạt:

- Bộ dữ liệu ban đầu có ảnh giá thường, giá hời, dấu phân cách dễ nhầm và nhiều row.
- Không có alert sai giá/hạng/row trong bộ golden đã review.
- Tất cả field không đọc được có trạng thái rõ, không tự điền giá trị.
- Mục tiêu pilot cho watchlist nhỏ: p95 từ lúc chụp tới Telegram không quá 120 giây; đo trước rồi điều chỉnh nếu không phù hợp, không xem đây là SLA đã đạt.
- Thử tối thiểu ba chu kỳ 30 phút liên tiếp trước pilot dài hơn.
- Có số đo capture-to-alert, thời gian một vòng, độ trễ lịch và số request/ảnh.
- Không có token/ảnh ngoài phạm vi trong log hoặc support export.
- Pilot dài hơn chỉ khi các lỗi làm sai thông báo và lỗi lifecycle đã được xử lý.

Độ chính xác toàn chợ không thể suy ra từ số test ít. Báo cáo rõ mẫu, giới hạn độ phủ và những ảnh chưa kiểm chứng.

## 19. Ngân sách tài nguyên và hạn mức

Chu kỳ 30 phút tương đương tối đa 48 slot/ngày nếu chạy cả ngày; chưa đồng nghĩa 48 yêu cầu AI. Số ảnh, chia batch, xác nhận và retry có thể tạo nhiều yêu cầu hơn.

Quét mỗi 30 phút không bảo đảm nhìn thấy mọi listing trong cửa sổ chờ khoảng 30 phút, nhất là khi cộng độ trễ tải trang và phân tích. Báo đúng độ phủ quan sát, không hứa luôn nhận tin trước thời điểm mua.

Theo dõi:

- Số watch item; trang/skin; ảnh/trang; kích thước ảnh và dung lượng giữ lại.
- Request/slot, thời gian stream, lỗi quota và số lần retry.
- Pin, nhiệt, thời gian giữ màn hình/capture và tỷ lệ slot bỏ qua.
- Thời gian từ ảnh đầu tiên tới alert; bộ ảnh càng dài thì timer càng dễ cũ.

Đặt budget cấu hình cho mỗi lượt và mỗi ngày. Khi chạm budget, kết quả phải là PARTIAL hoặc PAUSED_BUDGET, không giả báo đã quét hết. Không tự tăng tần suất hoặc dùng credits mua thêm.

## 20. Các câu hỏi còn mở

| Cần xác nhận | Ảnh hưởng |
|---|---|
| Model máy và Android | Capture, quyền, lifecycle, navigation và SDK |
| ChatGPT Plus hay Pro, workspace nào | Entitlement, model và hạn mức dùng thực tế |
| Video/ảnh giao diện thật | Package, anchors, nhãn, timer và pagination |
| Danh sách súng/skin cụ thể | Budget và độ phủ một vòng |
| Ngưỡng < 5.000 hay có mục riêng | Matcher và thông báo |
| Đồng hồ trong từng trạng thái nghĩa gì | Có được ghi mở mua hay không |
| Chỉ quét trong phiên màn hình mở hay cần để máy nghỉ | Khả năng full-auto, pin và consent |
| Từ rời game tới lượt sau có giữ projection không | Thiết kế session/scheduler |
| Bot Telegram và chat đích | Gửi thử và kiểm tra thông báo trên các thiết bị |
| Có định danh listing hoặc dấu hiệu biến thể rõ không | Độ tin cậy chống trùng |
| Khi gửi Telegram không rõ đã tới, ưu tiên tránh trùng hay thử lại | Chính sách DELIVERY_UNKNOWN |

Không hỏi lại những dữ liệu đã nằm trong hồ sơ dự án. Khi có câu trả lời, cập nhật quyết định và ghi bằng chứng.

## 21. Thứ tự bắt đầu cho phiên Codex tiếp theo

1. Đọc context.md và kiểm tra thư mục thực tế, không giả định đã scaffold.
2. Xem device-profile/feasibility-results nếu đã có.
3. Tập trung G0 và G1: đăng nhập bằng gói trên Android + một ảnh; không viết toàn bộ bot trước.
4. Thử G2 độc lập với capture bình thường, tôn trọng cơ chế bảo vệ của hệ thống/game.
5. Cập nhật trạng thái từng cổng bằng kết quả quan sát, không bằng suy đoán từ tài liệu.
6. Chỉ sau đó triển khai từng giai đoạn, kiểm tra một lát cắt end-to-end trước khi thêm lịch.
7. Giữ nguyên yêu cầu: Android khi vận hành, dùng gói ChatGPT, Telegram text, chu kỳ mục tiêu 30 phút, không mua tự động.
8. Nếu có xung đột hợp đồng hoặc khả năng nền tảng, nêu cụ thể phần chưa đạt; không âm thầm đổi kiến trúc hoặc đường thanh toán.

## 22. Nguồn chính thức và ngày xác minh

Các nguồn dưới đây được đối chiếu ngày 26/10/2026. Đọc lại phần liên quan khi implementation vì tính năng subscription-sharing đang ở preview.

- [OpenAI: Sign in with ChatGPT quickstart](https://developers.openai.com/siwc/quickstart)
- [OpenAI: cookbook cho app cá nhân/mã nguồn mở](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt)
- [OpenAI: registration và OAuth](https://developers.openai.com/siwc/token-sharing-open-source/sign-in)
- [OpenAI: model catalog và inference](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)
- [OpenAI: giới hạn preview](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
- [OpenAI: profiles và sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions)
- [OpenAI: lỗi và recovery](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery)
- [ChatGPT: quyền dùng gói trong app](https://learn.chatgpt.com/docs/sign-in-with-chatgpt)
- [ChatGPT: Scheduled tasks](https://learn.chatgpt.com/docs/automations)
- [Android: MediaProjection](https://developer.android.com/media/grow/media-projection)
- [Android: AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)
- [Android: background Activity launches](https://developer.android.com/guide/components/activities/secure-bal)
- [Android: WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
- [Android: Android 15 behavior changes](https://developer.android.com/about/versions/15/behavior-changes-all)
- [Android: Android 14 behavior changes](https://developer.android.com/about/versions/14/behavior-changes-all)
- [Android: foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android: FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)
- [Android: giữ màn hình sáng](https://developer.android.com/develop/background-work/background-tasks/awake/screen-on)
- [Android: Keystore](https://developer.android.com/privacy-and-security/keystore)
- [Telegram: giới thiệu bot](https://core.telegram.org/bots)
- [Telegram: sendMessage](https://core.telegram.org/bots/api#sendmessage)
- [Garena VN: danh sách bị cấm/không khuyến khích](https://deltaforce.garena.vn/news/huong-dan-chung/danh-sach-phan-mem-phan-cung-bi-cam)
