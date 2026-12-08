package com.capstone.platform.repository;

import com.capstone.platform.model.HealingAgentAttempt;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface HealingAgentAttemptRepository extends MongoRepository<HealingAgentAttempt, String> {
    List<HealingAgentAttempt> findByProposalIdOrderByNumberAsc(String proposalId);
    List<HealingAgentAttempt> findByProposalIdIn(List<String> proposalIds);
    List<HealingAgentAttempt> findByVerificationRunId(String verificationRunId);
    List<HealingAgentAttempt> findByStatus(String status);
}
