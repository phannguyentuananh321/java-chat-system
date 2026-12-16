package edu.hcmus.chat.user.service;

/**
 * Failure of an LLM request, classified so the UI can show a friendly
 * message per cause. Messages here are user-facing text only: they never
 * embed the API key, chat content, or the raw API response body.
 */
public final class LlmException extends RuntimeException {

    public enum Kind {
        NOT_CONFIGURED,
        UNAVAILABLE,
        INVALID_INPUT,
        UNAUTHORIZED,
        RATE_LIMITED,
        MODEL_UNAVAILABLE,
        SERVER_ERROR,
        TIMEOUT,
        NETWORK,
        INVALID_RESPONSE,
        CANCELLED
    }

    private final Kind kind;

    public LlmException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
