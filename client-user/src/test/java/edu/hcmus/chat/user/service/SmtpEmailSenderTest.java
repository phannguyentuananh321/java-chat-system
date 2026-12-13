package edu.hcmus.chat.user.service;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import org.junit.jupiter.api.Test;

import javax.mail.Message;
import javax.mail.Multipart;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm chứng {@link SmtpEmailSender} gửi thư thật qua giao thức SMTP tới
 * GreenMail (máy chủ thư giả lập trong tiến trình test), không phải bằng
 * cách tự dựng SMTP server giả.
 */
class SmtpEmailSenderTest {

    @Test
    void sendsTemporaryPasswordToConfiguredRecipient() throws Exception {
        int port = freePort();
        GreenMail greenMail = new GreenMail(new ServerSetup(port, "127.0.0.1", "smtp"));
        greenMail.start();
        try {
            SmtpEmailSender sender = new SmtpEmailSender(new SmtpConfig(
                    "127.0.0.1", port, null, null, "noreply@chat.hcmus.edu.vn",
                    SmtpConfig.Security.NONE));

            sender.sendTemporaryPassword("alice@example.com", "TempPass12345678");

            MimeMessage[] received = greenMail.getReceivedMessages();
            assertEquals(1, received.length);
            assertEquals("alice@example.com",
                    ((InternetAddress) received[0].getRecipients(Message.RecipientType.TO)[0]).getAddress());
            assertEquals("noreply@chat.hcmus.edu.vn",
                    ((InternetAddress) received[0].getFrom()[0]).getAddress());
            String body = extractText(received[0]);
            assertTrue(body.contains("TempPass12345678"),
                    "thư phải chứa chính mật khẩu tạm thời: " + body);
        } finally {
            greenMail.stop();
        }
    }

    @Test
    void unreachableServerThrowsInsteadOfReportingSuccess() throws Exception {
        int closedPort = freePort();
        SmtpEmailSender sender = new SmtpEmailSender(new SmtpConfig(
                "127.0.0.1", closedPort, null, null, "noreply@chat.hcmus.edu.vn",
                SmtpConfig.Security.NONE));

        assertThrows(Exception.class,
                () -> sender.sendTemporaryPassword("alice@example.com", "TempPass12345678"),
                "không kết nối được SMTP phải ném lỗi, không được báo đã gửi");
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String extractText(MimeMessage message) throws Exception {
        // GreenMail trả MimeMessage của javax.mail trong khi sender dùng
        // Jakarta Mail: đọc raw bytes rồi parse lại bằng Jakarta để lấy nội
        // dung đã giải mã, tránh xung đột DataContentHandler hai thế hệ API.
        var rawOut = new java.io.ByteArrayOutputStream();
        message.writeTo(rawOut);
        byte[] raw = rawOut.toByteArray();
        var jakartaMessage = new jakarta.mail.internet.MimeMessage(
                jakarta.mail.Session.getInstance(new java.util.Properties()),
                new java.io.ByteArrayInputStream(raw));
        Object content = jakartaMessage.getContent();
        if (content instanceof String text) {
            return text;
        }
        if (content instanceof Multipart multipart) {
            StringBuilder body = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                Object partContent = multipart.getBodyPart(i).getContent();
                if (partContent instanceof String text) {
                    body.append(text);
                }
            }
            return body.toString();
        }
        return String.valueOf(content);
    }
}
