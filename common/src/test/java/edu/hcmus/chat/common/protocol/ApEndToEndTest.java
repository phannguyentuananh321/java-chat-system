package edu.hcmus.chat.common.protocol;

import edu.hcmus.chat.common.protocol.client.ApClient;
import edu.hcmus.chat.common.protocol.event.ApEventListener;
import edu.hcmus.chat.common.protocol.event.ApEventSender;
import edu.hcmus.chat.common.protocol.frame.ApAction;
import edu.hcmus.chat.common.protocol.frame.ApRequest;
import edu.hcmus.chat.common.protocol.frame.ApResponse;
import edu.hcmus.chat.common.protocol.frame.ApStatus;
import edu.hcmus.chat.common.protocol.json.ApJson;
import edu.hcmus.chat.common.protocol.server.ApDispatcher;
import edu.hcmus.chat.common.protocol.server.ApServer;
import edu.hcmus.chat.common.protocol.server.ApSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Everything over real sockets on localhost: client -> server -> dispatcher ->
 * handler -> response, and the event channel back to the client.
 */
class ApEndToEndTest {

    // Request/response bodies, like the app's contract would define them
    record LoginBody(String username, String password) {}

    record LoginResult(int userId, String fullName) {}

    record SendMessageBody(int conversationId, String content) {}

    record MessageEvent(int conversationId, String from, String content, LocalDateTime sentAt) {}

    record Profile(String name, LocalDate birthday, List<String> tags) {}

    private ApServer server;
    private ApClient client;
    private final CountDownLatch disconnected = new CountDownLatch(1);

    @BeforeEach
    void startServer() throws Exception {
        ApDispatcher dispatcher = new ApDispatcher();

        dispatcher.send("/auth/login", LoginBody.class, (ctx, body) -> {
            if (!"secret1".equals(body.password())) {
                throw ApException.unauthorized("Sai tên đăng nhập hoặc mật khẩu");
            }
            ctx.session().set("userId", 7);
            return new LoginResult(7, "Nguyễn Văn A");
        });

        dispatcher.get("/me", (ctx, none) -> {
            Integer userId = ctx.session().get("userId");
            if (userId == null) {
                throw ApException.unauthorized("Log in first");
            }
            return new LoginResult(userId, "Nguyễn Văn A");
        });

        // Echo with a server-filled "from": the pattern for chat messages
        dispatcher.send("/messages", SendMessageBody.class, (ctx, body) -> {
            ApEventSender events = ctx.session().eventSender();
            events.send("message.new", new MessageEvent(body.conversationId(), "user" + ctx.session().get("userId"),
                    body.content(), LocalDateTime.of(2026, 12, 8, 21, 15)));
            return null;
        });

        dispatcher.send("/crash", (ctx, none) -> {
            throw new IllegalStateException("bug");
        });

        server = new ApServer(0, dispatcher)
                .canRegisterEvents(session -> session.get("userId") != null)
                .onDisconnect(session -> disconnected.countDown());
        server.start();
        client = ApClient.connect("127.0.0.1", server.port());
    }

    @AfterEach
    void stop() {
        client.close();
        server.close();
    }

    @Test
    void typedRequestAndResponse() throws Exception {
        LoginResult result = client.send("/auth/login", new LoginBody("nguyenvana", "secret1"), LoginResult.class);
        assertEquals(7, result.userId());
        assertEquals("Nguyễn Văn A", result.fullName());
    }

    @Test
    void loginStateLivesOnTheConnection() throws Exception {
        ApException before = assertThrows(ApException.class, () -> client.get("/me", LoginResult.class));
        assertEquals(401, before.statusCode());

        client.send("/auth/login", new LoginBody("nguyenvana", "secret1"), Void.class);
        assertEquals(7, client.get("/me", LoginResult.class).userId());

        // A second connection is a different session: not logged in
        try (ApClient other = ApClient.connect("127.0.0.1", server.port())) {
            assertThrows(ApException.class, () -> other.get("/me", LoginResult.class));
        }
    }

    @Test
    void handlerErrorReachesClientWithStatusAndReason() {
        ApException error = assertThrows(ApException.class,
                () -> client.send("/auth/login", new LoginBody("x", "wrong"), LoginResult.class));
        assertEquals(ApStatus.UNAUTHORIZED, error.status());
        assertEquals("Sai tên đăng nhập hoặc mật khẩu", error.getMessage());
    }

    @Test
    void unknownRouteBadJsonAndCrashGiveErrorsAndKeepTheConnection() throws Exception {
        ApException notFound = assertThrows(ApException.class, () -> client.get("/nope", Void.class));
        assertEquals(404, notFound.statusCode());

        ApRequest badJson = new ApRequest(ApAction.SEND, "/auth/login");
        badJson.bodyText("{not json");
        assertEquals(400, client.exchange(badJson).statusCode());

        ApException crash = assertThrows(ApException.class, () -> client.send("/crash", null, Void.class));
        assertEquals(500, crash.statusCode());
        assertEquals("Server error", crash.getMessage());

        // still usable afterwards
        assertEquals(7, client.send("/auth/login", new LoginBody("a", "secret1"), LoginResult.class).userId());
    }

    @Test
    void eventsArriveWithTheSecret() throws Exception {
        BlockingQueue<MessageEvent> received = new LinkedBlockingQueue<>();
        try (ApEventListener listener = new ApEventListener()) {
            listener.on("message.new", MessageEvent.class, received::add);

            // Registering before login is refused by the app's rule
            ApException refused = assertThrows(ApException.class, () -> client.registerEvents(listener));
            assertEquals(401, refused.statusCode());

            client.send("/auth/login", new LoginBody("nguyenvana", "secret1"), Void.class);
            client.registerEvents(listener);
            client.send("/messages", new SendMessageBody(17, "Xin chào Bob!"), Void.class);

            MessageEvent event = received.poll(5, TimeUnit.SECONDS);
            assertNotNull(event, "event should arrive");
            assertEquals(17, event.conversationId());
            assertEquals("user7", event.from());
            assertEquals("Xin chào Bob!", event.content());
            assertEquals(LocalDateTime.of(2026, 12, 8, 21, 15), event.sentAt());
        }
    }

    @Test
    void eventsWithoutTheSecretAreDropped() throws Exception {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        try (ApEventListener listener = new ApEventListener()) {
            listener.on("ping", String.class, received::add);
            listener.start();

            // Something else on the network connects with a guessed secret
            try (ApEventSender stranger = ApEventSender.connect("127.0.0.1", listener.port(), "guess", 2000)) {
                stranger.send("ping", "fake");
            }
            // The real sender, e.g. another server-side service on a different machine
            try (ApEventSender real = ApEventSender.connect("127.0.0.1", listener.port(), listener.secret(), 2000)) {
                real.send("ping", "real");
                real.send("unknown.event", "ignored");
                assertEquals("real", received.poll(5, TimeUnit.SECONDS));
            }
            assertNull(received.poll(300, TimeUnit.MILLISECONDS), "the fake event must not get through");
        }
    }

    @Test
    void registerFailsWhenNobodyListens() throws Exception {
        client.send("/auth/login", new LoginBody("nguyenvana", "secret1"), Void.class);
        ApEventListener listener = new ApEventListener();
        int deadPort = listener.port();
        listener.close(); // port no longer listening

        ApRequest request = new ApRequest(ApAction.SEND, ApProtocol.ROUTE_EVENT_REGISTER);
        request.headers().set(ApProtocol.HEADER_EVENT_PORT, deadPort);
        request.headers().set(ApProtocol.HEADER_EVENT_SECRET, "x");
        ApResponse response = client.exchange(request);
        assertEquals(502, response.statusCode());
        assertTrue(ApJson.readBody(response, ApErrorBody.class).message().startsWith("Could not connect"));
    }

    @Test
    void serverNoticesDisconnect() throws Exception {
        client.send("/auth/login", new LoginBody("nguyenvana", "secret1"), Void.class);
        assertEquals(1, server.sessions().size());
        client.close();
        assertTrue(disconnected.await(5, TimeUnit.SECONDS));
        assertTrue(server.sessions().isEmpty());
    }

    @Test
    void manyClientsAtOnce() throws Exception {
        Thread[] threads = new Thread[8];
        Throwable[] failure = new Throwable[1];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                try (ApClient c = ApClient.connect("127.0.0.1", server.port())) {
                    for (int j = 0; j < 20; j++) {
                        assertEquals(7, c.send("/auth/login", new LoginBody("u", "secret1"), LoginResult.class).userId());
                    }
                } catch (Throwable t) {
                    failure[0] = t;
                }
            });
            threads[i].start();
        }
        for (Thread thread : threads) {
            thread.join(10_000);
        }
        assertNull(failure[0]);
    }

    @Test
    void jsonHandlesRecordsDatesAndLists() {
        Profile profile = new Profile("Trần Thị B", LocalDate.of(2004, 7, 25), List.of("a", "b"));
        String json = ApJson.toJson(profile);
        assertEquals("{\"name\":\"Trần Thị B\",\"birthday\":\"2004-07-25\",\"tags\":[\"a\",\"b\"]}", json);
        assertEquals(profile, ApJson.fromJson(json, Profile.class));
    }
}
