package edu.hcmus.chat.user.socket;

import edu.hcmus.chat.user.dao.ChatDaoImplement;

import java.util.concurrent.CountDownLatch;

/**
 * Điểm khởi động máy chủ chat (AP-Protocol) để chạy độc lập tiến trình
 * khi demo/kiểm thử realtime giữa hai client:
 *
 * <pre>
 * java ... ChatServerMain [port]   // mặc định 19090
 * </pre>
 *
 * Máy chủ dùng chính các DAO hiện có của client-user để lưu/đọc DB, nên
 * cần MariaDB đang chạy với schema hiện tại.
 */
public class ChatServerMain {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 19090;
        ChatSocketServer server = new ChatSocketServer(new ChatDaoImplement(), port);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "chat-server-shutdown"));
        server.start();
        System.out.println("Chat server listening on port " + server.port());
        new CountDownLatch(1).await();
    }
}
