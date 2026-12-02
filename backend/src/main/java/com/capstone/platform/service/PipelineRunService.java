package com.capstone.platform.service;

import com.capstone.platform.dto.pipelinerun.CreatePipelineRunRequest;
import com.capstone.platform.dto.pipelinerun.PipelineRunResponse;
import com.capstone.platform.dto.testrun.CreateTestRunRequest;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.exception.ResourceNotFoundException;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.PipelineRun;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.PipelineRunRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.TestCaseRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * PipelineRun service — create and list pipeline runs under a project.
 *
 * <p>Creating a pipeline run queues one test run per selected test case against one app version.
 * The runner picks them up, and {@link com.capstone.platform.runner.PipelineRunAggregator} moves
 * the pipeline from PENDING to RUNNING to SUCCEEDED/FAILED as their results come in.
 */
@Service
public class PipelineRunService {

    private final PipelineRunRepository pipelineRunRepository;
    private final ProjectRepository projectRepository;
    private final AppVersionRepository appVersionRepository;
    private final TestCaseRepository testCaseRepository;
    private final TestRunService testRunService;

    public PipelineRunService(PipelineRunRepository pipelineRunRepository,
                              ProjectRepository projectRepository,
                              AppVersionRepository appVersionRepository,
                              TestCaseRepository testCaseRepository,
                              TestRunService testRunService) {
        this.pipelineRunRepository = pipelineRunRepository;
        this.projectRepository = projectRepository;
        this.appVersionRepository = appVersionRepository;
        this.testCaseRepository = testCaseRepository;
        this.testRunService = testRunService;
    }

    public PipelineRunResponse createPipelineRun(String projectId, CreatePipelineRunRequest request) {
        if (!projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException("Project", projectId);
        }

        // Resolve everything before saving, so a bad request leaves no empty pipeline behind.
        AppVersion version = resolveAppVersion(projectId, request.appVersionId());
        List<TestCase> testCases = resolveTestCases(projectId, request);

        PipelineRun pipelineRun = PipelineRun.builder()
                .projectId(projectId)
                .commitSha(request.commitSha())
                .branch(request.branch())
                .triggerType(request.triggerType() != null ? request.triggerType() : "MANUAL")
                .appVersionId(version.getId())
                .status("PENDING")
                .startedAt(Instant.now())
                .build();
        pipelineRun = pipelineRunRepository.save(pipelineRun);

        String environment = "pipeline:" + (request.branch() != null ? request.branch() : "main");
        for (TestCase testCase : testCases) {
            testRunService.createTestRun(testCase.getId(),
                    new CreateTestRunRequest(version.getId(), pipelineRun.getId(), null, environment));
        }

        return getPipelineRun(pipelineRun.getId());
    }

    private AppVersion resolveAppVersion(String projectId, String appVersionId) {
        if (appVersionId == null || appVersionId.isBlank()) {
            return appVersionRepository.findFirstByProjectIdOrderByCreatedAtDesc(projectId)
                    .orElseThrow(() -> new ApiException(
                            "This project has no app versions yet. Upload an APK before starting a pipeline run.",
                            HttpStatus.BAD_REQUEST));
        }
        AppVersion version = appVersionRepository.findById(appVersionId)
                .orElseThrow(() -> new ResourceNotFoundException("AppVersion", appVersionId));
        if (!projectId.equals(version.getProjectId())) {
            throw new ApiException("App version " + appVersionId + " does not belong to this project",
                    HttpStatus.BAD_REQUEST);
        }
        return version;
    }

    /**
     * Explicit ids win. Otherwise the project's APPROVED test cases run; while nothing has been
     * approved yet, every non-archived case runs so a fresh project can still be exercised.
     */
    private List<TestCase> resolveTestCases(String projectId, CreatePipelineRunRequest request) {
        List<TestCase> selected;
        if (request.testCaseIds() != null && !request.testCaseIds().isEmpty()) {
            List<String> ids = List.copyOf(new LinkedHashSet<>(request.testCaseIds()));
            Map<String, TestCase> found = testCaseRepository.findAllById(ids).stream()
                    .collect(Collectors.toMap(TestCase::getId, Function.identity()));
            for (String id : ids) {
                TestCase tc = found.get(id);
                if (tc == null) {
                    throw new ResourceNotFoundException("TestCase", id);
                }
                if (!projectId.equals(tc.getProjectId())) {
                    throw new ApiException("Test case " + id + " does not belong to this project",
                            HttpStatus.BAD_REQUEST);
                }
            }
            selected = ids.stream().map(found::get).toList();
        } else {
            List<TestCase> all = testCaseRepository.findByProjectId(projectId).stream()
                    .filter(tc -> !"ARCHIVED".equals(tc.getStatus()))
                    .filter(tc -> request.category() == null || request.category().isBlank()
                            || request.category().equalsIgnoreCase(tc.getCategory()))
                    .toList();
            List<TestCase> approved = all.stream().filter(tc -> "APPROVED".equals(tc.getStatus())).toList();
            selected = approved.isEmpty() ? all : approved;
        }
        if (selected.isEmpty()) {
            throw new ApiException("No test cases to run. Add or generate test cases before starting a pipeline run.",
                    HttpStatus.BAD_REQUEST);
        }
        return selected;
    }

    public List<PipelineRunResponse> getPipelineRunsByProject(String projectId) {
        return pipelineRunRepository.findByProjectId(projectId).stream()
                .map(this::toResponse)
                .toList();
    }

    public PipelineRunResponse getPipelineRun(String pipelineRunId) {
        PipelineRun pr = pipelineRunRepository.findById(pipelineRunId)
                .orElseThrow(() -> new ResourceNotFoundException("PipelineRun", pipelineRunId));
        return toResponse(pr);
    }

    private PipelineRunResponse toResponse(PipelineRun pr) {
        return new PipelineRunResponse(
                pr.getId(),
                pr.getProjectId(),
                pr.getCommitSha(),
                pr.getBranch(),
                pr.getTriggerType(),
                pr.getAppVersionId(),
                pr.getStatus(),
                pr.getTestRunCount(),
                pr.getTestPassCount(),
                pr.getScanCount(),
                pr.getCriticalFindings(),
                pr.getStartedAt(),
                pr.getCompletedAt(),
                pr.getDurationMs()
        );
    }
}
