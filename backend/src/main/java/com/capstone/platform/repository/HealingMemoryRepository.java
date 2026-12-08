package com.capstone.platform.repository;

import com.capstone.platform.model.HealingMemory;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface HealingMemoryRepository extends MongoRepository<HealingMemory, String> {
    List<HealingMemory> findTop300ByPackageNameOrderByDecidedAtDesc(String packageName);
    List<HealingMemory> findTop300ByProjectIdOrderByDecidedAtDesc(String projectId);
    List<HealingMemory> findByProjectIdOrderByDecidedAtDesc(String projectId);
    List<HealingMemory> findAllByOrderByDecidedAtDesc();
}
