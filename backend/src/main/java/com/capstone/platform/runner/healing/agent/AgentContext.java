package com.capstone.platform.runner.healing.agent;

import com.capstone.platform.model.HealingProposal.RepairCandidate;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.runner.healing.UiHierarchy;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Everything the agent knows about one failure.
 *
 * @param kind                LOCATOR or FAILURE (see HealingProposal.kind)
 * @param steps               the test case's steps as they are now
 * @param stepOrder           the step that failed
 * @param sameTargetSteps     other steps that use the same broken target (a LOCATOR fix changes them too)
 * @param screen              the screen at the moment of failure (may be empty when none was saved)
 * @param candidates          what the deterministic ranker found and tried (LOCATOR kind)
 * @param pastDecisions       the most similar reviewed repairs, one line each
 * @param recall              searches past decisions for the recall_decisions tool
 * @param rejectedFixes       {@link AgentFix#key} of fixes a person rejected for this step
 * @param previousAttempts    earlier attempts on this failure and what the person said, one line each
 * @param feedback            the person's Redo note for this attempt, or null
 */
public record AgentContext(
        String kind,
        String packageName,
        String testName,
        List<TestStep> steps,
        int stepOrder,
        List<Integer> sameTargetSteps,
        String oldTarget,
        String errorType,
        String errorMessage,
        UiHierarchy screen,
        List<RepairCandidate> candidates,
        List<String> pastDecisions,
        Function<String, List<String>> recall,
        Set<String> rejectedFixes,
        List<String> previousAttempts,
        String feedback
) {
    public TestStep step(int order) {
        return steps.stream().filter(s -> s.getOrder() == order).findFirst().orElse(null);
    }

    public TestStep failingStep() {
        return step(stepOrder);
    }
}
