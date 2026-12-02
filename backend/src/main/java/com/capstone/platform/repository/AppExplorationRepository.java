package com.capstone.platform.repository;

import com.capstone.platform.model.AppExploration;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AppExplorationRepository extends MongoRepository<AppExploration, String> {
    Optional<AppExploration> findFirstByAppVersionIdOrderByStartedAtDesc(String appVersionId);
    Optional<AppExploration> findFirstByAppVersionIdAndStatusOrderByStartedAtDesc(String appVersionId, String status);
}
