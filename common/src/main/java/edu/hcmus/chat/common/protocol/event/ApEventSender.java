package edu.hcmus.chat.common.protocol.event;

import edu.hcmus.chat.common.protocol.ApProtocol;
import edu.hcmus.chat.common.protocol.frame.ApEvent;
import edu.hcmus.chat.common.protocol.json.ApJson;
import edu.hcmus.chat.common.protocol.transport.ApConnection;

import java.io.Closeable;
import java.io.IOException;

/**
 * Server side of the event channel: a connection to one client's event listener.
 * Every event it sends carries the client's secret, so the client can tell
 * real events from anything else that connects to its listener port.
 *
 * Any server-side component can create one (it only needs host, port, secret),
 * not just the server that received the register request.
 */
public class ApEventSender implements Closeable {

    private final ApConnection connection;
    private final String secret;

    private ApEventSender(ApConnection connection, String secret) {
        this.connection = connection;
        this.secret = secret;
    }

    public static ApEventSender connect(String host, int port, String secret, int timeoutMillis) throws IOException {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Event secret is required");
        }
        return new ApEventSender(ApConnection.connect(host, port, timeoutMillis), secret);
    }

    /**
     * Sends "AP-1.0 EVENT &lt;name&gt;" with the body as JSON (null = no body).
     * Safe to call from several threads at once.
     *
     * @throws IOException when the client is gone; the sender is closed then
     */
    public void send(String eventName, Object body) throws IOException {
        ApEvent event = new ApEvent(eventName);
        event.headers().set(ApProtocol.HEADER_EVENT_SECRET, secret);
        ApJson.writeBody(event, body);
        try {
            connection.send(event);
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    public boolean isClosed() {
        return connection.isClosed();
    }

    @Override
    public void close() {
        connection.close();
    }
}
