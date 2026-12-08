package edu.hcmus.chat.common.protocol;

/**
 * Fixed names of AP-Protocol: the version tag, the headers the protocol itself
 * understands, and the one route the protocol defines (event registration).
 * Every other route belongs to the application's contract, not to this kit.
 */
public final class ApProtocol {

    /** Start of every start line, e.g. "AP-1.0 GET /friends". */
    public static final String VERSION = "AP-1.0";

    /** Size of the body in bytes. Missing or 0 means no body. */
    public static final String HEADER_BODY_LENGTH = "Body-Length";

    /** Sent with the register request: the port the client listens on for events. */
    public static final String HEADER_EVENT_PORT = "Event-Port";

    /** Sent with the register request, and repeated on every event frame. */
    public static final String HEADER_EVENT_SECRET = "Event-Secret";

    /** The client asks the server to connect back to its event listener. */
    public static final String ROUTE_EVENT_REGISTER = "/events/register";

    // Limits so a broken or hostile peer can't make us read forever
    public static final int MAX_LINE_BYTES = 8 * 1024;
    public static final int MAX_HEADER_COUNT = 64;
    public static final int MAX_BODY_BYTES = 16 * 1024 * 1024;

    private ApProtocol() {
        // constants only
    }
}
