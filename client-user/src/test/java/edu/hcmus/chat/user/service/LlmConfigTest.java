package edu.hcmus.chat.user.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmConfigTest {

    @Test
    void defaultsApplyWhenModelAndBaseUrlAreBlank() {
        LlmConfig config = new LlmConfig("  key-123  ", null, null, 0);

        assertTrue(config.isConfigured());
        assertEquals("key-123", config.apiKey());
        assertEquals(LlmConfig.DEFAULT_MODEL, config.model());
        assertEquals(LlmConfig.DEFAULT_BASE_URL, config.baseUrl());
        assertEquals("https://api.groq.com/openai/v1/chat/completions", config.chatCompletionsUrl());
        assertEquals(LlmConfig.DEFAULT_TIMEOUT_SECONDS, config.timeoutSeconds());
    }

    @Test
    void blankApiKeyMeansNotConfigured() {
        assertFalse(new LlmConfig(null, null, null, 15).isConfigured());
        assertFalse(new LlmConfig("   ", null, null, 15).isConfigured());
    }

    @Test
    void overridesAreKeptAndTrailingSlashIsRemoved() {
        LlmConfig config = new LlmConfig("key", "some-model", "https://example.test/v1/", 15);

        assertEquals("some-model", config.model());
        assertEquals("https://example.test/v1/chat/completions", config.chatCompletionsUrl());
    }
}
