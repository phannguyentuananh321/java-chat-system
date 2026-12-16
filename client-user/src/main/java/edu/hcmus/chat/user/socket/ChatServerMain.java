package edu.hcmus.chat.user.socket;

import edu.hcmus.chat.user.dao.ChatDaoImplement;

import java.util.concurrent.CountDownLatch;

/**
 * Entry point of the chat server (AP-Protocol) as a standalone process
 * for realtime demos/tests between two clients:
 *
 * <pre>
 * java ... ChatServerMain [port]   // default 19090
 * </pre>
 *
 * The server reuses client-user's existing DAOs for DB read/write, so
 * a running MariaDB with the current schema is required.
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
