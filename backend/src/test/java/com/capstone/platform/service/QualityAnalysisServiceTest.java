package com.capstone.platform.service;

import com.capstone.platform.dto.quality.QualityAnalysisResponse;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.model.*;
import com.capstone.platform.repository.*;
import com.capstone.platform.service.mobsf.MobSfClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class QualityAnalysisServiceTest {

    private final ProjectRepository projectRepository = mock(ProjectRepository.class);
    private final AppVersionRepository appVersionRepository = mock(AppVersionRepository.class);
    private final SecurityScanRepository securityScanRepository = mock(SecurityScanRepository.class);
    private final SecurityFindingRepository securityFindingRepository = mock(SecurityFindingRepository.class);
    private final FailureAnalysisRepository failureAnalysisRepository = mock(FailureAnalysisRepository.class);
    private final HealingProposalRepository healingProposalRepository = mock(HealingProposalRepository.class);
    private final ReleaseAssessmentRepository releaseAssessmentRepository = mock(ReleaseAssessmentRepository.class);
    private final TestRunRepository testRunRepository = mock(TestRunRepository.class);
    private final TestCaseRepository testCaseRepository = mock(TestCaseRepository.class);
    private final GeminiAiService geminiAiService = mock(GeminiAiService.class);
    private final MobSfClient mobSfClient = mock(MobSfClient.class);
    private final ArtifactRepository artifactRepository = mock(ArtifactRepository.class);

    @TempDir
    Path tmp;

    private QualityAnalysisService service;
    private AppVersion version;
    private JsonNode report;

    @BeforeEach
    void setUp() throws Exception {
        service = new QualityAnalysisService(projectRepository, appVersionRepository, securityScanRepository,
                securityFindingRepository, failureAnalysisRepository, healingProposalRepository,
                releaseAssessmentRepository, testRunRepository, testCaseRepository, geminiAiService,
                mobSfClient, artifactRepository, tmp.toString(), 2);

        try (InputStream in = getClass().getResourceAsStream("/mobsf/sample-report.json")) {
            report = new ObjectMapper().readTree(in);
        }

        Path apk = tmp.resolve("app.apk");
        Files.write(apk, new byte[]{1, 2, 3});

        version = AppVersion.builder().id("v1").projectId("p1").version("1.0").artifactRef("art-apk").build();
        when(projectRepository.existsById("p1")).thenReturn(true);
        when(appVersionRepository.findByProjectId("p1")).thenReturn(List.of(
                AppVersion.builder().id("v0").projectId("p1").version("0.9").build(), // no APK
                version));
        when(appVersionRepository.findById("v1")).thenReturn(Optional.of(version));
        when(artifactRepository.findById("art-apk")).thenReturn(Optional.of(
                Artifact.builder().id("art-apk").storageUri(apk.toString()).build()));

        when(securityScanRepository.save(any())).thenAnswer(inv -> {
            SecurityScan s = inv.getArgument(0);
            if (s.getId() == null) s.setId("scan-1");
            return s;
        });
        when(securityFindingRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(artifactRepository.save(any())).thenAnswer(inv -> {
            Artifact a = inv.getArgument(0);
            a.setId("art-report");
            return a;
        });
        when(appVersionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testRunRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(failureAnalysisRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(healingProposalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(releaseAssessmentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void usesRealMobSfFindingsInsteadOfHardcodedOnes() {
        when(mobSfClient.scanApk(any())).thenReturn(report);

        QualityAnalysisResponse response = service.runAutomatedAnalysis("p1", null);

        verify(mobSfClient).scanApk(tmp.resolve("app.apk"));
        assertEquals("v1", response.appVersionId(), "should pick the version that has an APK");
        assertEquals(9, response.securityFindings().size());
        assertEquals("CRITICAL", response.securityFindings().get(0).severity(), "worst findings first");
        assertTrue(response.securityFindings().stream().noneMatch(f -> f.ruleId().startsWith("SEC-CWE-")),
                "the old hardcoded rule ids must be gone");

        // 1 critical => release is held
        assertEquals("HOLD", response.recommendation());
        assertTrue(response.aiQualitySummary().contains("1 critical"));
        assertFalse(response.aiPowered());
        verify(geminiAiService, never()).generateRemediation(any(), any(), any(), any());
        verify(geminiAiService, never()).generateQualitySummary(anyInt(), anyInt(), anyInt(), anyBoolean(), anyBoolean());

        // scan saved as completed with real counts and the raw report kept
        SecurityScan last = lastSavedScan();
        assertEquals("COMPLETED", last.getStatus());
        assertEquals("MOBSF", last.getScanner());
        assertEquals("v4.0.7", last.getScannerVersion());
        assertEquals(9, last.getFindingsCount());
        assertEquals(1, last.getCriticalCount());
        assertEquals(3, last.getHighCount());
        assertEquals("art-report", last.getReportRef());
        assertEquals("21", version.getVersionCode());
    }

    @Test
    void geminiOnlyWritesFixSuggestionsForTopFindings() {
        when(mobSfClient.scanApk(any())).thenReturn(report);
        when(geminiAiService.isAvailable()).thenReturn(true);
        when(geminiAiService.generateRemediation(any(), any(), any(), any())).thenReturn("Do the fix.");

        QualityAnalysisResponse response = service.runAutomatedAnalysis("p1", "v1");

        // max-remediations = 2 in this test
        verify(geminiAiService, times(2)).generateRemediation(any(), any(), any(), any());
        verify(geminiAiService, never()).generateQualitySummary(anyInt(), anyInt(), anyInt(), anyBoolean(), anyBoolean());
        assertTrue(response.aiPowered());
        assertTrue(response.securityFindings().get(0).remediation().startsWith("✨ [Gemini AI Recommendation]"));
        assertFalse(response.securityFindings().get(8).remediation().contains("Gemini"));
        assertEquals(9, response.securityFindings().size(), "Gemini never adds findings");
    }

    @Test
    void failsClearlyWhenNoApkUploaded() {
        when(appVersionRepository.findByProjectId("p1")).thenReturn(List.of(
                AppVersion.builder().id("v0").projectId("p1").version("0.9").build()));

        ApiException e = assertThrows(ApiException.class, () -> service.runAutomatedAnalysis("p1", null));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        verifyNoInteractions(mobSfClient);
    }

    @Test
    void marksScanFailedWhenMobSfIsDown() {
        when(mobSfClient.scanApk(any())).thenThrow(new MobSfClient.MobSfException("MobSF is unreachable"));

        ApiException e = assertThrows(ApiException.class, () -> service.runAutomatedAnalysis("p1", "v1"));
        assertEquals(HttpStatus.BAD_GATEWAY, e.getStatus());
        assertEquals("FAILED", lastSavedScan().getStatus());
        verify(securityFindingRepository, never()).saveAll(anyList());
    }

    private SecurityScan lastSavedScan() {
        var captor = org.mockito.ArgumentCaptor.forClass(SecurityScan.class);
        verify(securityScanRepository, atLeastOnce()).save(captor.capture());
        List<SecurityScan> all = captor.getAllValues();
        return all.get(all.size() - 1);
    }
}
