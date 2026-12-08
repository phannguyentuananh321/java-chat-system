package edu.hcmus.chat.common.protocol.frame;

import java.io.IOException;

/**
 * The bytes on the wire are not a valid AP frame (bad start line, missing ':',
 * body too big, ...). The connection can't be trusted after this, so it gets closed.
 */
public class ApProtocolException extends IOException {

    public ApProtocolException(String message) {
        super(message);
    }
}
