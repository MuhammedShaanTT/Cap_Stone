package com.capstone.platform.runner.healing;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Self-healing settings ({@code app.healing.*}).
 */
@ConfigurationProperties(prefix = "app.healing")
public class HealingProperties {

    /** Try to repair steps whose locator matches nothing. */
    private boolean enabled = true;

    /** Candidates below this confidence are ranked and recorded but never tried. */
    private double minConfidence = 0.5;

    /** How many candidates may be tried for one failing step. */
    private int maxAttempts = 3;

    /** How many ranked candidates are kept in the audit record. */
    private int maxCandidates = 5;

    /** How long each candidate trial waits for its element, in seconds. */
    private long candidateTimeoutSeconds = 3;

    /** Queue a clean re-run with the healed locators (healing off) to verify each repair. */
    private boolean verifyRepairs = true;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public double getMinConfidence() { return minConfidence; }
    public void setMinConfidence(double minConfidence) { this.minConfidence = minConfidence; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public int getMaxCandidates() { return maxCandidates; }
    public void setMaxCandidates(int maxCandidates) { this.maxCandidates = maxCandidates; }
    public long getCandidateTimeoutSeconds() { return candidateTimeoutSeconds; }
    public void setCandidateTimeoutSeconds(long candidateTimeoutSeconds) { this.candidateTimeoutSeconds = candidateTimeoutSeconds; }
    public boolean isVerifyRepairs() { return verifyRepairs; }
    public void setVerifyRepairs(boolean verifyRepairs) { this.verifyRepairs = verifyRepairs; }
}
