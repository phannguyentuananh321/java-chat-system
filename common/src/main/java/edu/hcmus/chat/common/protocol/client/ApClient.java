package edu.hcmus.chat.common.protocol.client;

import com.google.gson.JsonParseException;
import edu.hcmus.chat.common.protocol.ApErrorBody;
import edu.hcmus.chat.common.protocol.ApException;
import edu.hcmus.chat.common.protocol.ApProtocol;
import edu.hcmus.chat.common.protocol.event.ApEventListener;
import edu.hcmus.chat.common.protocol.frame.ApAction;
import edu.hcmus.chat.common.protocol.frame.ApProtocolException;
import edu.hcmus.chat.common.protocol.frame.ApRequest;
import edu.hcmus.chat.common.protocol.frame.ApResponse;
import edu.hcmus.chat.common.protocol.json.ApJson;
import edu.hcmus.chat.common.protocol.transport.ApConnection;

import java.io.Closeable;
import java.io.IOException;

/**
 * The client side: one connection to the server, one request at a time.
 *
 *   ApClient client = ApClient.connect("127.0.0.1", 8888);
 *   LoginResult result = client.send("/auth/login", new LoginBody("an", "pass"), LoginResult.class);
 *   FriendList friends = client.get("/friends", FriendList.class);
 *
 * Methods are synchronized: if two threads call at once, the second waits for
 * the first response, so responses never get mixed up.
 * Calls block, so don't make them on the Swing thread (use a SwingWorker).
 */
public class ApClient implements Closeable {

    private static final int CONNECT_TIMEOUT_MILLIS = 5000;

    private final ApConnection connection;

    private ApClient(ApConnection connection) {
        this.connection = connection;
    }

    public static ApClient connect(String host, int port) throws IOException {
        return new ApClient(ApConnection.connect(host, port, CONNECT_TIMEOUT_MILLIS));
    }

    /** GET with no body. */
    public <R> R get(String route, Class<R> responseType) throws ApException, IOException {
        return request(ApAction.GET, route, null, responseType);
    }

    /** GET whose body carries the query (filters, ids...). */
    public <R> R get(String route, Object query, Class<R> responseType) throws ApException, IOException {
        return request(ApAction.GET, route, query, responseType);
    }

    /**
     * SEND with a body (null for none). Use Void.class when there's nothing to read back.
     */
    public <R> R send(String route, Object body, Class<R> responseType) throws ApException, IOException {
        return request(ApAction.SEND, route, body, responseType);
    }

    /**
     * Sends the request, waits for the response, and reads its body as responseType.
     *
     * @throws ApException  the server answered with an error status (message = its reason)
     * @throws IOException  the connection broke; this client is unusable afterwards
     */
    public <R> R request(ApAction action, String route, Object body, Class<R> responseType)
            throws ApException, IOException {
        ApRequest request = new ApRequest(action, route);
        ApJson.writeBody(request, body);
        ApResponse response = exchange(request);

        if (!response.isSuccess()) {
            throw new ApException(response.statusCode(), errorMessage(response));
        }
        try {
            return ApJson.readBody(response, responseType);
        } catch (JsonParseException e) {
            throw new ApProtocolException("Response body doesn't match " + responseType.getSimpleName());
        }
    }

    /**
     * Lowest level: raw request in, raw response out, no JSON involved.
     * Use it when you need custom headers.
     */
    public synchronized ApResponse exchange(ApRequest request) throws IOException {
        connection.send(request);
        ApResponse response = connection.reader().readResponse();
        if (response == null) {
            throw new IOException("Server closed the connection");
        }
        return response;
    }

    /**
     * Starts the listener and asks the server to connect to it.
     * Returns once the server has connected; throws if it couldn't (e.g. a firewall).
     */
    public void registerEvents(ApEventListener listener) throws ApException, IOException {
        listener.start();
        ApRequest request = new ApRequest(ApAction.SEND, ApProtocol.ROUTE_EVENT_REGISTER);
        request.headers().set(ApProtocol.HEADER_EVENT_PORT, listener.port());
        request.headers().set(ApProtocol.HEADER_EVENT_SECRET, listener.secret());

        ApResponse response = exchange(request);
        if (!response.isSuccess()) {
            throw new ApException(response.statusCode(), errorMessage(response));
        }
    }

    private static String errorMessage(ApResponse response) {
        try {
            ApErrorBody error = ApJson.readBody(response, ApErrorBody.class);
            if (error != null && error.message() != null) {
                return error.message();
            }
        } catch (JsonParseException ignored) {
            // fall back to the status name
        }
        return response.statusName();
    }

    public boolean isClosed() {
        return connection.isClosed();
    }

    @Override
    public void close() {
        connection.close();
    }
}
