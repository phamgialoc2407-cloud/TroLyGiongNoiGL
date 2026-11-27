# Trợ Lý Giọng Nói (bản 0.2)

Ứng dụng Android điều khiển điện thoại bằng giọng nói tiếng Việt, rảnh tay.
Viết bằng Kotlin, không dùng thư viện ngoài (chỉ Android SDK), Android 8.0 trở lên.

## Build ra APK

1. Cài **Android Studio** (bản mới bất kỳ).
2. `File > Open` → chọn thư mục `TroLyGiongNoi`. Chờ Gradle sync xong (lần đầu tải khoảng vài trăm MB).
3. Cắm điện thoại (bật *Tùy chọn nhà phát triển > Gỡ lỗi USB*) rồi bấm ▶ **Run**,
   hoặc `Build > Build App Bundle(s) / APK(s) > Build APK(s)` → file ở `app/build/outputs/apk/debug/app-debug.apk`.

## Cài đặt lần đầu trên điện thoại (trong app có sẵn các nút)

1. **Cấp quyền**: micro, danh bạ, gọi điện, SMS, thông báo.
2. **Bật Trợ năng** (Accessibility) → *Trợ Lý Giọng Nói* → Bật. Cần để: quay lại, về màn hình chính, bấm nút theo chữ, cuộn, đọc màn hình, **tự bấm nút gọi / gửi trong Zalo**, và để mở app khi đang chạy nền.
3. **Hiển thị trên ứng dụng khác**, **Không tối ưu pin**, **Nhắc nhở đúng giờ**.
4. Kiểm tra máy có giọng đọc tiếng Việt: *Cài đặt > Hệ thống > Ngôn ngữ > Chuyển văn bản thành giọng nói* → Google → tải **Tiếng Việt**.
5. Nhận giọng nói dùng dịch vụ của Google (app *Google*). Muốn dùng không cần mạng: app Google > Cài đặt > Giọng nói > Nhận dạng giọng nói ngoại tuyến > tải Tiếng Việt.

## Cách dùng

- Bấm nút **🎤 NÓI**, hoặc nút "Nói lệnh" trên thanh thông báo.
- **Rảnh tay**: bật công tắc *Chế độ rảnh tay*, rồi nói **"Trợ lý ơi, gọi cho mẹ"** (đổi được từ đánh thức).
- Có thể đặt app làm **ứng dụng trợ lý** (nhấn giữ nút Home) hoặc dùng nút trên tai nghe Bluetooth (tùy máy).
- Nói **"thôi"** hoặc **"hủy"** để dừng giữa chừng. Nói **"hướng dẫn"** để nghe danh sách lệnh.

### Lệnh mẫu

| Nhóm | Câu nói |
|---|---|
| Gọi điện | "Gọi cho Lộc Cộc" → app tìm danh bạ rồi **liệt kê mọi cách gọi có trên máy**: *"Gọi bằng số điện thoại, Zalo, Messenger hay WhatsApp?"* (trả lời bằng tên hoặc "số 2"); "Gọi Zalo cho anh Nam"; "Gọi video Zalo cho Lan"; "Gọi Messenger cho Tuấn Anh"; "Gọi cho chị Hoa bằng số điện thoại"; "Gọi 0912 345 678"; "Nghe máy"; "Tắt máy" |
| Nhắn tin | "Nhắn tin cho Lan là tối nay anh về muộn" → app hỏi *"SMS, Zalo, Messenger hay WhatsApp?"*; "Nhắn Zalo cho Tuấn nội dung mai họp 8 giờ"; "Nhắn Messenger cho Lộc là đi cà phê". App luôn **đọc lại nội dung và hỏi xác nhận trước khi gửi** |
| Chuyển tiền | "Chuyển tiền cho Lan 500 nghìn" → app tìm các app ngân hàng / ví trên máy và hỏi *"Chuyển bằng MoMo, MB Bank hay Vietcombank?"*; "Chuyển khoản 2 triệu rưỡi cho mẹ bằng MoMo". App mở đúng app, đọc lại số tiền, chép sẵn số điện thoại người nhận; **bạn tự đăng nhập và xác nhận** |
| Nhắc nhở | "Nhắc tôi uống thuốc lúc 8 giờ tối"; "Nhắc tôi gọi lại sau 15 phút"; "Nhắc tôi đi họp 9 giờ sáng mai / thứ hai / ngày 25 tháng 12"; "Tôi có nhắc nhở gì?"; "Xóa nhắc nhở" |
| Báo thức | "Hẹn giờ 5h30 sáng mai" → báo thức 5:30; "Hẹn giờ 5h30 chiều mai" → 17:30 ngày mai; "Đặt báo thức 6 giờ sáng"; "Hẹn giờ 5 phút" (đếm ngược) |
| Ứng dụng | "Mở Zalo / Facebook / camera / cài đặt"; "Mở nhạc Sơn Tùng"; "Bài tiếp theo"; "Tạm dừng"; "Chỉ đường đến chợ Bến Thành"; "Tìm kiếm thời tiết Hà Nội" |
| Máy | "Bật đèn pin"; "Tăng/giảm âm lượng"; "Chế độ rung"; "Giảm độ sáng"; "Bật Wi-Fi / Bluetooth"; "Mấy giờ rồi"; "Hôm nay thứ mấy"; "Pin còn bao nhiêu" |
| Màn hình | "Quay lại"; "Về màn hình chính"; "Đa nhiệm"; "Mở thông báo"; "Chụp màn hình"; "Khóa màn hình"; "Cuộn xuống/lên"; "**Bấm vào** <chữ bất kỳ trên màn hình>"; "**Nhập** <nội dung>"; "Đọc màn hình" |

Người **không có trong danh bạ máy** (ví dụ chỉ là bạn Zalo / Facebook): app hỏi *"Tìm trên Zalo, Messenger hay WhatsApp?"* rồi mở app đó, bấm ô Tìm kiếm, gõ tên và chọn người giống nhất. Messenger và Telegram luôn tìm theo tên trong app; Zalo, WhatsApp, Viber dùng số điện thoại nếu người đó có trong danh bạ máy (chính xác hơn), không có thì tìm theo tên.

Khi gặp nhiều người trùng tên, app đọc danh sách và hỏi *"Bạn chọn số mấy?"* (trả lời bằng số thứ tự hoặc tên). Người có nhiều số thì hỏi chọn số.

## Giới hạn của Android (nói rõ để khỏi bất ngờ)

- **Gọi / nhắn Zalo**: Zalo không có API công khai để gọi. App mở cuộc trò chuyện qua link `zalo.me/<số điện thoại>`, rồi dịch vụ Trợ năng **tự tìm và bấm nút "Gọi thoại" / "Gọi video" / "Gửi"**. Tên các nút trong Zalo là mình **đoán** theo giao diện; nếu Zalo đổi giao diện mà app không bấm được, app sẽ bảo bạn nói *"bấm vào gọi thoại"*. Người nhận phải dùng Zalo bằng đúng số đó và cho phép tìm theo số điện thoại. Cần chỉnh nhãn thì sửa `callLabels`, `videoLabels`, `sendLabels` trong `ControlAccessibilityService.kt`.
- **Tìm người trong Zalo / Messenger / WhatsApp** không có API, app làm bằng Trợ năng: bấm ô tìm kiếm, gõ tên, bấm kết quả, rồi bấm nút gọi / gửi. Cách này phụ thuộc giao diện từng app và có thể hỏng khi app cập nhật. Nếu app đang mở sẵn ở một cuộc trò chuyện khác thì có thể không thấy ô tìm kiếm; khi đó nói "quay lại" rồi thử lại.
- **Chuyển tiền**: app chỉ mở app ngân hàng / ví, đọc số tiền và chép số điện thoại người nhận. App **cố ý không tự bấm chuyển tiền**: các app ngân hàng chặn tự động hóa (che màn hình với Trợ năng, bắt buộc mật khẩu, vân tay hoặc khuôn mặt), và tự động chuyển tiền bằng giọng nói rất dễ bị lợi dụng. Lưu ý: từ 2024–2025 một số app ngân hàng ở Việt Nam **từ chối chạy khi trên máy có app đang bật Trợ năng**. Nếu gặp cảnh báo đó, tạm tắt Trợ năng của Trợ Lý Giọng Nói khi dùng app ngân hàng. Danh sách app ngân hàng nằm trong `Channels.kt` (`PaymentApps`), tên gói một số ngân hàng là mình đoán, app còn tự nhận diện thêm theo tên (có chữ "bank", "pay", "ví"...).
- **Báo thức ngày mai khi giờ đó hôm nay chưa tới** (ví dụ 14h nói "5h30 chiều mai"): ứng dụng Đồng hồ của Android chỉ đặt được "lần tới" của giờ đó, nên app dùng nhắc nhở của chính nó để báo đúng ngày mai.
- **Wi-Fi, Bluetooth, dữ liệu di động**: từ Android 10, app thường không được tự bật/tắt. App mở bảng cài đặt, bạn nói *"bấm vào Wi-Fi"* để bật/tắt.
- **Chế độ rảnh tay** dùng bộ nhận giọng nói của Google chạy liên tục nên **tốn pin** và có thể có tiếng "bíp" (app tự tắt tiếng media khi đang chờ nếu không phát nhạc). Một số hãng (Xiaomi, Oppo, Vivo, Samsung) hay tự tắt app chạy nền: cần cho phép *Tự khởi động* và *Không tối ưu pin*. Khi đang trong cuộc gọi, app tạm ngừng nghe để không giành micro.
- **Gửi SMS trực tiếp** cần quyền SEND_SMS: chạy tốt khi cài APK tự build; nếu đưa lên Google Play sẽ bị hạn chế.
- **Khóa màn hình / chụp màn hình** cần Android 9 trở lên. Mở app khác khi đang chạy nền cần bật Trợ năng hoặc "Hiển thị trên ứng dụng khác".

## Cấu trúc mã

| File | Vai trò |
|---|---|
| `AssistantService.kt` | Dịch vụ nền: micro, TTS, chế độ rảnh tay, vòng hội thoại |
| `Assistant.kt` | Hiểu câu lệnh tiếng Việt, hỏi lại khi thiếu thông tin, gọi các thao tác |
| `SpeechIO.kt` | SpeechRecognizer (vi-VN) + TextToSpeech tiếng Việt |
| `TimeParser.kt` | Hiểu giờ nói bằng tiếng Việt ("8 giờ kém 15 tối mai", "nửa tiếng nữa"...) |
| `ContactRepo.kt` | Tìm danh bạ không dấu, gần đúng, bỏ "anh/chị/em" nếu cần |
| `Channels.kt` | Danh sách cách liên lạc (SIM, Zalo, Messenger, WhatsApp, Telegram, Viber) và app ngân hàng / ví |
| `PhoneActions.kt` | Gọi, SMS, mở link / app, mở app, đèn pin, âm lượng, độ sáng, nhạc, bản đồ... |
| `ControlAccessibilityService.kt` | Trợ năng: bấm theo chữ, cuộn, nhập chữ, đọc màn hình, tìm người và bấm gọi / gửi trong app liên lạc |
| `Reminders.kt` | Lưu và báo nhắc nhở (AlarmManager), đọc to khi đến giờ, đặt lại sau khi khởi động máy |
| `MainActivity.kt` | Màn hình chính, cấp quyền, nhật ký |

## Hướng phát triển tiếp

- Từ đánh thức chạy offline, ít tốn pin (Vosk hoặc Porcupine) thay cho nghe liên tục bằng Google.
- Đọc tên người gọi đến ("Mẹ đang gọi, nghe máy không?") và đọc tin nhắn / thông báo mới.
- Đặt làm ứng dụng trợ lý mặc định đầy đủ (VoiceInteractionService) để gọi được cả khi khóa màn hình.
