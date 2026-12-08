package edu.hcmus.chat.common.protocol;

import edu.hcmus.chat.common.protocol.frame.ApStatus;

/**
 * A request failed with a known status and a reason.
 *
 * Server side: a handler throws it, and the dispatcher turns it into an error
 * response (the status in the start line, the message in the body).
 * Client side: ApClient throws it when the response is not a success.
 */
public class ApException extends Exception {

    private final int statusCode;

    public ApException(ApStatus status, String message) {
        this(status.code(), message);
    }

    public ApException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }

    /**
     * Null when the code is not one of the ApStatus values.
     */
    public ApStatus status() {
        return ApStatus.fromCode(statusCode);
    }

    public static ApException badRequest(String message) {
        return new ApException(ApStatus.BAD_REQUEST, message);
    }

    public static ApException unauthorized(String message) {
        return new ApException(ApStatus.UNAUTHORIZED, message);
    }

    public static ApException forbidden(String message) {
        return new ApException(ApStatus.FORBIDDEN, message);
    }

    public static ApException notFound(String message) {
        return new ApException(ApStatus.NOT_FOUND, message);
    }

    public static ApException conflict(String message) {
        return new ApException(ApStatus.CONFLICT, message);
    }
}
