# HTML TTS Nền — Ứng dụng đọc mọi bài học HTML bằng giọng Android

**Bản thử nghiệm Android, dùng chung cho các file HTML học tiếng Anh/Trung/Việt.**

## Vì sao cách này khác HTML trong Chrome?

Trang HTML vẫn hiển thị bản dịch, từ điển, IPA và các chức năng tương tác.
**Android `TextToSpeech` chạy trong `Foreground Service`** xử lý cả danh sách câu.
Khi màn hình tắt hoặc chuyển ứng dụng, việc đọc **không chờ** JavaScript
`speechSynthesis.onend` của WebView để chuyển câu. Dịch vụ giữ CPU thức bằng
`PARTIAL_WAKE_LOCK` trong khi đọc (màn hình vẫn tắt bình thường). Không có MP3.

Đây là cách triển khai phù hợp cho Android, nhưng mã nguồn **chưa được biên dịch
hoặc kiểm thử thực tế trên Samsung/Android 17** trong môi trường tạo tệp.
Android hoặc bộ TTS vẫn có thể bị giới hạn bởi chính sách pin, bộ máy TTS, v.v.

## Chức năng

- Mở file `.html` / `.htm` **tự chứa** có trên điện thoại qua nút `📂 Mở HTML`.
- Có sẵn `Essays 15–22` để kiểm tra, không phải tìm file ngay lần đầu.
- Giữ trang HTML gốc: bản dịch, từ điển, IPA, tab bài và giao diện.
- Bấm câu trên trang để chọn, rồi bấm **▶ Đọc từ câu chọn** ở thanh Android.
- Với mẫu `Essays 15–22`, nút **▶ Nghe nền từ đây** được thêm vào từng câu.
- Nút `Đọc bài`/`Đọc từ câu đang chọn` trong mẫu Essays được chuyển sang TTS nền.
- Giọng đọc từ **TextToSpeech API của Android**: chọn tiếng Anh, tiếng Trung,
  tiếng Việt nếu bộ TTS đang cài có giọng đó. Một giọng dùng chung cho đọc bài và từ.
- Tạm dừng, đọc tiếp câu hiện tại, câu tiếp theo, dừng từ thông báo khi khóa màn hình.
- Không MP3, không `Edge Natural`, không cần dùng ứng dụng đọc EPUB/PDF khác.

**Giới hạn tương thích:** File Essays có dạng `.sentence`/`.en` được hỗ trợ trực tiếp.
File HTML cấu trúc khác vẫn mở để xem, nhưng việc tách câu, đồng bộ tô sáng và
các nút cũ có thể cần tinh chỉnh mã cho cấu trúc đó. Các file phụ thuộc tài nguyên
ngoài (JS/CSS/MP3 từ Internet) sẽ không được tải do ứng dụng mặc định chặn mạng.
File HTML chứa văn bản UTF-8 là lựa chọn phù hợp.

## Cách tạo APK bằng Android Studio

1. Cài Android Studio, dùng Java 17 và Android SDK Platform 35.
2. Chọn **Open** rồi mở thư mục chứa `settings.gradle`.
3. Đợi **Gradle Sync** tải Gradle 8.9 / Android Gradle Plugin 8.7.3.
4. Chọn **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Tệp cài đặt: `app/build/outputs/apk/debug/app-debug.apk`.
6. Chép APK vào điện thoại, cho phép cài ứng dụng từ nguồn đó.

## Hoặc build APK không cần Android Studio bằng GitHub Actions

- Tải mã nguồn này lên **repository riêng tư** trên GitHub (giữ nguyên thư mục
  `.github/workflows/build-apk.yml`).
- Mở tab **Actions → Build Android APK → Run workflow**.
- Sau khi job hoàn tất, mở job và tải artifact `HTML-TTS-Nen-Android-APK`.
- Giải nén artifact và cài `app-debug.apk` lên Android.

Workflow là mã nguồn đi kèm; tại đây **chưa chạy** GitHub Actions.

## Cách dùng trên điện thoại

1. Mở app **HTML TTS Nền**, mặc định có **Essays 15–22**.
2. Bấm `🎙 Giọng` ở thanh Android để chọn giọng TTS hiện có trên máy.
   Nên chọn giọng **(có trên máy)**, không yêu cầu mạng nếu muốn đọc offline.
3. Chạm câu muốn bắt đầu hoặc bấm nút `Nghe nền từ đây` dưới câu đó.
4. Bấm **▶ Đọc từ câu chọn**, sau đó khóa màn hình hoặc chuyển ứng dụng.
5. Tạm dừng / tiếp tục qua thông báo Android. Tiếp tục sẽ **đọc lại từ đầu câu
   hiện tại**, không đọc lại chính xác giữa một từ.
6. Bấm `📂 Mở HTML` để mở file HTML khác. File đã chọn gần nhất được nhớ lại.

Trên Samsung nếu dịch vụ bị Android tắt, thử cho phép thông báo và xem
**Cài đặt → Ứng dụng → HTML TTS Nền → Pin → Không hạn chế** (tên mục có thể khác).

## Giới hạn và an toàn

- Chỉ mở các file HTML của bạn hoặc nguồn đáng tin cậy, vì HTML có JavaScript.
- Không cho phép trang tải mạng và không cho truy cập `file://` từ WebView.
- Không có quyền truy cập ảnh, danh bạ hay dữ liệu của ứng dụng khác.
- `ACTION_OPEN_DOCUMENT` chỉ đọc file người dùng chọn, tạo bản sao trong vùng riêng của app.
- Tín hiệu tô sáng khi app bị khóa có thể chưa cập nhật trên màn hình đang tắt;
  khi bạn mở lại app, vị trí đọc được đồng bộ từ dịch vụ nền.
- Đây là mã nguồn **chưa biên dịch**; không có APK cài đặt trong gói ZIP này.

## Cấu trúc

- `app/src/main/java/vn/htmltts/reader/MainActivity.java`: trình mở HTML, thanh điều khiển, bridge JS.
- `app/src/main/java/vn/htmltts/reader/TtsBackgroundService.java`: dịch vụ TTS và hàng đợi chạy nền.
- `app/src/main/assets/reader-bridge.js`: chuyển thao tác của HTML sang TTS gốc.
- `app/src/main/assets/essays_15_22.html`: bài mẫu.
- `.github/workflows/build-apk.yml`: workflow build bản debug tự động.

## Tương thích HTML đời trước

- Nhận dạng cả `.entry` (các bài Lịch sử Đảng), `.sentence` (Essays) và các khối song ngữ thông dụng.
- Dùng nút **Đọc từ câu chọn** hoặc **▶ Nghe nền từ đây** để phát liên tục qua TTS của Android.
- Với HTML có MP3 nhúng rất lớn, nên dùng bản đã bỏ MP3; không cần thay đổi phần Anh–Việt hoặc từ điển.

## Kiểu HTML đã bổ sung từ v1.2

- Bài 6: `.sentence-group .chinese`, xử lý mã NoSleep cũ ngay trong ứng dụng.
- Công việc thực sự tốt: `.card .zh` cùng pinyin nằm bên trong từng từ; TTS chỉ đọc chữ Hán. Khi mở, ứng dụng tự bỏ âm thanh MP3 nhúng vì dịch vụ TTS nền dùng giọng Android.
- Bài 10 môi trường: tiêu đề `#mainLessonTitle`, `.section-title`, `.subsection-title` và các `.sentence-card` tạo ra bằng JavaScript. TTS đọc theo thứ tự hiển thị.
- Các nút phát trong từng bài được nối với dịch vụ nền; không cần HTML giả lập nền bằng Web Audio.
- Khi chưa chọn giọng, ứng dụng tự chọn ngôn ngữ tiếng Trung cho câu có chữ Hán (cần có giọng Trung cài trong hệ thống).

## APK sửa lỗi cài đặt (1.2.1)

Bản APK 1.2.1 dùng **mã gói Android mới** `vn.htmltts.reader.universal` và hiển thị là **HTML TTS Nền Mới**. Bản 1.0/1.1/1.2 cũ dùng `vn.htmltts.reader`, vì vậy bản mới cài **song song** mà không phải gỡ hoặc xóa dữ liệu của ứng dụng cũ.

**Tại sao cần mã gói mới?** Các bản APK trước đây do GitHub Actions ký bằng các khóa debug tự tạo ở từng máy chạy, khiến chứng chỉ của các bản khác nhau. Android từ chối cập nhật cùng mã gói bằng khóa khác. Đây là biện pháp khắc phục cho bản thử nghiệm; để cập nhật các bản tiếp theo một cách bình thường phải thiết lập khóa ký cố định trong GitHub Actions Secrets. Không chia sẻ khóa riêng trên kho mã nguồn công khai.

Cách thử: cài APK mới, mở app **HTML TTS Nền Mới**, bấm **Mở HTML**, chọn file mong muốn, rồi bấm **Đọc từ câu chọn**.

## Phiên bản 1.3 — ưu tiên bản ghi âm gốc

- **🎧 Gốc ưu tiên** (mặc định): nếu HTML nhúng bản ghi `data:audio/*;base64` hoặc `data:video/mp4;base64` đủ dài, ứng dụng giải mã bản thu vào bộ nhớ riêng và phát bằng Android `MediaPlayer` trong dịch vụ nền. Không sử dụng giọng tổng hợp để thay thế bản thu.
- **🎙 Chỉ TTS**: đọc chữ Hán / tiếng Anh bằng giọng có sẵn trong thiết bị như bản trước.
- Khi HTML có `data-start`/`data-end` hoặc `timeline`/`items` chứa mốc giây tương ứng câu, phát từ câu chọn đúng mốc âm thanh. Thiếu mốc đồng bộ thì phát **toàn bộ bản thu từ đầu**, không đoán thời lượng từng câu.
- TTS tiếp tục là giải pháp dự phòng khi không có bản thu hợp lệ hoặc Android không giải mã được âm thanh.
- Âm thanh nền chạy trong Android foreground service, không phụ thuộc WebView chạy tiếp khi khóa màn hình.
- Chỉ hỗ trợ trực tiếp bản ghi âm `data:` đã có trong file HTML; các định dạng media phức tạp (ví dụ base64 lưu trong mảng JS rồi ráp lúc chạy, nguồn mạng, nhiều video) có thể cần mở rộng thêm.
- Bản 1.3 thử nghiệm dùng mã gói riêng `vn.htmltts.reader.originalaudio` để không xung đột chữ ký debug của các APK trước. Việc cài được không đồng nghĩa chức năng đã được thử trên thiết bị.

## 1.4 – Sửa 3 dạng HTML âm thanh gốc (02/12/2026)
- **R673 Giao dịch công bằng**: đọc `ITEMS[].start/end` và `charTimes`; bỏ pinyin `.pysyl` khỏi hàng đợi TTS; hỗ trợ nút ±5 giây, thanh seek và phát từng câu trên bản ghi AAC/MP4.
- **PHP Security Flaws**: ưu tiên MP3 dài của `<audio id="full">`, không nhầm các audio từ/đoạn ngắn; đọc `data[].start/end`; nút **Từ câu này** và lặp bài/lặp câu đi qua Android.
- **Five Essays**: nhận 5 bản MP3 lớn trong `const TRACKS=[...]` thay vì chỉ tìm URL ở thẻ `audio`; mỗi chương dùng đúng track index, giữ nguyên các `CLIPS` dùng tra từ; căn mốc từ `BOOK[chapter].items`, bao gồm tiêu đề `#i0`.
- Các file không có bản ghi âm thật vẫn đọc bằng Android TextToSpeech. Bộ phát `MediaPlayer` là Foreground Service, không phụ thuộc WebView khi khóa màn hình.
- Bản 1.4 dùng mã gói `vn.htmltts.reader.audiofix14` để cài song song, không cần gỡ ứng dụng v1.3 đã cài bằng debug certificate khác.

## 1.5 – Kiểm tra tiếng gốc trực tiếp (tránh phụ thuộc JavaScript trong HTML)

- Mở HTML: một dòng cố định trên giao diện Android báo **Tìm thấy N bản ghi âm gốc** và tổng dung lượng, không còn bị trạng thái phát ghi đè.
- Bấm **🎧 Phát tiếng gốc** ngay thanh công cụ Android: ứng dụng phát trực tiếp MediaPlayer từ bản thu đã giải mã, không phụ thuộc vào các nút Play của HTML hoặc mốc câu.
- Nếu file có nhiều bản thu, ví dụ Five Essays có 5 chương, chọn bản thu trong danh sách.
- **Đọc từ câu chọn** tiếp tục lấy mốc thời gian để phát; nếu HTML không nhận diện được câu nhưng có bản thu thật, phát từ đầu bản gốc thay vì báo không có nội dung.
- Khi không có tiếng gốc: dòng thông báo nói rõ, và dùng TTS Android như bình thường.
- Kiểm thử trích xuất trên ba file người dùng gửi: R673 (1 AAC/M4A), PHP Security Flaws (1 MP3), Five Essays (5 MP3). Không lưu nội dung tài liệu của người dùng trong repo.
