package edu.hcmus.chat.common.protocol.frame;

import java.nio.charset.StandardCharsets;

/**
 * What every AP frame has besides its start line: headers and a body.
 * The body is raw bytes at this level; turning it into objects is the JSON layer's job.
 */
public abstract class ApFrame {

    private static final byte[] NO_BODY = new byte[0];

    private final ApHeaders headers = new ApHeaders();
    private byte[] body = NO_BODY;

    /**
     * The first line of the frame, without the version and without "\r\n".
     * e.g. "GET /friends", "200-OK", "EVENT message.new".
     */
    public abstract String startLineContent();

    public ApHeaders headers() {
        return headers;
    }

    public byte[] body() {
        return body;
    }

    public boolean hasBody() {
        return body.length > 0;
    }

    /**
     * Body-Length is filled in by the writer from the real byte count,
     * so callers never set it by hand.
     */
    public ApFrame body(byte[] body) {
        this.body = body == null ? NO_BODY : body;
        return this;
    }

    public ApFrame bodyText(String text) {
        return body(text == null ? null : text.getBytes(StandardCharsets.UTF_8));
    }

    public String bodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public ApFrame header(String name, String value) {
        headers.set(name, value);
        return this;
    }

    @Override
    public String toString() {
        return startLineContent() + "\n" + headers + (hasBody() ? "\n" + bodyText() : "");
    }
}
