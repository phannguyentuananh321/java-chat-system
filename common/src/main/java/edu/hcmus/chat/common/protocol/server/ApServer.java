package edu.hcmus.chat.common.protocol.server;

import edu.hcmus.chat.common.protocol.ApProtocol;
import edu.hcmus.chat.common.protocol.event.ApEventSender;
import edu.hcmus.chat.common.protocol.frame.ApAction;
import edu.hcmus.chat.common.protocol.frame.ApRequest;
import edu.hcmus.chat.common.protocol.frame.ApResponse;
import edu.hcmus.chat.common.protocol.frame.ApStatus;
import edu.hcmus.chat.common.protocol.transport.ApConnection;

import java.io.Closeable;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The server side, all layers wired together:
 *
 *   accept -> one thread per connection -> read request -> dispatcher -> handler
 *          -> write response -> read the next request ...
 *
 * One request at a time per connection, answered in order: that is the
 * protocol's rule, so there are no request ids.
 *
 * The event register request (SEND /events/register) is answered by the server
 * itself, because it is part of the protocol, not of the app's contract.
 */
public class ApServer implements Closeable {

    private static final int EVENT_CONNECT_TIMEOUT_MILLIS = 5000;

    private final int requestedPort;
    private final ApDispatcher dispatcher;
    private final Map<Long, ApSession> sessions = new ConcurrentHashMap<>();
    private final Map<Long, ApConnection> connections = new ConcurrentHashMap<>();
    private final AtomicLong nextSessionId = new AtomicLong(1);

    private volatile Consumer<ApSession> onDisconnect = session -> { };
    private volatile Predicate<ApSession> canRegisterEvents = session -> true;
    private ServerSocket serverSocket;

    /**
     * @param port 0 picks a free port (useful in tests), see port()
     */
    public ApServer(int port, ApDispatcher dispatcher) {
        this.requestedPort = port;
        this.dispatcher = dispatcher;
    }

    /**
     * Runs after a connection ends, for any reason. The app marks the user
     * offline here, closes the session row, etc.
     */
    public ApServer onDisconnect(Consumer<ApSession> callback) {
        this.onDisconnect = callback;
        return this;
    }

    /**
     * Decides who may open an event channel, e.g. session -> session.get("userId") != null
     * to require login first. Default: anyone.
     */
    public ApServer canRegisterEvents(Predicate<ApSession> check) {
        this.canRegisterEvents = check;
        return this;
    }

    /**
     * Binds the port and starts accepting in a background thread. Returns right away.
     */
    public synchronized void start() throws IOException {
        if (serverSocket != null) {
            throw new IllegalStateException("Server already started");
        }
        serverSocket = new ServerSocket(requestedPort);
        Thread acceptThread = new Thread(this::acceptLoop, "ap-server-accept");
        acceptThread.start();
    }

    /**
     * The real port (differs from the constructor's when that was 0).
     */
    public int port() {
        return serverSocket.getLocalPort();
    }

    /**
     * Sessions of all connected clients, to find who to send an event to.
     */
    public List<ApSession> sessions() {
        return new ArrayList<>(sessions.values());
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                ApConnection connection = new ApConnection(socket);
                ApSession session = new ApSession(nextSessionId.getAndIncrement(), connection.remoteAddress());
                sessions.put(session.id(), session);
                connections.put(session.id(), connection);

                Thread thread = new Thread(() -> serve(connection, session), "ap-session-" + session.id());
                thread.setDaemon(true);
                thread.start();
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    System.err.println("Accept failed: " + e.getMessage());
                }
            }
        }
    }

    /**
     * The loop of one connection: request in, response out, until the client leaves.
     */
    private void serve(ApConnection connection, ApSession session) {
        try {
            while (true) {
                ApRequest request = connection.reader().readRequest();
                if (request == null) {
                    break; // client closed the connection
                }
                connection.send(handle(request, session));
            }
        } catch (IOException e) {
            // dropped connection or a frame that isn't valid AP: either way this client is done
        } finally {
            connection.close();
            sessions.remove(session.id());
            connections.remove(session.id());
            session.eventSender(null); // closes the event channel too
            try {
                onDisconnect.accept(session);
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }
    }

    private ApResponse handle(ApRequest request, ApSession session) {
        if (request.action() == ApAction.SEND && request.route().equals(ApProtocol.ROUTE_EVENT_REGISTER)) {
            return registerEvents(request, session);
        }
        return dispatcher.dispatch(request, session);
    }

    /**
     * Connects back to the client's listener at the IP this request came from.
     * Success only once that connection is really open.
     */
    private ApResponse registerEvents(ApRequest request, ApSession session) {
        if (!canRegisterEvents.test(session)) {
            return ApDispatcher.error(ApStatus.UNAUTHORIZED.code(), ApStatus.UNAUTHORIZED.text(),
                    "Not allowed to register for events");
        }
        String secret = request.headers().get(ApProtocol.HEADER_EVENT_SECRET);
        int port;
        try {
            port = (int) request.headers().getLong(ApProtocol.HEADER_EVENT_PORT, -1);
        } catch (NumberFormatException e) {
            port = -1;
        }
        if (port < 1 || port > 65535 || secret == null || secret.isBlank()) {
            return ApDispatcher.error(ApStatus.BAD_REQUEST.code(), ApStatus.BAD_REQUEST.text(),
                    "Event-Port (1-65535) and Event-Secret headers are required");
        }

        String host = session.remoteAddress().getHostAddress();
        try {
            session.eventSender(ApEventSender.connect(host, port, secret, EVENT_CONNECT_TIMEOUT_MILLIS));
            return new ApResponse(ApStatus.OK);
        } catch (IOException e) {
            return ApDispatcher.error(ApStatus.BAD_GATEWAY.code(), ApStatus.BAD_GATEWAY.text(),
                    "Could not connect to " + host + ":" + port + " (" + e.getMessage() + ")");
        }
    }

    /**
     * Stops accepting and drops every client.
     */
    @Override
    public synchronized void close() {
        if (serverSocket == null) {
            return;
        }
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // nothing useful to do
        }
        for (ApConnection connection : connections.values()) {
            connection.close();
        }
    }
}
