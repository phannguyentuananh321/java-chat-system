# HỆ THỐNG CHAT (CHAT SYSTEM) - MÔN LẬP TRÌNH ỨNG DỤNG JAVA

Dự án đồ án học phần **Lập trình ứng dụng Java**, xây dựng theo mô hình **Maven Multi-Module** với giao diện máy khách desktop bằng **Java Swing**. Cấu trúc mã nguồn được thiết kế phân tách rõ ràng để 2 sinh viên có thể cộng tác phát triển song song trên một Git Repository mà không lo ngại xung đột (merge conflicts).

---

## 1. Thông tin chung & Bảng phân công quyền sở hữu

- **Ngôn ngữ:** Java 17 LTS (UTF-8)
- **Công cụ build:** Apache Maven (Multi-Module)
- **Giao diện:** Java Swing kết hợp FlatLaf Look and Feel
- **groupId:** `edu.hcmus`
- **artifactId gốc:** `chat-system`
- **package gốc:** `edu.hcmus.chat`

### Bảng phân công trách nhiệm & quyền sở hữu tệp (Code Ownership)

| Thành viên | Phân hệ phụ trách | Module quản lý | Lớp giao diện (JPanel) | Lớp Demo chạy thử | Phạm vi quyền hạn |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Thành viên A** | Quản trị viên (Admin) | `client-admin` | `UserManagementPanel` | `UserManagementPanelDemo` | Toàn quyền trong thư mục `client-admin/` |
| **Thành viên B** | Người dùng (User) | `client-user` | `ChatMainPanel` | `ChatMainPanelDemo` | Toàn quyền trong thư mục `client-user/` |
| **Đồng sở hữu (A & B)** | Dùng chung & Cấu hình | `common`, `pom.xml`, `docs/`, `.gitignore` | `Theme.java` | — | Cần thảo luận trước và tạo Pull Request để người kia duyệt |

---

## 2. Cấu trúc thư mục dự án

```text
chat-system/
├─ pom.xml                                    # Parent POM quản lý versions, plugins và 3 modules con
├─ .gitignore                                 # Loại bỏ target, file IDE, log, cấu hình nhạy cảm
├─ config.properties.example                  # File cấu hình mẫu tham khảo (không commit file thật)
├─ README.md                                  # Hướng dẫn build, chạy demo và quy trình làm việc Git
├─ docs/
│  ├─ decisions.md                            # Ràng buộc từ GV, quyết định công nghệ & quyền sở hữu
│  └─ screens.md                              # Bảng theo dõi danh mục và tiến độ các màn hình
├─ script/
│  └─ .gitkeep                                # Nơi lưu script chạy / build sau này
├─ git/
│  └─ .gitkeep                                # Nơi lưu git hooks nếu cần
├─ common/                                    # Module chứa tài nguyên dùng chung
│  ├─ pom.xml
│  └─ src/main/java/edu/hcmus/chat/common/ui/
│     └─ Theme.java                           # Bảng màu, font, Theme.install() & tiện ích giao diện
├─ client-admin/                              # Phân hệ Quản trị viên (Thành viên A)
│  ├─ pom.xml                                 # Cấu hình exec-maven-plugin và shade (admin.jar)
│  └─ src/
│     ├─ main/resources/images/.gitkeep       # Chứa icon/hình ảnh nạp bằng relative classpath
│     └─ main/java/edu/hcmus/chat/admin/
│        ├─ AdminMain.java                    # Entrypoint phân hệ Admin (JFrame CardLayout)
│        └─ ui/
│           ├─ UserManagementPanel.java       # Màn hình quản lý người dùng (JPanel)
│           ├─ UserManagementPanelDemo.java   # Demo chạy độc lập (1000x650) để chụp ảnh
│           └─ DummyAdminData.java            # Dữ liệu mẫu (không gọi DB/mạng trong UI)
└─ client-user/                               # Phân hệ Người dùng (Thành viên B)
   ├─ pom.xml                                 # Cấu hình exec-maven-plugin và shade (user.jar)
   └─ src/
      ├─ main/resources/images/.gitkeep        # Chứa icon/hình ảnh nạp bằng relative classpath
      └─ main/java/edu/hcmus/chat/user/
         ├─ UserMain.java                     # Entrypoint phân hệ User (JFrame CardLayout)
         ├─ network/.gitkeep                  # Thư mục chứa TCP Socket Client sau này
         └─ ui/
            ├─ ChatMainPanel.java             # Màn hình chat chính (JPanel)
            ├─ ChatMainPanelDemo.java         # Demo chạy độc lập (1000x650) để chụp ảnh
            └─ DummyUserData.java             # Dữ liệu mẫu (không gọi DB/mạng trong UI)
```

---

## 3. Hướng dẫn Biên dịch (Build) dự án

Mở terminal tại thư mục gốc của dự án (`chat-system/`):

### 3.1. Biên dịch toàn bộ các module
```bash
mvn clean compile
```

### 3.2. Đóng gói kiểm tra và tạo file Fat JAR thực thi (.jar)
```bash
mvn clean package
```
Sau lệnh trên, các file JAR thực thi sẽ được tạo ra tại:
- `client-admin/target/admin.jar`
- `client-user/target/user.jar`

### 3.3. Yêu cầu trước khi chạy (CSDL)

Ứng dụng người dùng cần **MariaDB/MySQL đang chạy** với cấu hình mặc định
`jdbc:mysql://localhost:3306/chat_system` (xem `DatabaseConnection.java`):

1. Tạo database `chat_system` và import schema hiện hành:
   ```sql
   CREATE DATABASE chat_system CHARACTER SET utf8mb4;
   ```
   ```bash
   mysql -u root -p chat_system < script/schema.sql
   ```
   Các file trong `script/migrations/` chỉ dùng để nâng cấp cơ sở dữ liệu cũ (001→003), không cần chạy khi cài mới từ `schema.sql`. Trên PowerShell dùng `Get-Content script\schema.sql | & "C:\xampp\mysql\bin\mysql.exe" -u root chat_system` thay cho cú pháp `<` của bash. Lưu ý chạy lại `schema.sql` sẽ xoá toàn bộ dữ liệu cũ trong các bảng ứng dụng.
2. **Dữ liệu mẫu (tuỳ chọn):** import `script/seed_data.sql` để có ngay tài khoản demo (ví dụ `nguyenvana` / `tranthib` / `lequangc`, mật khẩu `password123`). Seed chỉ chạy một lần trên DB trống — chạy lại khi đã có dữ liệu sẽ lỗi trùng khoá. Không import seed vẫn dùng được: tự đăng ký tài khoản trong ứng dụng.
3. **Cấu hình kết nối khác mặc định:** sao chép `config.properties.example` thành `config.properties` đặt ở thư mục làm việc khi chạy jar và sửa `db.url` / `db.username` / `db.password` — hoặc đặt biến môi trường `CHAT_DB_URL` / `CHAT_DB_USERNAME` / `CHAT_DB_PASSWORD` (biến môi trường ghi đè file). Không đặt gì thì dùng mặc định `localhost:3306`, user `root`, mật khẩu rỗng.

### 3.4. Chạy chat server realtime và client

Tin nhắn thời gian thực (mục 11.1) đi qua **tiến trình chat server** riêng
(`ChatSocketServer`, cổng mặc định **19090**). Quy trình đúng gồm 3 cửa sổ terminal:

1. **Terminal 1 — server** (giữ cửa sổ này mở trong lúc demo; cần MariaDB ở mục 3.3):
   ```powershell
   java -cp client-user\target\user.jar edu.hcmus.chat.user.socket.ChatServerMain
   ```
   Thấy dòng `Chat server listening on port 19090` là đạt.
   *(Đừng chạy `mvn -am exec:java` từ thư mục gốc cho server: plugin exec sẽ chạy ở module cha trước và báo `ClassNotFoundException`.)*
2. **Terminal 2 và 3 — hai client:**
   ```bash
   java -jar client-user/target/user.jar
   ```
   Đăng nhập hai tài khoản khác nhau, nhắn qua lại: phía nhận cập nhật ngay nhờ event `chat.message` do server bắn xuống.

> **Nếu không chạy server thì sao?** Ứng dụng **không sập**: client tự chuyển sang đọc/ghi CSDL trực tiếp (JDBC). Chat vẫn lưu và xem được lịch sử, nhưng **không có đẩy realtime** — tin của phía bên kia chỉ hiện khi tải lại hội thoại, gửi một tin, hoặc đăng nhập lại. Vì vậy khi demo/chấm mục realtime, hãy chạy server ở Terminal 1 như trên.

**Tiện lợi trên một máy:** cửa sổ người dùng sẽ tự thử mở server nhúng trên cổng 19090 nếu cổng còn trống, nên mở hai cửa sổ client là đã có realtime mà không cần Terminal 1 (cửa sổ mở trước giữ server; đóng cửa sổ đó thì server nhúng dừng). Nếu cổng đã có server riêng chạy, client tự nối vào server đó. Tắt server nhúng bằng biến `CHAT_EMBEDDED_SERVER=false`. Ngoài tin nhắn, server còn phát event làm mới khi lời mời kết bạn/bạn bè thay đổi, khi thành viên hoặc tên nhóm thay đổi, và khi có người đăng nhập — các cửa sổ đang mở tự tải lại danh sách mà không cần đóng/mở lại thủ công (khi không có server, client dùng JDBC trực tiếp và chỉ làm mới ở các thao tác của người dùng).

### 3.5. Biến môi trường (tuỳ chọn)

Đặt biến trong terminal sẽ chạy ứng dụng (PowerShell: `$env:TÊN_BIẾN = "giá trị"`, hoặc `setx TÊN_BIẾN "giá trị"` rồi mở lại terminal). Không commit giá trị thật vào repo.

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `CHAT_DB_URL` / `CHAT_DB_USERNAME` / `CHAT_DB_PASSWORD` | file `config.properties`, rồi mặc định localhost/root/rỗng | Ghi đè cấu hình kết nối CSDL của cả server lẫn client (xem mục 3.3) |
| `GROQ_API_KEY` | — (chưa cấu hình) | Khoá Groq cho chức năng AI (mục 11.8); trống thì hai nút AI bị vô hiệu hoá, chat vẫn bình thường |
| `GROQ_MODEL` | `openai/gpt-oss-20b` | Model Groq thay thế khi model mặc định không khả dụng với khoá |
| `CHAT_SERVER_HOST` / `CHAT_SERVER_PORT` | `127.0.0.1` / `19090` | Địa chỉ server chat mà client nối tới (và server nhúng lắng nghe) |
| `CHAT_EMBEDDED_SERVER` | bật | Đặt `false` để tắt server nhúng trong cửa sổ người dùng |
| `CHAT_ENV`, `CHAT_SMTP_*` | dev (outbox) | Gửi email đặt lại mật khẩu qua SMTP thật khi `CHAT_ENV=production` kèm `CHAT_SMTP_HOST/PORT/USERNAME/PASSWORD/FROM/SECURITY` |

---

## 4. Hướng dẫn chạy thử giao diện và các bản Demo

### Cách 1: Chạy trực tiếp từng màn hình Demo (1000 x 650)

- **Màn hình Quản lý người dùng của Thành viên A (Admin):**
  ```bash
  mvn exec:java -pl client-admin -Dexec.mainClass="edu.hcmus.chat.admin.ui.UserManagementPanelDemo"
  ```

- **Màn hình Khung chat chính của Thành viên B (User):**
  ```bash
  mvn exec:java -pl client-user -Dexec.mainClass="edu.hcmus.chat.user.ui.ChatMainPanelDemo"
  ```

### Cách 2: Chạy ứng dụng chính qua Maven `exec:java`

- **Khởi chạy ứng dụng Admin:**
  ```bash
  mvn exec:java -pl client-admin
  ```

- **Khởi chạy ứng dụng Người dùng:**
  ```bash
  mvn exec:java -pl client-user
  ```

### Cách 3: Chạy từ file JAR đóng gói (Sau khi đã chạy `mvn clean package`)

- **Chạy Admin:**
  ```bash
  java -jar client-admin/target/admin.jar
  ```

- **Chạy User:**
  ```bash
  java -jar client-user/target/user.jar
  ```

---

## 5. Quy trình làm việc với Git & GitHub (Bắt buộc tuân thủ)

Để bảo đảm 2 thành viên không bao giờ xảy ra xung đột mã nguồn:

### 5.1. Cấu trúc nhánh (Branching Model)
- **`main`**: Nhánh lưu trữ mã nguồn ổn định nhất, chỉ merge khi đã kiểm thử xong.
- **`develop`**: Nhánh tích hợp thường xuyên của cả nhóm.
- **Nhánh tính năng (Feature branches):**
  - Thành viên A tạo nhánh từ `develop`: `feature/admin-<tên-màn-hình>` (Ví dụ: `feature/admin-user-management`).
  - Thành viên B tạo nhánh từ `develop`: `feature/user-<tên-màn-hình>` (Ví dụ: `feature/user-chat-main`).

### 5.2. Quy tắc Commit (Conventional Commits)
- Chia nhỏ commit theo từng công việc cụ thể, thông điệp rõ ràng:
  - `feat: <nội dung>` (khi thêm giao diện hoặc chức năng mới)
  - `fix: <nội dung>` (khi sửa lỗi giao diện hoặc logic)
  - `docs: <nội dung>` (khi cập nhật tài liệu hướng dẫn)
  - `refactor: <nội dung>` (khi tối ưu hóa mã nguồn mà không đổi hành vi)

### 5.3. Quy trình Pull Request & Review
1. Tuyệt đối **không commit trực tiếp** lên nhánh `main` hoặc `develop`.
2. Khi hoàn thành công việc trên nhánh tính năng, đẩy lên GitHub và mở **Pull Request (PR)** vào nhánh `develop`.
3. Thành viên còn lại sẽ review code. Kiểm tra không có xung đột mới tiến hành Merge.

### 5.4. Quy tắc an toàn & bảo mật
- **Chỉ sửa file trong module của mình:** Thành viên A chỉ sửa trong `client-admin/`, Thành viên B chỉ sửa trong `client-user/`.
- Nếu có nhu cầu bổ sung thư viện trong `pom.xml`, chỉnh sửa `common/` hoặc tài liệu `docs/`, bắt buộc phải thông báo và thống nhất trước với thành viên kia.
- Tuyệt đối **không commit mật khẩu, tài khoản CSDL, file cấu hình thật** lên Git. Chỉ commit file mẫu `config.properties.example`.
