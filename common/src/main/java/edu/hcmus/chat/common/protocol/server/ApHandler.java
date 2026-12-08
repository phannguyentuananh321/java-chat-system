package edu.hcmus.chat.common.protocol.server;

/**
 * A handler is just a function: (context, request body) -> response body.
 *
 * T: the type the JSON body is read into (Void when there is no body).
 * R: what to send back; it becomes the JSON response body (null = empty 200).
 *
 * Throw ApException to answer with an error status and message.
 * Any other exception becomes a 500.
 */
@FunctionalInterface
public interface ApHandler<T, R> {

    R handle(ApContext context, T body) throws Exception;
}
