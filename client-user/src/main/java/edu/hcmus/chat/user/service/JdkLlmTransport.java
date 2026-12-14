package edu.hcmus.chat.user.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * {@link LlmTransport} backed by the JDK {@link HttpClient} (Java 17), so the
 * LLM feature needs no new dependency. Performs no logging at all: the
 * request carries the API key and the body carries user content.
 */
public final class JdkLlmTransport implements LlmTransport {

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public Response send(Request request) throws IOException, InterruptedException {
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(request.url()))
                .timeout(request.timeout())
                .header("Authorization", request.authorizationHeader())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request.jsonBody(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> httpResponse =
                client.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Response(httpResponse.statusCode(), httpResponse.body());
    }
}
