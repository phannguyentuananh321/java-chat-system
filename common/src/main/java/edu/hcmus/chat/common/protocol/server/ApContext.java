package edu.hcmus.chat.common.protocol.server;

import edu.hcmus.chat.common.protocol.frame.ApRequest;

/**
 * What a handler gets besides the body: the raw request (for headers)
 * and the session of the connection it came from.
 */
public record ApContext(ApRequest request, ApSession session) {

    /**
     * Shortcut for request().headers().get(name). Null when missing.
     */
    public String header(String name) {
        return request.headers().get(name);
    }
}
