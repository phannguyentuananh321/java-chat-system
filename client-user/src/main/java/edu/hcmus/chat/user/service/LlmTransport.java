package edu.hcmus.chat.user.service;

import java.io.IOException;
import java.time.Duration;

/**
 * Seam between {@link GroqLlmService} and the HTTP layer so unit tests can
 * fake Groq responses without touching the network (or spending API quota).
 * Implementations must never log the request (it carries the API key in the
 * Authorization header) or the response body.
 */
public interface LlmTransport {

    record Request(String url, String authorizationHeader, String jsonBody, Duration timeout) {
    }

    record Response(int statusCode, String body) {
    }

    Response send(Request request) throws IOException, InterruptedException;
}
