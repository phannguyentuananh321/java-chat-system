package edu.hcmus.chat.common.protocol.event;

import com.google.gson.JsonParseException;
import edu.hcmus.chat.common.protocol.ApProtocol;
import edu.hcmus.chat.common.protocol.frame.ApEvent;
import edu.hcmus.chat.common.protocol.json.ApJson;
import edu.hcmus.chat.common.protocol.transport.ApConnection;

import java.io.Closeable;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Client side of the event channel.
 *
 * Listens on a free port (the OS picks it), with a random secret. Send both to
 * the server through ApClient.registerEvents(); the server connects back and
 * pushes EVENT frames. Each event must carry the secret, otherwise it is dropped
 * and that connection is closed.
 *
 * Event handlers run on the listener's own thread, NOT the Swing thread:
 * wrap UI updates in SwingUtilities.invokeLater.
 */
public class ApEventListener implements Closeable {

    private final ServerSocket serverSocket;
    private final String secret;
    private final Map<String, EventRoute<?>> handlers = new ConcurrentHashMap<>();
    private final Set<ApConnection> connections = ConcurrentHashMap.newKeySet();
    private volatile Runnable onConnectionLost = () -> { };
    private volatile boolean started = false;

    public ApEventListener() throws IOException {
        this.serverSocket = new ServerSocket(0); // 0 = any free port, so two apps on one PC don't clash
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        this.secret = HexFormat.of().formatHex(random);
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public String secret() {
        return secret;
    }

    /**
     * Registers what to do when an event with that name arrives.
     * The body is read into bodyType (use Void.class when the event has no body).
     * Events nobody registered for are ignored, so the server can add new ones safely.
     */
    public <T> ApEventListener on(String eventName, Class<T> bodyType, Consumer<T> handler) {
        handlers.put(eventName, new EventRoute<>(bodyType, handler));
        return this;
    }

    /**
     * Called when a connection that delivered real (secret-checked) events ends,
     * i.e. the client stops getting live updates.
     */
    public ApEventListener onConnectionLost(Runnable callback) {
        this.onConnectionLost = callback;
        return this;
    }

    /**
     * Starts accepting connections in the background. Safe to call twice.
     * Each accepted connection is read on its own thread; normally there is only the server's.
     */
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        Thread acceptThread = new Thread(this::acceptLoop, "ap-event-accept-" + port());
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                ApConnection connection = new ApConnection(socket);
                connections.add(connection);
                Thread readThread = new Thread(() -> readLoop(connection), "ap-event-read-" + port());
                readThread.setDaemon(true);
                readThread.start();
            } catch (IOException e) {
                // accept() fails with an exception when close() closes the server socket: just stop
                if (!serverSocket.isClosed()) {
                    System.err.println("Event listener accept failed: " + e.getMessage());
                }
            }
        }
    }

    private void readLoop(ApConnection connection) {
        boolean trusted = false;
        try {
            while (true) {
                ApEvent event = connection.reader().readEvent();
                if (event == null) {
                    break; // closed cleanly
                }
                if (!hasSecret(event)) {
                    System.err.println("Event without the right secret, closing that connection");
                    break;
                }
                trusted = true;
                deliver(event);
            }
        } catch (IOException e) {
            // connection dropped or sent garbage: handled below like a close
        } finally {
            connection.close();
            connections.remove(connection);
            if (trusted && !serverSocket.isClosed()) {
                onConnectionLost.run();
            }
        }
    }

    private boolean hasSecret(ApEvent event) {
        String sent = event.headers().get(ApProtocol.HEADER_EVENT_SECRET);
        // MessageDigest.isEqual takes the same time however many characters match
        return sent != null && MessageDigest.isEqual(
                sent.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8));
    }

    private void deliver(ApEvent event) {
        EventRoute<?> route = handlers.get(event.name());
        if (route == null) {
            return;
        }
        try {
            route.call(event);
        } catch (JsonParseException e) {
            System.err.println("Event " + event.name() + " has a body that doesn't match its type: " + e.getMessage());
        } catch (RuntimeException e) {
            // one broken handler must not kill the event channel
            System.err.println("Event handler for " + event.name() + " failed");
            e.printStackTrace();
        }
    }

    @Override
    public void close() {
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // nothing useful to do
        }
        for (ApConnection connection : connections) {
            connection.close();
        }
    }

    private record EventRoute<T>(Class<T> bodyType, Consumer<T> handler) {

        void call(ApEvent event) {
            handler.accept(ApJson.readBody(event, bodyType));
        }
    }
}
