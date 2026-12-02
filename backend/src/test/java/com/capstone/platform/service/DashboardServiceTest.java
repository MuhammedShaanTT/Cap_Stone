package com.capstone.platform.service;

import com.capstone.platform.dto.dashboard.DashboardResponse;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardServiceTest {

    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final AppVersionRepository versions = mock(AppVersionRepository.class);
    private final TestCaseRepository testCases = mock(TestCaseRepository.class);
    private final TestRunRepository testRuns = mock(TestRunRepository.class);
    private final PipelineRunRepository pipelines = mock(PipelineRunRepository.class);
    private final SecurityScanRepository scans = mock(SecurityScanRepository.class);

    private static TestCase testCase(String id, String status) {
        TestCase tc = TestCase.builder().id(id).projectId("p1").name(id).build();
        tc.setStatus(status);
        return tc;
    }

    @Test
    void testCaseCountLeavesOutArchivedTestsButRunsStillCount() {
        when(projects.existsById("p1")).thenReturn(true);
        // "Test again" archived the first set of generated tests and wrote a new one.
        when(testCases.findByProjectId("p1")).thenReturn(List.of(
                testCase("new-1", "APPROVED"), testCase("new-2", "APPROVED"), testCase("draft", "CANDIDATE"),
                testCase("old-1", "ARCHIVED"), testCase("old-2", "ARCHIVED")));
        when(testRuns.findByTestCaseId(anyString())).thenReturn(List.of());
        when(testRuns.findByTestCaseId("old-1")).thenReturn(List.of(
                TestRun.builder().id("r1").status("PASSED").build(),
                TestRun.builder().id("r2").status("FAILED").build()));
        when(testRuns.findByTestCaseId("new-1")).thenReturn(List.of(
                TestRun.builder().id("r3").status("PASSED").build()));

        DashboardResponse dashboard = new DashboardService(projects, versions, testCases, testRuns, pipelines, scans)
                .getDashboard("p1");

        assertEquals(3, dashboard.testCaseCount(), "archived test cases are not counted");
        assertEquals(3, dashboard.totalTestCases());
        assertEquals(3, dashboard.testRunCount(), "runs of archived test cases still happened");
        assertEquals(2, dashboard.testRunPassedCount());
        assertEquals(1, dashboard.testRunFailedCount());
    }
}
