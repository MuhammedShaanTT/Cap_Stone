package com.capstone.platform.runner.healing.agent;

import com.capstone.platform.ai.LlmException;
import com.capstone.platform.ai.LlmProvider;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** A model that answers from a script; "!error" makes it fail like an unreachable server. */
public class ScriptedProvider implements LlmProvider {

    private final String id;
    private final Deque<String> replies;
    public final List<String> prompts = new ArrayList<>();

    public ScriptedProvider(String id, String... replies) {
        this.id = id;
        this.replies = new ArrayDeque<>(List.of(replies));
    }

    public synchronized void add(String... more) {
        replies.addAll(List.of(more));
    }

    @Override public String id() { return id; }
    @Override public String label() { return id; }
    @Override public String model() { return id + "-model"; }
    @Override public boolean isConfigured() { return true; }
    @Override public String notConfiguredReason() { return null; }

    @Override
    public synchronized String complete(String system, String prompt, boolean json) {
        prompts.add(prompt);
        String next = replies.isEmpty() ? "!error" : replies.poll();
        if (next.equals("!error")) {
            throw new LlmException(id + " is offline");
        }
        return next;
    }

    @Override
    public ProviderStatus status() {
        return new ProviderStatus(id, id, model(), true, true, "Ready");
    }
}
