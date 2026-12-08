package com.capstone.platform.runner.healing.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** AI healing agent settings ({@code app.agent.*}). */
@ConfigurationProperties(prefix = "app.agent")
public class AgentProperties {

    /** Turn the AI healing agent on or off. */
    private boolean enabled = true;

    /** Start the agent by itself on every new healing proposal (auto suggestions). */
    private boolean autoRun = true;

    /** Also open a proposal for runs that fail with wrong text, a timeout or a crash. */
    private boolean failureCases = true;

    /** Model calls per attempt before the agent gives up. */
    private int maxTurns = 6;

    /** Check each fix with a clean re-run before asking a person. */
    private boolean verify = true;

    /** Past decisions shown to the model as examples. */
    private int examples = 5;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isAutoRun() { return autoRun; }
    public void setAutoRun(boolean autoRun) { this.autoRun = autoRun; }
    public boolean isFailureCases() { return failureCases; }
    public void setFailureCases(boolean failureCases) { this.failureCases = failureCases; }
    public int getMaxTurns() { return maxTurns; }
    public void setMaxTurns(int maxTurns) { this.maxTurns = maxTurns; }
    public boolean isVerify() { return verify; }
    public void setVerify(boolean verify) { this.verify = verify; }
    public int getExamples() { return examples; }
    public void setExamples(int examples) { this.examples = examples; }
}
