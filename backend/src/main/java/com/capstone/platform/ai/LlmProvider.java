package com.capstone.platform.ai;

/**
 * One language model the platform can ask: Gemini in the cloud, or a local model such as Gemma
 * served by Ollama. Implementations are thread-safe and stateless between calls.
 */
public interface LlmProvider {

    /** Short id used in settings and API calls: {@code gemini} or {@code gemma}. */
    String id();

    /** Name shown to people, e.g. "Gemini" or "Gemma (local)". */
    String label();

    /** Model the provider sends requests to, e.g. {@code gemini-2.5-flash} or {@code gemma4:12b}. */
    String model();

    /** True when the provider has what it needs to try a call (an API key, or local use turned on). */
    boolean isConfigured();

    /** Why the provider is not configured, for the status page; null when it is. */
    String notConfiguredReason();

    /**
     * Sends one request and returns the model's text.
     *
     * @param system instructions for the model
     * @param prompt the request
     * @param json   ask the model for a single JSON object
     * @throws LlmException when the call fails or the answer is empty
     */
    String complete(String system, String prompt, boolean json);

    /** Cheap reachability check for the status page (does not generate text). */
    ProviderStatus status();

    record ProviderStatus(String id, String label, String model, boolean configured, boolean reachable,
                          String detail) {}
}
