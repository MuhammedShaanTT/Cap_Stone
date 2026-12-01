package com.capstone.platform.service.mobsf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/**
 * Thin client for the MobSF REST API (v1).
 *
 * Flow for a static scan: upload the APK, trigger the scan (synchronous in MobSF),
 * then fetch the JSON report. MobSF caches results by file hash, so re-scanning the
 * same APK is fast.
 */
@Component
public class MobSfClient {

    private static final Logger log = LoggerFactory.getLogger(MobSfClient.class);

    private final String baseUrl;
    private final String apiKey;
    private final Duration scanTimeout;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public MobSfClient(@Value("${app.scanners.mobsf.url:http://localhost:8001}") String baseUrl,
                       @Value("${app.scanners.mobsf.api-key:}") String apiKey,
                       @Value("${app.scanners.mobsf.scan-timeout-seconds:600}") long scanTimeoutSeconds) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.scanTimeout = Duration.ofSeconds(scanTimeoutSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * Uploads the APK, runs the static scan and returns the full JSON report.
     */
    public JsonNode scanApk(Path apkPath) {
        if (!isConfigured()) {
            throw new MobSfException("MobSF API key is not configured (set MOBSF_API_KEY)");
        }
        if (!Files.isRegularFile(apkPath)) {
            throw new MobSfException("APK file not found at " + apkPath);
        }

        String hash = upload(apkPath);
        log.info("Uploaded {} to MobSF (hash {}), starting static scan", apkPath.getFileName(), hash);
        postForm("/api/v1/scan", "hash=" + encode(hash) + "&re_scan=0", scanTimeout);
        log.info("MobSF static scan finished for hash {}", hash);
        return postForm("/api/v1/report_json", "hash=" + encode(hash), Duration.ofSeconds(120));
    }

    private String upload(Path apkPath) {
        String boundary = "----maqp" + UUID.randomUUID().toString().replace("-", "");
        String filename = apkPath.getFileName().toString().replace("\"", "");
        try {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(Files.readAllBytes(apkPath));
            body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/api/v1/upload"))
                    .header("Authorization", apiKey)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                    .timeout(Duration.ofSeconds(300))
                    .build();

            JsonNode result = send(request, "/api/v1/upload");
            String hash = result.path("hash").asText("");
            if (hash.isBlank()) {
                throw new MobSfException("MobSF upload response did not include a file hash");
            }
            return hash;
        } catch (IOException e) {
            throw new MobSfException("Could not read APK for upload: " + e.getMessage(), e);
        }
    }

    private JsonNode postForm(String path, String form, Duration timeout) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .header("Authorization", apiKey)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .timeout(timeout)
                .build();
        return send(request, path);
    }

    private JsonNode send(HttpRequest request, String path) {
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new MobSfException("MobSF is unreachable at " + baseUrl + " (" + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? ": " + e.getMessage() : "") + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MobSfException("Interrupted while waiting for MobSF", e);
        }

        if (response.statusCode() != 200) {
            String body = response.body() == null ? "" : response.body();
            throw new MobSfException("MobSF " + path + " returned HTTP " + response.statusCode() + ": "
                    + body.substring(0, Math.min(300, body.length())));
        }
        try {
            JsonNode json = objectMapper.readTree(response.body());
            if (json.has("error")) {
                throw new MobSfException("MobSF " + path + " error: " + json.path("error").asText());
            }
            return json;
        } catch (IOException e) {
            throw new MobSfException("MobSF " + path + " returned invalid JSON", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public static class MobSfException extends RuntimeException {
        public MobSfException(String message) {
            super(message);
        }

        public MobSfException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
