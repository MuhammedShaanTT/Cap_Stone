package com.capstone.platform.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Language model settings ({@code app.llm.*}). Gemini's key and model stay under {@code app.gemini.*}.
 */
@ConfigurationProperties(prefix = "app.llm")
public class LlmProperties {

    /** Providers to try, in order, when the caller does not ask for one: ids gemini and gemma. */
    private List<String> order = List.of("gemini", "gemma");

    private Local local = new Local();

    public List<String> getOrder() { return order; }
    public void setOrder(List<String> order) { this.order = order; }
    public Local getLocal() { return local; }
    public void setLocal(Local local) { this.local = local; }

    /** The local model, served by Ollama (or any OpenAI-compatible server such as LM Studio). */
    public static class Local {
        private boolean enabled = true;
        /** {@code ollama} (native /api/chat) or {@code openai} (/v1/chat/completions, e.g. LM Studio). */
        private String api = "ollama";
        private String baseUrl = "http://localhost:11434";
        private String model = "gemma4:12b";
        /** A 12B model on a CPU is slow: allow a few minutes per answer. */
        private int timeoutSeconds = 240;
        /** How long Ollama keeps the model in RAM after answering, so the emulator gets it back. */
        private String keepAlive = "2m";
        /** Gemma 4 can "think" before answering; on a CPU that is much slower, so it is off by default. */
        private boolean think = false;
        private int contextTokens = 8192;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getApi() { return api; }
        public void setApi(String api) { this.api = api; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
        public String getKeepAlive() { return keepAlive; }
        public void setKeepAlive(String keepAlive) { this.keepAlive = keepAlive; }
        public boolean isThink() { return think; }
        public void setThink(boolean think) { this.think = think; }
        public int getContextTokens() { return contextTokens; }
        public void setContextTokens(int contextTokens) { this.contextTokens = contextTokens; }
    }
}
