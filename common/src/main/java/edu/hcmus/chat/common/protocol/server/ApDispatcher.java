package edu.hcmus.chat.common.protocol.server;

import com.google.gson.JsonParseException;
import edu.hcmus.chat.common.protocol.ApErrorBody;
import edu.hcmus.chat.common.protocol.ApException;
import edu.hcmus.chat.common.protocol.frame.ApAction;
import edu.hcmus.chat.common.protocol.frame.ApRequest;
import edu.hcmus.chat.common.protocol.frame.ApResponse;
import edu.hcmus.chat.common.protocol.frame.ApStatus;
import edu.hcmus.chat.common.protocol.json.ApJson;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dispatcher layer: "&lt;action&gt; &lt;route&gt;" -> registered handler function.
 *
 * Registering:
 *   dispatcher.get("/friends", (ctx, none) -> friendService.list(userOf(ctx)));
 *   dispatcher.send("/messages", SendMessageBody.class, (ctx, body) -> chatService.send(...));
 *
 * Dispatching reads the JSON body into the handler's type, calls it, and turns
 * whatever happens (result, ApException, bad JSON, crash) into one response.
 */
public class ApDispatcher {

    private final Map<String, Route<?>> routes = new ConcurrentHashMap<>();

    /**
     * Registers a handler. Registering the same action + route twice is a mistake
     * in the app's setup code, so it throws instead of silently replacing.
     */
    public <T> ApDispatcher on(ApAction action, String route, Class<T> bodyType, ApHandler<T, ?> handler) {
        Route<?> old = routes.putIfAbsent(key(action, route), new Route<>(bodyType, handler));
        if (old != null) {
            throw new IllegalStateException("Handler already registered for " + key(action, route));
        }
        return this;
    }

    /** GET route with no request body. */
    public ApDispatcher get(String route, ApHandler<Void, ?> handler) {
        return on(ApAction.GET, route, Void.class, handler);
    }

    /** GET route whose body carries the query (filters, ids...). */
    public <T> ApDispatcher get(String route, Class<T> bodyType, ApHandler<T, ?> handler) {
        return on(ApAction.GET, route, bodyType, handler);
    }

    /** SEND route with no request body. */
    public ApDispatcher send(String route, ApHandler<Void, ?> handler) {
        return on(ApAction.SEND, route, Void.class, handler);
    }

    public <T> ApDispatcher send(String route, Class<T> bodyType, ApHandler<T, ?> handler) {
        return on(ApAction.SEND, route, bodyType, handler);
    }

    public boolean has(ApAction action, String route) {
        return routes.containsKey(key(action, route));
    }

    /**
     * Never throws: every outcome becomes a response.
     */
    public ApResponse dispatch(ApRequest request, ApSession session) {
        Route<?> route = routes.get(key(request.action(), request.route()));
        if (route == null) {
            return error(ApStatus.NOT_FOUND.code(), ApStatus.NOT_FOUND.text(),
                    "No handler for " + key(request.action(), request.route()));
        }
        try {
            Object result = route.call(new ApContext(request, session), request);
            ApResponse response = new ApResponse(ApStatus.OK);
            ApJson.writeBody(response, result);
            return response;
        } catch (ApException e) {
            ApStatus status = e.status();
            return error(e.statusCode(), status == null ? "Error" : status.text(), e.getMessage());
        } catch (JsonParseException e) {
            return error(ApStatus.BAD_REQUEST.code(), ApStatus.BAD_REQUEST.text(), "Body is not valid JSON for this route");
        } catch (Exception e) {
            // A bug in a handler: log it on the server, don't leak details to the client
            System.err.println("Handler failed for " + key(request.action(), request.route()));
            e.printStackTrace();
            return error(ApStatus.INTERNAL_ERROR.code(), ApStatus.INTERNAL_ERROR.text(), "Server error");
        }
    }

    public static ApResponse error(int code, String name, String message) {
        ApResponse response = new ApResponse(code, name);
        ApJson.writeBody(response, new ApErrorBody(message));
        return response;
    }

    private static String key(ApAction action, String route) {
        return action.name() + " " + route;
    }

    /**
     * A handler together with the type its body is read into.
     * Keeping both in one object is what lets the dispatcher call it type-safely.
     */
    private record Route<T>(Class<T> bodyType, ApHandler<T, ?> handler) {

        Object call(ApContext context, ApRequest request) throws Exception {
            T body = ApJson.readBody(request, bodyType);
            return handler.handle(context, body);
        }
    }
}
