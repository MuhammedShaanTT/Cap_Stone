package com.capstone.platform.service;

import com.capstone.platform.model.HealingMemory;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.HealingMemoryRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.runner.healing.agent.AgentFix;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the platform learns from reviews. Every Accept, Reject and Redo is stored with the
 * failure it was about; the healing agent gets the most similar ones as examples and is refused
 * any fix that was rejected before. This is retrieval-based learning: it needs no GPU and works
 * the same for Gemini and the local Gemma. {@link #exportJsonl} turns the history into a
 * fine-tuning dataset for later.
 */
@Service
public class HealingMemoryService {

    private static final Logger log = LoggerFactory.getLogger(HealingMemoryService.class);
    private static final Set<String> STOP = Set.of("id", "com", "android", "widget", "the", "a", "an", "to", "of",
            "on", "and", "is", "in", "org", "app", "view", "text", "accessibilityid");

    private final HealingMemoryRepository memory;
    private final AppVersionRepository appVersions;
    private final TestCaseRepository testCases;
    private final ObjectMapper mapper = new ObjectMapper();

    public HealingMemoryService(HealingMemoryRepository memory, AppVersionRepository appVersions,
                                TestCaseRepository testCases) {
        this.memory = memory;
        this.appVersions = appVersions;
        this.testCases = testCases;
    }

    /** Records a decision. Never throws: learning must not break the review itself. */
    public void record(HealingProposal p, String fixKind, String fix, String source, String provider,
                       String decision, String feedback, String userId) {
        try {
            TestCase tc = p.getTestCaseId() == null ? null : testCases.findById(p.getTestCaseId()).orElse(null);
            TestCase.TestStep step = tc == null ? null : tc.getSteps().stream()
                    .filter(s -> s.getOrder() == p.getStepOrder()).findFirst().orElse(null);
            memory.save(HealingMemory.builder()
                    .projectId(p.getProjectId())
                    .packageName(packageName(p))
                    .proposalId(p.getId())
                    .testCaseName(tc != null ? tc.getName() : null)
                    .stepOrder(p.getStepOrder())
                    .action(p.getAction())
                    .stepDescription(step != null ? step.getDescription() : null)
                    .errorType("FAILURE".equals(p.getKind()) ? p.getErrorType() : "LOCATOR_NOT_FOUND")
                    .oldTarget(p.getOldLocator())
                    .fixKind(fixKind)
                    .fix(fix)
                    .source(source)
                    .provider(provider)
                    .decision(decision)
                    .feedback(blank(feedback) ? null : feedback.trim())
                    .decidedBy(userId)
                    .decidedAt(Instant.now())
                    .build());
        } catch (RuntimeException e) {
            log.warn("Could not record healing decision for proposal {}: {}", p.getId(), e.getMessage());
        }
    }

    public String packageName(HealingProposal p) {
        return p.getAppVersionId() == null ? null
                : appVersions.findById(p.getAppVersionId()).map(v -> v.getPackageName()).orElse(null);
    }

    /** Past decisions for the same app (else project), most similar to the query first. */
    public List<HealingMemory> similar(String projectId, String packageName, String query, String oldTarget, int limit) {
        List<HealingMemory> pool = packageName != null
                ? memory.findTop300ByPackageNameOrderByDecidedAtDesc(packageName)
                : List.of();
        if (pool.isEmpty() && projectId != null) {
            pool = memory.findTop300ByProjectIdOrderByDecidedAtDesc(projectId);
        }
        Set<String> q = tokens(query + " " + (oldTarget == null ? "" : oldTarget));
        record Scored(HealingMemory m, double score) {}
        List<Scored> scored = new ArrayList<>();
        for (HealingMemory m : pool) {
            Set<String> t = tokens(String.join(" ", nz(m.getOldTarget()), nz(m.getFix()), nz(m.getStepDescription()),
                    nz(m.getAction()), nz(m.getErrorType()), nz(m.getFeedback()), nz(m.getTestCaseName())));
            double score = jaccard(q, t);
            if (oldTarget != null && oldTarget.equalsIgnoreCase(m.getOldTarget())) score += 0.5;
            if (score > 0.05) scored.add(new Scored(m, score));
        }
        return scored.stream().sorted(Comparator.comparingDouble(Scored::score).reversed()).limit(limit)
                .map(Scored::m).toList();
    }

    /** Keys ({@link AgentFix#key}) of fixes a person turned down for this target in this app. */
    public Set<String> rejectedFixes(String projectId, String packageName, String oldTarget) {
        Set<String> out = new HashSet<>();
        List<HealingMemory> pool = packageName != null
                ? memory.findTop300ByPackageNameOrderByDecidedAtDesc(packageName)
                : memory.findTop300ByProjectIdOrderByDecidedAtDesc(projectId);
        for (HealingMemory m : pool) {
            if (("REJECTED".equals(m.getDecision()) || "REDO".equals(m.getDecision())) && m.getFix() != null
                    && oldTarget != null && oldTarget.equalsIgnoreCase(m.getOldTarget())) {
                out.add(AgentFix.key(m.getFixKind(), m.getOldTarget(), m.getFix()));
            }
        }
        return out;
    }

    /** One line per decision, as the agent sees it. */
    public static String describe(HealingMemory m) {
        String verdict = switch (nz(m.getDecision())) {
            case "ACCEPTED" -> "ACCEPTED";
            case "REJECTED" -> "REJECTED";
            case "REDO" -> "asked to REDO";
            default -> m.getDecision();
        };
        return String.format(Locale.ROOT, "%s %s failed (%s)%s: fix %s was %s by the reviewer%s",
                nz(m.getAction()), m.getOldTarget() == null ? "" : m.getOldTarget(), nz(m.getErrorType()),
                blank(m.getStepDescription()) ? "" : " [" + m.getStepDescription() + "]",
                m.getFix(), verdict, blank(m.getFeedback()) ? "" : ", saying \"" + m.getFeedback() + "\"");
    }

    public List<HealingMemory> forProject(String projectId) {
        return memory.findByProjectIdOrderByDecidedAtDesc(projectId);
    }

    /**
     * The history as JSON lines in chat format: accepted fixes as training examples, rejected ones
     * marked so a trainer can use them as negatives (e.g. for DPO) or drop them.
     */
    public String exportJsonl(String projectId) {
        List<HealingMemory> all = projectId == null ? memory.findAllByOrderByDecidedAtDesc() : forProject(projectId);
        StringBuilder sb = new StringBuilder();
        for (HealingMemory m : all) {
            Map<String, Object> row = new LinkedHashMap<>();
            String user = String.format(Locale.ROOT, "App %s, test '%s', step %d %s %s%s failed with %s. Propose one fix.",
                    nz(m.getPackageName()), nz(m.getTestCaseName()), m.getStepOrder(), nz(m.getAction()),
                    nz(m.getOldTarget()), blank(m.getStepDescription()) ? "" : " (" + m.getStepDescription() + ")",
                    nz(m.getErrorType()));
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("kind", m.getFixKind() == null ? null : m.getFixKind().toLowerCase(Locale.ROOT));
            answer.put("fix", m.getFix());
            row.put("messages", List.of(
                    Map.of("role", "user", "content", user),
                    Map.of("role", "assistant", "content", toJson(answer))));
            row.put("label", "ACCEPTED".equals(m.getDecision()) ? "good" : "bad");
            row.put("decision", m.getDecision());
            if (m.getFeedback() != null) row.put("feedback", m.getFeedback());
            row.put("source", m.getSource());
            sb.append(toJson(row)).append('\n');
        }
        return sb.toString();
    }

    private String toJson(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }

    static Set<String> tokens(String s) {
        Set<String> out = new HashSet<>();
        if (s == null) return out;
        String split = s.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        for (String w : split.split("[^a-z0-9]+")) {
            if (w.length() > 1 && !STOP.contains(w)) out.add(w);
        }
        return out;
    }

    static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        long inter = a.stream().filter(b::contains).count();
        return (double) inter / (a.size() + b.size() - inter);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
