package com.capstone.platform.runner;

import com.capstone.platform.model.Artifact;
import com.capstone.platform.repository.ArtifactRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Stores run outputs (logs, screenshots) under
 * {@code <artifacts.base-path>/<projectId>/test-runs/<runId>/} and records an {@link Artifact}.
 */
@Component
public class RunArtifactStore {

    private final ArtifactRepository artifactRepository;
    private final String basePath;

    public RunArtifactStore(ArtifactRepository artifactRepository,
                            @Value("${app.artifacts.base-path:./data/artifacts}") String basePath) {
        this.artifactRepository = artifactRepository;
        this.basePath = basePath;
    }

    /** Returns the new artifact id. */
    public String save(String projectId, String runId, String type, String filename,
                       byte[] content, String mimeType) throws IOException {
        Path dir = Paths.get(basePath, projectId != null ? projectId : "unknown-project", "test-runs", runId);
        Files.createDirectories(dir);
        Path file = dir.resolve(filename);
        Files.write(file, content);
        Artifact artifact = Artifact.builder()
                .projectId(projectId)
                .type(type)
                .storageUri(file.toAbsolutePath().toString())
                .checksum(sha256(content))
                .sizeBytes((long) content.length)
                .mimeType(mimeType)
                .originalFilename(filename)
                .createdAt(Instant.now())
                .build();
        return artifactRepository.save(artifact).getId();
    }

    /** Resolves an APK artifact id to a readable local file path. */
    public Optional<String> resolveLocalPath(String artifactId) {
        if (artifactId == null || artifactId.isBlank()) {
            return Optional.empty();
        }
        return artifactRepository.findById(artifactId)
                .map(Artifact::getStorageUri)
                .filter(uri -> Files.isReadable(Paths.get(uri)));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
