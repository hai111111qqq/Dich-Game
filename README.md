# Dịch Game (Trung → Việt)

App Android dịch chữ Hán trên màn hình game (vd. Giang Nam Bách Cảnh Đồ) sang tiếng Việt:
chụp màn hình → OCR chữ Hán (ML Kit) → dịch offline (ML Kit) → vẽ bản dịch đè lên đúng chỗ chữ gốc.

## Cách có file APK

**Cách 1 – chỉ cần điện thoại (GitHub Actions):**
1. Tạo repo mới trên GitHub, upload toàn bộ thư mục này lên (giữ nguyên cả thư mục `.github`).
2. Vào tab Actions → workflow "Build APK" → Run workflow (hoặc tự chạy khi push).
3. Chạy xong, tải artifact `GameTranslator-debug-apk`, giải nén ra `app-debug.apk` và cài.

**Cách 2 – Android Studio (PC):** mở thư mục này, đợi Gradle sync, bấm Build → Build APK(s).

## Cách dùng
1. Mở app, bấm **Bắt đầu** → cấp quyền "Hiển thị trên ứng dụng khác".
2. Lần đầu cần mạng để tải model dịch Trung → Việt (~30 MB), sau đó dùng offline.
3. Khi hệ thống hỏi quyền ghi màn hình, chọn **Toàn bộ màn hình** (nếu chọn một ứng dụng thì chọn game).
4. Mở game. Nút nổi **Dịch**:
   - Chạm: dịch màn hình hiện tại; chạm lại để xoá bản dịch.
   - Giữ ~1 giây: bật/tắt chế độ tự động (nút xanh lá, dịch lại mỗi ~2,5 giây).
   - Kéo để di chuyển nút.
5. Dừng: nút Dừng trong app hoặc trong thông báo.

## Giới hạn
- Chất lượng dịch offline của ML Kit chỉ ở mức tạm; thuật ngữ game/Hán cổ có thể sai.
- Chế độ tự động làm bản dịch nhấp nháy ngắn mỗi lần chụp (phải ẩn bản dịch để OCR đọc chữ gốc).
- Chữ cách điệu, chữ dọc hoặc quá nhỏ có thể OCR sai.
