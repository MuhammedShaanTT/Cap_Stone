package com.capstone.platform.service.mobsf;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the client against a stub MobSF HTTP server. */
class MobSfClientTest {

    private HttpServer server;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private volatile String uploadBody;
    private volatile int scanStatus = 200;

    @TempDir
    Path tmp;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
            calls.add(path + " auth=" + auth + " body=" + (path.endsWith("upload") ? "<multipart>" : body));

            int status = 200;
            String response;
            if (!"test-key".equals(auth)) {
                status = 401;
                response = "{\"error\":\"You are unauthorized to make this request.\"}";
            } else if (path.endsWith("/upload")) {
                uploadBody = body;
                response = "{\"hash\":\"abc123\",\"file_name\":\"app.apk\",\"scan_type\":\"apk\"}";
            } else if (path.endsWith("/scan")) {
                status = scanStatus;
                response = status == 200 ? "{\"package_name\":\"x\"}" : "boom";
            } else if (path.endsWith("/report_json")) {
                response = "{\"package_name\":\"com.example.app\",\"version\":\"v4.0.7\"}";
            } else {
                status = 404;
                response = "{}";
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    private Path apk() throws IOException {
        Path apk = tmp.resolve("app.apk");
        Files.write(apk, new byte[]{'P', 'K', 3, 4, 42});
        return apk;
    }

    @Test
    void uploadsScansThenFetchesReport() throws IOException {
        MobSfClient client = new MobSfClient(url(), "test-key", 30);

        JsonNode report = client.scanApk(apk());

        assertEquals("com.example.app", report.path("package_name").asText());
        assertEquals(3, calls.size());
        assertTrue(calls.get(0).startsWith("/api/v1/upload auth=test-key"));
        assertEquals("/api/v1/scan auth=test-key body=hash=abc123&re_scan=0", calls.get(1));
        assertEquals("/api/v1/report_json auth=test-key body=hash=abc123", calls.get(2));
        assertTrue(uploadBody.contains("filename=\"app.apk\""));
        assertTrue(uploadBody.contains("PK"));
    }

    @Test
    void surfacesScanErrors() throws IOException {
        scanStatus = 500;
        MobSfClient client = new MobSfClient(url(), "test-key", 30);
        MobSfClient.MobSfException e = assertThrows(MobSfClient.MobSfException.class, () -> client.scanApk(apk()));
        assertTrue(e.getMessage().contains("HTTP 500"), e.getMessage());
    }

    @Test
    void surfacesBadApiKey() throws IOException {
        MobSfClient client = new MobSfClient(url(), "wrong", 30);
        MobSfClient.MobSfException e = assertThrows(MobSfClient.MobSfException.class, () -> client.scanApk(apk()));
        assertTrue(e.getMessage().contains("401"), e.getMessage());
    }

    @Test
    void refusesWithoutApiKeyOrWhenUnreachable() throws IOException {
        Path apk = apk();
        assertThrows(MobSfClient.MobSfException.class, () -> new MobSfClient(url(), "", 30).scanApk(apk));

        server.stop(0);
        MobSfClient.MobSfException e = assertThrows(MobSfClient.MobSfException.class,
                () -> new MobSfClient(url(), "test-key", 30).scanApk(apk));
        assertTrue(e.getMessage().contains("unreachable"), e.getMessage());
    }
}
