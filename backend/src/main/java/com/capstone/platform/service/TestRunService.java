package com.capstone.platform.service;

import com.capstone.platform.dto.testrun.CreateTestRunRequest;
import com.capstone.platform.dto.testrun.TestRunResponse;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.exception.ResourceNotFoundException;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.PipelineRunAggregator;
import com.capstone.platform.runner.TestRunQueue;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * TestRun service — queue, list and cancel test runs. Execution happens asynchronously in
 * {@link com.capstone.platform.runner.TestRunWorker}.
 */
@Service
public class TestRunService {

    private final TestRunRepository testRunRepository;
    private final TestCaseRepository testCaseRepository;
    private final TestRunQueue testRunQueue;
    private final PipelineRunAggregator pipelineRunAggregator;

    public TestRunService(TestRunRepository testRunRepository,
                          TestCaseRepository testCaseRepository,
                          TestRunQueue testRunQueue,
                          PipelineRunAggregator pipelineRunAggregator) {
        this.testRunRepository = testRunRepository;
        this.testCaseRepository = testCaseRepository;
        this.testRunQueue = testRunQueue;
        this.pipelineRunAggregator = pipelineRunAggregator;
    }

    public TestRunResponse createTestRun(String testCaseId, CreateTestRunRequest request) {
        if (!testCaseRepository.existsById(testCaseId)) {
            throw new ResourceNotFoundException("TestCase", testCaseId);
        }

        TestRun testRun = TestRun.builder()
                .testCaseId(testCaseId)
                .appVersionId(request.appVersionId())
                .pipelineRunId(request.pipelineRunId())
                .status("QUEUED")
                .queuedAt(Instant.now())
                .environment(request.environment())
                .build();

        testRun = testRunRepository.save(testRun);
        pipelineRunAggregator.refresh(testRun.getPipelineRunId());
        return toResponse(testRun);
    }

    /** Cancels a run that has not started yet. Running runs cannot be cancelled. */
    public TestRunResponse cancelTestRun(String testRunId) {
        TestRun existing = testRunRepository.findById(testRunId)
                .orElseThrow(() -> new ResourceNotFoundException("TestRun", testRunId));
        TestRun cancelled = testRunQueue.cancel(testRunId)
                .orElseThrow(() -> new ApiException("Only QUEUED test runs can be cancelled; this run is "
                        + testRunRepository.findById(testRunId).map(TestRun::getStatus).orElse(existing.getStatus()),
                        HttpStatus.CONFLICT));
        pipelineRunAggregator.refresh(cancelled.getPipelineRunId());
        return toResponse(cancelled);
    }

    public List<TestRunResponse> getTestRunsByTestCase(String testCaseId) {
        return testRunRepository.findByTestCaseId(testCaseId).stream()
                .map(this::toResponse)
                .toList();
    }

    public TestRunResponse getTestRun(String testRunId) {
        TestRun testRun = testRunRepository.findById(testRunId)
                .orElseThrow(() -> new ResourceNotFoundException("TestRun", testRunId));
        return toResponse(testRun);
    }

    private TestRunResponse toResponse(TestRun tr) {
        return new TestRunResponse(
                tr.getId(),
                tr.getTestCaseId(),
                tr.getAppVersionId(),
                tr.getPipelineRunId(),
                tr.getStatus(),
                tr.getQueuedAt(),
                tr.getStartedAt(),
                tr.getCompletedAt(),
                tr.getDurationMs(),
                tr.getErrorMessage(),
                tr.getErrorType(),
                tr.getArtifactRefs(),
                tr.getExecutedBy(),
                tr.getEnvironment(),
                tr.getStepResults(),
                tr.getHealed(),
                tr.getHealingProposalIds(),
                tr.getVerifiesProposalIds()
        );
    }
}
