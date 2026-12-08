package com.capstone.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * One reviewed repair: what broke, what was suggested and what the person decided. The healing
 * agent is shown the most similar of these as examples ("learning" by retrieval), and refuses to
 * suggest a fix that was rejected before. Exportable as a fine-tuning dataset.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "healing_memory")
public class HealingMemory {

    @Id
    private String id;

    @Indexed
    private String projectId;

    @Indexed
    private String packageName;

    private String proposalId;
    private String testCaseName;
    private int stepOrder;
    private String action;
    private String stepDescription;
    private String errorType;         // LOCATOR_NOT_FOUND, ASSERTION_FAILED, TIMEOUT, CRASH
    private String oldTarget;

    private String fixKind;           // LOCATOR, VALUE, WAIT, APP_BUG
    private String fix;               // e.g. id=com.app:id/btn_start, value 'Player 1 Wins!', wait 3000 ms
    private String source;            // RANKER or AGENT
    private String provider;          // gemini / gemma for AGENT

    private String decision;          // ACCEPTED, REJECTED, REDO
    private String feedback;          // the person's reason or Redo note

    private String decidedBy;
    private Instant decidedAt;
}
