package edu.hcmus.chat.user.service;

/**
 * Configuration for the optional Groq LLM assistant (rubric 11.8).
 *
 * <p>The API key is read only from the {@code GROQ_API_KEY} environment
 * variable (same env-only rule as SMTP credentials): it is never stored in
 * the repository, never written to a config file, and never logged. The
 * model and base URL can be overridden with {@code GROQ_MODEL} /
 * {@code GROQ_BASE_URL} so a retired model needs an environment change,
 * not a code change.</p>
 */
public final class LlmConfig {

    /**
     * Developer-plan production model. (The previously chosen
     * {@code llama-3.3-70b-versatile} is now listed by Groq as an
     * Enterprise-only model and returns HTTP 404 for standard API keys.)
     */
    public static final String DEFAULT_MODEL = "openai/gpt-oss-20b";
    public static final String DEFAULT_BASE_URL = "https://api.groq.com/openai/v1";
    public static final int DEFAULT_TIMEOUT_SECONDS = 15;

    /** Maximum number of recent messages sent when suggesting a reply. */
    public static final int MAX_CONTEXT_MESSAGES = 10;
    /** Per-message truncation applied before anything is sent to the API. */
    public static final int MAX_MESSAGE_CHARS = 500;
    /** Upper bound for the whole conversation context sent in one request. */
    public static final int MAX_CONTEXT_CHARS = 4000;
    /** Drafts longer than this are rejected before any API call. */
    public static final int MAX_DRAFT_CHARS = 2000;
    /** A suggestion longer than this makes the whole response invalid. */
    public static final int MAX_SUGGESTION_CHARS = 500;
    /** A rewritten draft longer than this is rejected as invalid output. */
    public static final int MAX_REWRITE_CHARS = 4000;

    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final int timeoutSeconds;

    public LlmConfig(String apiKey, String model, String baseUrl, int timeoutSeconds) {
        this.apiKey = normalizeBlankToNull(apiKey);
        this.model = firstNonBlank(model, DEFAULT_MODEL);
        this.baseUrl = stripTrailingSlash(firstNonBlank(baseUrl, DEFAULT_BASE_URL));
        this.timeoutSeconds = timeoutSeconds > 0 ? timeoutSeconds : DEFAULT_TIMEOUT_SECONDS;
    }

    /** Reads the process environment; the only production entry point. */
    public static LlmConfig fromEnvironment() {
        return new LlmConfig(
                System.getenv("GROQ_API_KEY"),
                System.getenv("GROQ_MODEL"),
                System.getenv("GROQ_BASE_URL"),
                DEFAULT_TIMEOUT_SECONDS);
    }

    /** True only when an API key is present; the AI UI disables itself otherwise. */
    public boolean isConfigured() {
        return apiKey != null;
    }

    /** The configured key, or {@code null} when unconfigured. Never log this value. */
    public String apiKey() {
        return apiKey;
    }

    public String model() {
        return model;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public int timeoutSeconds() {
        return timeoutSeconds;
    }

    public String chatCompletionsUrl() {
        return baseUrl + "/chat/completions";
    }

    private static String normalizeBlankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String stripTrailingSlash(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
