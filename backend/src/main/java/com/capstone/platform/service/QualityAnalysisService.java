package com.capstone.platform.service;

import com.capstone.platform.dto.quality.QualityAnalysisResponse;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.exception.ResourceNotFoundException;
import com.capstone.platform.model.*;
import com.capstone.platform.repository.*;
import com.capstone.platform.service.mobsf.MobSfClient;
import com.capstone.platform.service.mobsf.MobSfReportParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Core engine for automated defect detection (real MobSF static scan of the uploaded APK), the latest
 * real test results and self-healing proposal for the version (produced by the test runner), release risk assessment,
 * and Gemini 2.5 AI intelligent remediation.
 */
@Service
public class QualityAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(QualityAnalysisService.class);

    private final ProjectRepository projectRepository;
    private final AppVersionRepository appVersionRepository;
    private final SecurityScanRepository securityScanRepository;
    private final SecurityFindingRepository securityFindingRepository;
    private final FailureAnalysisRepository failureAnalysisRepository;
    private final HealingProposalRepository healingProposalRepository;
    private final ReleaseAssessmentRepository releaseAssessmentRepository;
    private final TestRunRepository testRunRepository;
    private final TestCaseRepository testCaseRepository;
    private final GeminiAiService geminiAiService;
    private final MobSfClient mobSfClient;
    private final ArtifactRepository artifactRepository;
    private final String artifactBasePath;
    private final int maxAiRemediations;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public QualityAnalysisService(ProjectRepository projectRepository,
                                  AppVersionRepository appVersionRepository,
                                  SecurityScanRepository securityScanRepository,
                                  SecurityFindingRepository securityFindingRepository,
                                  FailureAnalysisRepository failureAnalysisRepository,
                                  HealingProposalRepository healingProposalRepository,
                                  ReleaseAssessmentRepository releaseAssessmentRepository,
                                  TestRunRepository testRunRepository,
                                  TestCaseRepository testCaseRepository,
                                  GeminiAiService geminiAiService,
                                  MobSfClient mobSfClient,
                                  ArtifactRepository artifactRepository,
                                  @Value("${app.artifacts.base-path:./data/artifacts}") String artifactBasePath,
                                  @Value("${app.gemini.max-remediations:8}") int maxAiRemediations) {
        this.projectRepository = projectRepository;
        this.appVersionRepository = appVersionRepository;
        this.securityScanRepository = securityScanRepository;
        this.securityFindingRepository = securityFindingRepository;
        this.failureAnalysisRepository = failureAnalysisRepository;
        this.healingProposalRepository = healingProposalRepository;
        this.releaseAssessmentRepository = releaseAssessmentRepository;
        this.testRunRepository = testRunRepository;
        this.testCaseRepository = testCaseRepository;
        this.geminiAiService = geminiAiService;
        this.mobSfClient = mobSfClient;
        this.artifactRepository = artifactRepository;
        this.artifactBasePath = artifactBasePath;
        this.maxAiRemediations = maxAiRemediations;
    }

    public QualityAnalysisResponse runAutomatedAnalysis(String projectId, String appVersionId) {
        if (!projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException("Project", projectId);
        }

        AppVersion appVersion = resolveAppVersion(projectId, appVersionId);
        String versionId = appVersion.getId();
        Path apkPath = resolveApkPath(appVersion);

        log.info("Running automated defect & quality analysis for project {} and version {}", projectId, versionId);

        // 1. Real MobSF static scan of the uploaded APK
        Instant startedAt = Instant.now();
        SecurityScan scan = securityScanRepository.save(SecurityScan.builder()
                .projectId(projectId)
                .appVersionId(versionId)
                .scanner("MOBSF")
                .profile("STATIC")
                .status("RUNNING")
                .startedAt(startedAt)
                .createdAt(startedAt)
                .build());

        JsonNode report;
        try {
            report = mobSfClient.scanApk(apkPath);
        } catch (MobSfClient.MobSfException e) {
            Instant failedAt = Instant.now();
            scan.setStatus("FAILED");
            scan.setCompletedAt(failedAt);
            scan.setDurationMs(Duration.between(startedAt, failedAt).toMillis());
            securityScanRepository.save(scan);
            log.warn("MobSF scan failed for version {}: {}", versionId, e.getMessage());
            throw new ApiException("MobSF static scan failed: " + e.getMessage(), HttpStatus.BAD_GATEWAY);
        }

        // 2. Normalize MobSF findings, worst first
        List<SecurityFinding> findings = new ArrayList<>(MobSfReportParser.parse(report, scan.getId()));
        findings.sort(Comparator.comparingInt(f -> severityRank(f.getSeverity())));

        // Gemini is used only to suggest fixes for the most severe real findings
        boolean aiPowered = false;
        if (geminiAiService.isAvailable()) {
            int budget = maxAiRemediations;
            for (SecurityFinding f : findings) {
                if (budget <= 0 || severityRank(f.getSeverity()) > severityRank("MEDIUM")) {
                    break;
                }
                budget--;
                String aiRem = geminiAiService.generateRemediation(
                        f.getCweId() != null ? f.getCweId() : "N/A",
                        f.getTitle(), f.getDescription(),
                        f.getLocation() != null ? f.getLocation() : "unknown");
                if (aiRem != null && !aiRem.isBlank()) {
                    f.setRemediation("✨ [Gemini AI Recommendation] " + aiRem);
                    aiPowered = true;
                }
            }
        }

        findings = securityFindingRepository.saveAll(findings);

        int criticalCount = countSeverity(findings, "CRITICAL");
        int highCount = countSeverity(findings, "HIGH");
        int mediumCount = countSeverity(findings, "MEDIUM");

        Instant completedAt = Instant.now();
        MobSfReportParser.AppInfo appInfo = MobSfReportParser.appInfo(report);
        scan.setStatus("COMPLETED");
        scan.setScannerVersion(appInfo.scannerVersion());
        scan.setReportRef(storeRawReport(projectId, versionId, report));
        scan.setFindingsCount(findings.size());
        scan.setCriticalCount(criticalCount);
        scan.setHighCount(highCount);
        scan.setCompletedAt(completedAt);
        scan.setDurationMs(Duration.between(startedAt, completedAt).toMillis());
        scan = securityScanRepository.save(scan);

        // Record what MobSF learned about the APK itself
        if (appInfo.packageName() != null) appVersion.setPackageName(appInfo.packageName());
        if (appInfo.versionCode() != null) appVersion.setVersionCode(appInfo.versionCode());
        appVersionRepository.save(appVersion);

        // 3. Test results and self-healing for this version, from real runs by the test runner
        TestOutcome tests = latestTestOutcome(versionId);
        HealingProposal proposal = healingProposalRepository.findByAppVersionIdOrderByCreatedAtDesc(versionId)
                .stream().findFirst().orElse(null);
        FailureAnalysis analysis = proposal != null && proposal.getAnalysisId() != null
                ? failureAnalysisRepository.findById(proposal.getAnalysisId()).orElse(null)
                : null;

        // 4. Release Risk Assessment, computed from the real scan counts
        double criticalValue = criticalCount > 0 ? 1.0 : 0.0;
        double highValue = Math.min(1.0, highCount / 3.0);
        double testFailureValue = tests.total() == 0 ? 0.0 : (double) tests.failing() / tests.total();
        double riskScore = Math.round((0.40 * criticalValue + 0.30 * highValue + 0.30 * testFailureValue) * 100) / 100.0;
        String riskLevel = riskScore >= 0.5 ? "HIGH" : riskScore >= 0.3 ? "MEDIUM" : "LOW";
        String recommendation = (criticalCount > 0 || "HIGH".equals(riskLevel)) ? "HOLD" : "RELEASE";

        ReleaseAssessment assessment = ReleaseAssessment.builder()
                .riskScore(riskScore)
                .riskLevel(riskLevel)
                .recommendation(recommendation)
                .policyVersion("v1.2-mobsf-static-test-runs")
                .factors(List.of(
                        ReleaseAssessment.RiskFactor.builder()
                                .name("CRITICAL_VULNERABILITY")
                                .weight(0.40)
                                .value(criticalValue)
                                .description(criticalCount + " critical finding(s) from the MobSF static scan.")
                                .build(),
                        ReleaseAssessment.RiskFactor.builder()
                                .name("HIGH_SECURITY_RISK")
                                .weight(0.30)
                                .value(highValue)
                                .description(highCount + " high severity finding(s) from the MobSF static scan.")
                                .build(),
                        ReleaseAssessment.RiskFactor.builder()
                                .name("UNRESOLVED_TEST_FAILURE")
                                .weight(0.30)
                                .value(testFailureValue)
                                .description(tests.total() == 0
                                        ? "No test runs have finished for this version yet."
                                        : tests.failing() + " of " + tests.total()
                                        + " test case(s) failing on their latest run.")
                                .build()
                ))
                .createdAt(Instant.now())
                .build();
        releaseAssessmentRepository.save(assessment);

        String aiSummary = String.format(
                "MobSF static scan of %s found %d finding(s): %d critical, %d high, %d medium. "
                        + "Release gate is %s (risk %d%%).",
                appVersion.getPackageName() != null ? appVersion.getPackageName() : "the uploaded APK",
                findings.size(), criticalCount, highCount, mediumCount,
                recommendation, Math.round(riskScore * 100));

        // Convert to DTO
        List<QualityAnalysisResponse.FindingSummary> findingSummaries = findings.stream()
                .map(f -> new QualityAnalysisResponse.FindingSummary(
                        f.getId(), f.getRuleId(), f.getTitle(), f.getSeverity(),
                        f.getCweId(), f.getLocation(), f.getDescription(), f.getRemediation()))
                .toList();

        QualityAnalysisResponse.FailureSummary failureSummary = analysis == null || analysis.getHypotheses().isEmpty()
                ? null
                : new QualityAnalysisResponse.FailureSummary(
                        analysis.getId(),
                        analysis.getTestRunId(),
                        analysis.getCategory(),
                        analysis.getHypotheses().get(0).getDescription(),
                        analysis.getModelId(),
                        analysis.getHypotheses().get(0).getConfidence());

        QualityAnalysisResponse.HealingSummary healingSummary = proposal == null
                ? null
                : new QualityAnalysisResponse.HealingSummary(
                        proposal.getId(),
                        proposal.getOldLocator(),
                        proposal.getHealedLocator() != null ? proposal.getHealedLocator()
                                : proposal.getCandidates().isEmpty() ? null : proposal.getCandidates().get(0).getNewLocator(),
                        proposal.getConfidence(),
                        proposal.getStatus(),
                        proposal.getPatchDiff());

        return new QualityAnalysisResponse(
                projectId,
                versionId,
                scan.getId(),
                analysis != null ? analysis.getId() : null,
                proposal != null ? proposal.getId() : null,
                assessment.getRiskScore(),
                assessment.getRiskLevel(),
                assessment.getRecommendation(),
                findingSummaries,
                failureSummary,
                healingSummary,
                aiSummary,
                aiPowered
        );
    }

    record TestOutcome(int total, int failing) {}

    /** Latest finished run per test case for this version; FAILED and ERROR count as failing. */
    private TestOutcome latestTestOutcome(String versionId) {
        java.util.Map<String, TestRun> latest = new java.util.HashMap<>();
        for (TestRun r : testRunRepository.findByAppVersionId(versionId)) {
            if (r.getCompletedAt() == null || !List.of("PASSED", "FAILED", "ERROR").contains(r.getStatus())
                    || (r.getVerifiesProposalIds() != null && !r.getVerifiesProposalIds().isEmpty())) {
                continue;
            }
            latest.merge(r.getTestCaseId(), r, (a, b) -> a.getCompletedAt().isAfter(b.getCompletedAt()) ? a : b);
        }
        int failing = (int) latest.values().stream().filter(r -> !"PASSED".equals(r.getStatus())).count();
        return new TestOutcome(latest.size(), failing);
    }

    /** Uses the requested version, otherwise the most recent version of the project that has an APK. */
    private AppVersion resolveAppVersion(String projectId, String appVersionId) {
        if (appVersionId != null && !appVersionId.isBlank()) {
            AppVersion v = appVersionRepository.findById(appVersionId)
                    .orElseThrow(() -> new ResourceNotFoundException("AppVersion", appVersionId));
            if (!projectId.equals(v.getProjectId())) {
                throw new ResourceNotFoundException("AppVersion", appVersionId);
            }
            return v;
        }
        return appVersionRepository.findByProjectId(projectId).stream()
                .filter(v -> v.getArtifactRef() != null)
                .max(Comparator.comparing(AppVersion::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElseThrow(() -> new ApiException(
                        "No APK has been uploaded for this project. Upload an APK before running the quality analysis.",
                        HttpStatus.BAD_REQUEST));
    }

    private Path resolveApkPath(AppVersion appVersion) {
        if (appVersion.getArtifactRef() == null) {
            throw new ApiException("App version " + appVersion.getVersion()
                    + " has no uploaded APK. Upload one before running the quality analysis.", HttpStatus.BAD_REQUEST);
        }
        Artifact artifact = artifactRepository.findById(appVersion.getArtifactRef())
                .orElseThrow(() -> new ResourceNotFoundException("Artifact", appVersion.getArtifactRef()));
        Path path = Paths.get(artifact.getStorageUri());
        if (!Files.isRegularFile(path)) {
            throw new ApiException("The APK for version " + appVersion.getVersion()
                    + " is missing from artifact storage. Upload it again.", HttpStatus.BAD_REQUEST);
        }
        return path;
    }

    /** Saves the raw MobSF JSON report next to the APK and returns the artifact id, or null on failure. */
    private String storeRawReport(String projectId, String versionId, JsonNode report) {
        try {
            Path dir = Paths.get(artifactBasePath, projectId, versionId);
            Files.createDirectories(dir);
            Path file = dir.resolve("mobsf-report-" + System.currentTimeMillis() + ".json");
            objectMapper.writeValue(file.toFile(), report);
            Artifact artifact = artifactRepository.save(Artifact.builder()
                    .projectId(projectId)
                    .type("REPORT")
                    .storageUri(file.toAbsolutePath().toString())
                    .sizeBytes(Files.size(file))
                    .mimeType("application/json")
                    .originalFilename(file.getFileName().toString())
                    .createdAt(Instant.now())
                    .build());
            return artifact.getId();
        } catch (IOException e) {
            log.warn("Could not store raw MobSF report: {}", e.getMessage());
            return null;
        }
    }

    private static int severityRank(String severity) {
        return switch (severity == null ? "" : severity) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            default -> 4;
        };
    }

    private static int countSeverity(List<SecurityFinding> findings, String severity) {
        return (int) findings.stream().filter(f -> severity.equals(f.getSeverity())).count();
    }
}
