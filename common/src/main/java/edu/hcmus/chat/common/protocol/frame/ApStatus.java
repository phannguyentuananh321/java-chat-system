package edu.hcmus.chat.common.protocol.frame;

/**
 * Status codes used by AP-Protocol. The numbers are HTTP's, so their meaning is
 * already familiar; the name goes after the dash in "AP-1.0 404-NotFound".
 * The reason for an error goes in the response body, not in the name.
 */
public enum ApStatus {
    OK(200, "OK"),
    BAD_REQUEST(400, "BadRequest"),
    UNAUTHORIZED(401, "Unauthorized"),
    FORBIDDEN(403, "Forbidden"),
    NOT_FOUND(404, "NotFound"),
    CONFLICT(409, "Conflict"),
    INTERNAL_ERROR(500, "InternalError"),
    // Used when the server can't open the connection back to a client's event listener
    BAD_GATEWAY(502, "BadGateway");

    private final int code;
    private final String text;

    ApStatus(int code, String text) {
        this.code = code;
        this.text = text;
    }

    public int code() {
        return code;
    }

    public String text() {
        return text;
    }

    public boolean isSuccess() {
        return code >= 200 && code < 300;
    }

    /**
     * Returns null for a code this enum doesn't list (the response still works).
     */
    public static ApStatus fromCode(int code) {
        for (ApStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return null;
    }
}
