package com.capstone.platform.service;

import com.capstone.platform.exception.ApiException;
import com.capstone.platform.exception.ResourceNotFoundException;
import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.repository.AppExplorationRepository;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.ArtifactRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Read access to what the explorer saw for an app version: its screens, their elements and
 * screenshots.
 */
@Service
public class AppExplorationService {

    private final AppVersionRepository versions;
    private final AppExplorationRepository explorations;
    private final ArtifactRepository artifacts;

    public AppExplorationService(AppVersionRepository versions, AppExplorationRepository explorations,
                                 ArtifactRepository artifacts) {
        this.versions = versions;
        this.explorations = explorations;
        this.artifacts = artifacts;
    }

    /** The most recent exploration of this version. */
    public AppExploration latest(String projectId, String versionId) {
        AppVersion v = versions.findById(versionId)
                .filter(av -> projectId.equals(av.getProjectId()))
                .orElseThrow(() -> new ResourceNotFoundException("AppVersion", versionId));
        return explorations.findFirstByAppVersionIdOrderByStartedAtDesc(v.getId())
                .orElseThrow(() -> new ResourceNotFoundException("AppExploration", versionId));
    }

    /** PNG of one explored screen, e.g. S1. */
    public byte[] screenshot(String projectId, String versionId, String screenKey) {
        AppExploration exp = latest(projectId, versionId);
        String ref = exp.getScreens().stream()
                .filter(s -> s.getKey().equals(screenKey))
                .map(AppExploration.Screen::getScreenshotRef)
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Screen", screenKey));
        if (ref == null) {
            throw new ResourceNotFoundException("Screenshot", screenKey);
        }
        String uri = artifacts.findById(ref)
                .map(a -> a.getStorageUri())
                .orElseThrow(() -> new ResourceNotFoundException("Screenshot", screenKey));
        try {
            return Files.readAllBytes(Path.of(uri));
        } catch (IOException e) {
            throw new ApiException("Screenshot file is missing: " + e.getMessage(), HttpStatus.NOT_FOUND);
        }
    }
}
