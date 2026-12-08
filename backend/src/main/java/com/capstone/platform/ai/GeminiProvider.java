package com.capstone.platform.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Google Gemini through the Generative Language API, using the key in {@code GEMINI_API_KEY}. */
@Component
public class GeminiProvider implements LlmProvider {

    static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";

    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final HttpClient http;
    private final ObjectMapper mapper = new ObjectMapper();

    public GeminiProvider(@Value("${app.gemini.api-key:}") String apiKey,
                          @Value("${app.gemini.model:gemini-2.5-flash}") String model,
                          @Value("${app.gemini.base-url:" + BASE + "}") String baseUrl) {
        this.apiKey = apiKey;
        this.model = model;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    }

    @Override public String id() { return "gemini"; }
    @Override public String label() { return "Gemini"; }
    @Override public String model() { return model; }
    @Override public boolean isConfigured() { return apiKey != null && !apiKey.isBlank(); }
    @Override public String notConfiguredReason() { return isConfigured() ? null : "GEMINI_API_KEY is not set"; }

    @Override
    public String complete(String system, String prompt, boolean json) {
        if (!isConfigured()) {
            throw new LlmException(notConfiguredReason());
        }
        Map<String, Object> generation = new LinkedHashMap<>();
        generation.put("temperature", 0.2);
        generation.put("maxOutputTokens", 4096); // 2.5 models spend part of this on thinking
        if (json) {
            generation.put("responseMimeType", "application/json");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", system))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))));
        body.put("generationConfig", generation);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + model + ":generateContent"))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .timeout(Duration.ofSeconds(60))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new LlmException("Gemini returned HTTP " + response.statusCode() + ": " + shorten(response.body()));
            }
            JsonNode parts = mapper.readTree(response.body()).path("candidates").path(0).path("content").path("parts");
            StringBuilder text = new StringBuilder();
            for (JsonNode part : parts) {
                if (!part.path("thought").asBoolean(false)) {
                    text.append(part.path("text").asText(""));
                }
            }
            if (text.toString().isBlank()) {
                throw new LlmException("Gemini returned no text");
            }
            return text.toString().trim();
        } catch (LlmException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("Interrupted while waiting for Gemini", e);
        } catch (Exception e) {
            throw new LlmException("Gemini call failed: " + e.getMessage(), e);
        }
    }

    @Override
    public ProviderStatus status() {
        if (!isConfigured()) {
            return new ProviderStatus(id(), label(), model, false, false, notConfiguredReason());
        }
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + model))
                    .header("x-goog-api-key", apiKey)
                    .timeout(Duration.ofSeconds(10))
                    .GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            boolean ok = response.statusCode() == 200;
            return new ProviderStatus(id(), label(), model, true, ok,
                    ok ? "Ready" : "Gemini returned HTTP " + response.statusCode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ProviderStatus(id(), label(), model, true, false, "Interrupted");
        } catch (Exception e) {
            return new ProviderStatus(id(), label(), model, true, false, "Not reachable: " + e.getMessage());
        }
    }

    static String shorten(String s) {
        if (s == null) return "";
        String flat = s.replaceAll("\\s+", " ").trim();
        return flat.length() > 200 ? flat.substring(0, 200) + "…" : flat;
    }
}
