package com.capstone.platform.runner.device;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Checks whether an Appium server answers at a URL. Returns its version ("" if it does not say),
 * or empty when nothing is listening.
 */
@FunctionalInterface
public interface AppiumProbe {

    Optional<String> version(String serverUrl);

    static AppiumProbe http() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        ObjectMapper mapper = new ObjectMapper();
        return serverUrl -> {
            try {
                String base = serverUrl.endsWith("/") ? serverUrl.substring(0, serverUrl.length() - 1) : serverUrl;
                HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/status"))
                        .timeout(Duration.ofSeconds(3)).GET().build();
                HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() / 100 != 2) {
                    return Optional.empty();
                }
                JsonNode version = mapper.readTree(res.body()).path("value").path("build").path("version");
                return Optional.of(version.isTextual() ? version.asText() : "");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } catch (Exception e) {
                return Optional.empty();
            }
        };
    }
}
