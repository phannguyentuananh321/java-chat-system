package edu.hcmus.chat.user.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Ghi mật khẩu tạm thời vào outbox cục bộ thay vì gửi email thật.
 *
 * <p>Chỉ dùng ở môi trường development khi chưa cấu hình SMTP. Không in
 * mật khẩu ra log. Thư mục outbox nằm dưới thư mục người dùng và được đặt
 * quyền chỉ chủ sở hữu đọc/ghi khi hệ thống tệp hỗ trợ POSIX.</p>
 */
public class OutboxEmailSender implements EmailSender {

    private static final Set<PosixFilePermission> OWNER_ONLY = EnumSet.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE
    );

    private final Path outboxDirectory;

    public OutboxEmailSender() {
        this(Path.of(System.getProperty("user.home"), ".chat-system", "outbox"));
    }

    public OutboxEmailSender(Path outboxDirectory) {
        this.outboxDirectory = outboxDirectory;
    }

    @Override
    public void sendTemporaryPassword(String email, String temporaryPassword) throws IOException {
        Files.createDirectories(outboxDirectory);
        restrictDirectoryPermissions(outboxDirectory);

        Path file = outboxDirectory.resolve(
                "reset-" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".txt");
        String content = "To: " + email + System.lineSeparator()
                + "Mật khẩu tạm thời: " + temporaryPassword + System.lineSeparator();
        try {
            Files.writeString(file, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            restrictFilePermissions(file);
        } catch (IOException e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    private static void restrictDirectoryPermissions(Path directory) {
        try {
            Files.setPosixFilePermissions(directory, OWNER_ONLY);
        } catch (IOException | UnsupportedOperationException ignored) {
            // Windows không hỗ trợ POSIX; vẫn giữ outbox ngoài thư mục dự án
        }
    }

    private static void restrictFilePermissions(Path file) {
        try {
            Files.setPosixFilePermissions(file, EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE
            ));
        } catch (IOException | UnsupportedOperationException ignored) {
            // xem restrictDirectoryPermissions
        }
    }
}
