package com.capstone.platform.runner;

import com.capstone.platform.model.TestRun;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * MongoDB-backed queue over the {@code test_runs} collection.
 *
 * <p>Every state change is a single conditional update, so several backend instances (or a
 * cancel request racing a worker) can never both act on the same run.
 */
@Component
public class TestRunQueue {

    private final MongoTemplate mongo;

    public TestRunQueue(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /** Atomically moves the oldest QUEUED run to RUNNING for this worker. */
    public Optional<TestRun> claimNext(String workerId) {
        Query query = Query.query(Criteria.where("status").is("QUEUED"))
                .with(Sort.by(Sort.Order.asc("queuedAt"), Sort.Order.asc("_id")))
                .limit(1);
        Update update = new Update()
                .set("status", "RUNNING")
                .set("startedAt", Instant.now())
                .set("executedBy", workerId);
        return Optional.ofNullable(mongo.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), TestRun.class));
    }

    /**
     * Writes the final state of a run, but only if this worker still owns it. Returns false when
     * the run was reaped or changed elsewhere meanwhile, in which case nothing is written.
     */
    public boolean complete(TestRun finished, String workerId) {
        Query query = Query.query(Criteria.where("_id").is(finished.getId())
                .and("status").is("RUNNING")
                .and("executedBy").is(workerId));
        Update update = new Update()
                .set("status", finished.getStatus())
                .set("completedAt", finished.getCompletedAt())
                .set("durationMs", finished.getDurationMs())
                .set("errorMessage", finished.getErrorMessage())
                .set("errorType", finished.getErrorType())
                .set("artifactRefs", finished.getArtifactRefs())
                .set("environment", finished.getEnvironment())
                .set("stepResults", finished.getStepResults())
                .set("healed", finished.getHealed())
                .set("healingProposalIds", finished.getHealingProposalIds());
        return mongo.updateFirst(query, update, TestRun.class).getModifiedCount() == 1;
    }

    /** QUEUED → CANCELLED. Returns the updated run, or empty if it was no longer queued. */
    public Optional<TestRun> cancel(String testRunId) {
        Query query = Query.query(Criteria.where("_id").is(testRunId).and("status").is("QUEUED"));
        Update update = new Update()
                .set("status", "CANCELLED")
                .set("completedAt", Instant.now());
        return Optional.ofNullable(mongo.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), TestRun.class));
    }

    /**
     * Marks RUNNING runs that started before {@code cutoff} as ERROR/TIMEOUT. These belong to a
     * worker that died or hung. Returns the runs that were reaped (with their old state).
     */
    public List<TestRun> reapStale(Instant cutoff) {
        Query stale = Query.query(Criteria.where("status").is("RUNNING").and("startedAt").lt(cutoff));
        List<TestRun> found = mongo.find(stale, TestRun.class);
        Instant now = Instant.now();
        return found.stream().filter(run -> {
            Query one = Query.query(Criteria.where("_id").is(run.getId()).and("status").is("RUNNING"));
            Update update = new Update()
                    .set("status", "ERROR")
                    .set("errorType", "TIMEOUT")
                    .set("errorMessage", "Run exceeded the maximum duration or its worker ("
                            + run.getExecutedBy() + ") stopped responding")
                    .set("completedAt", now);
            return mongo.updateFirst(one, update, TestRun.class).getModifiedCount() == 1;
        }).toList();
    }
}
