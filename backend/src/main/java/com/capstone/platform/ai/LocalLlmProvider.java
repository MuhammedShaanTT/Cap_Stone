package com.capstone.platform.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The local model (Gemma 4 by default) on this machine, served by Ollama's native API or by any
 * OpenAI-compatible server such as LM Studio ({@code app.llm.local.api=openai}).
 */
@Component
public class LocalLlmProvider implements LlmProvider {

    private final LlmProperties.Local props;
    private final HttpClient http;
    private final ObjectMapper mapper = new ObjectMapper();
    /** Set once Ollama has said this model does not take the "think" option, so it is not sent again. */
    private volatile boolean thinkUnsupported;

    public LocalLlmProvider(LlmProperties properties) {
        this.props = properties.getLocal();
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override public String id() { return "gemma"; }
    @Override public String label() { return "Gemma (local)"; }
    @Override public String model() { return props.getModel(); }
    @Override public boolean isConfigured() { return props.isEnabled(); }
    @Override public String notConfiguredReason() { return isConfigured() ? null : "Local model is turned off (LOCAL_LLM_ENABLED=false)"; }

    private boolean openAi() {
        return "openai".equals(props.getApi().toLowerCase(Locale.ROOT));
    }

    private String base() {
        String b = props.getBaseUrl();
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    @Override
    public String complete(String system, String prompt, boolean json) {
        if (!isConfigured()) {
            throw new LlmException(notConfiguredReason());
        }
        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", prompt));
        try {
            return openAi() ? callOpenAi(messages, json) : callOllama(messages, json, !thinkUnsupported);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("Interrupted while waiting for " + model(), e);
        } catch (HttpTimeoutException e) {
            throw new LlmException(model() + " did not answer within " + props.getTimeoutSeconds() + " s", e);
        } catch (java.net.ConnectException e) {
            throw new LlmException("Nothing is listening at " + base() + ". Start Ollama (ollama serve) and run: ollama pull "
                    + model(), e);
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException("Local model call failed: " + e.getMessage(), e);
        }
    }

    private String callOllama(List<Map<String, String>> messages, boolean json, boolean sendThink) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model());
        body.put("messages", messages);
        body.put("stream", false);
        if (json) body.put("format", "json");
        if (sendThink) body.put("think", props.isThink());
        body.put("keep_alive", props.getKeepAlive());
        body.put("options", Map.of("temperature", 0.2, "num_ctx", props.getContextTokens()));
        HttpResponse<String> response = post(base() + "/api/chat", body);
        if (response.statusCode() == 400 && sendThink && response.body().toLowerCase(Locale.ROOT).contains("think")) {
            thinkUnsupported = true; // older Ollama or a model without a thinking mode
            return callOllama(messages, json, false);
        }
        if (response.statusCode() == 404) {
            throw new LlmException("Ollama does not have " + model() + ". Run: ollama pull " + model());
        }
        if (response.statusCode() != 200) {
            throw new LlmException("Ollama returned HTTP " + response.statusCode() + ": " + GeminiProvider.shorten(response.body()));
        }
        String text = mapper.readTree(response.body()).path("message").path("content").asText("");
        if (text.isBlank()) {
            throw new LlmException(model() + " returned no text");
        }
        return text.trim();
    }

    private String callOpenAi(List<Map<String, String>> messages, boolean json) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model());
        body.put("messages", messages);
        body.put("temperature", 0.2);
        body.put("stream", false);
        HttpResponse<String> response = post(base() + "/v1/chat/completions", body);
        if (response.statusCode() != 200) {
            throw new LlmException("Local server returned HTTP " + response.statusCode() + ": " + GeminiProvider.shorten(response.body()));
        }
        String text = mapper.readTree(response.body()).path("choices").path(0).path("message").path("content").asText("");
        if (text.isBlank()) {
            throw new LlmException(model() + " returned no text");
        }
        return text.trim();
    }

    private HttpResponse<String> post(String url, Map<String, Object> body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .timeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Override
    public ProviderStatus status() {
        if (!isConfigured()) {
            return new ProviderStatus(id(), label(), model(), false, false, notConfiguredReason());
        }
        String url = base() + (openAi() ? "/v1/models" : "/api/tags");
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder().uri(URI.create(url))
                    .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return new ProviderStatus(id(), label(), model(), true, false, "HTTP " + response.statusCode() + " from " + url);
            }
            JsonNode root = mapper.readTree(response.body());
            JsonNode list = openAi() ? root.path("data") : root.path("models");
            for (JsonNode m : list) {
                String name = openAi() ? m.path("id").asText() : m.path("name").asText();
                if (sameModel(name, model())) {
                    return new ProviderStatus(id(), label(), model(), true, true, "Ready");
                }
            }
            return new ProviderStatus(id(), label(), model(), true, false,
                    "Running, but " + model() + " is not downloaded. Run: ollama pull " + model());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ProviderStatus(id(), label(), model(), true, false, "Interrupted");
        } catch (Exception e) {
            return new ProviderStatus(id(), label(), model(), true, false,
                    "Not running at " + base() + ". Start Ollama and run: ollama pull " + model());
        }
    }

    static boolean sameModel(String listed, String wanted) {
        if (listed == null) return false;
        if (listed.equals(wanted)) return true;
        // "gemma4" and "gemma4:latest" are the same model in Ollama
        return !wanted.contains(":") && listed.equals(wanted + ":latest");
    }
}
