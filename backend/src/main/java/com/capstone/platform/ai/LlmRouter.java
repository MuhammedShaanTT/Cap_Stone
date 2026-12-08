package com.capstone.platform.ai;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Picks which model to ask. The default order is {@code app.llm.order} (Gemini first, then the
 * local Gemma); a caller can put one provider first, and the others stay behind it as fallbacks.
 */
@Component
@EnableConfigurationProperties(LlmProperties.class)
public class LlmRouter {

    private final Map<String, LlmProvider> providers = new LinkedHashMap<>();
    private final LlmProperties properties;

    public LlmRouter(List<LlmProvider> all, LlmProperties properties) {
        this.properties = properties;
        for (LlmProvider p : all) {
            providers.put(p.id(), p);
        }
    }

    public LlmProvider get(String id) {
        return id == null ? null : providers.get(id.toLowerCase(Locale.ROOT));
    }

    /** Configured providers, {@code preferred} first when given, then the configured order, then any others. */
    public List<LlmProvider> order(String preferred) {
        List<LlmProvider> out = new ArrayList<>();
        LlmProvider first = get(preferred);
        if (first != null && first.isConfigured()) {
            out.add(first);
        }
        for (String id : properties.getOrder()) {
            LlmProvider p = get(id);
            if (p != null && p.isConfigured() && !out.contains(p)) out.add(p);
        }
        for (LlmProvider p : providers.values()) {
            if (p.isConfigured() && !out.contains(p)) out.add(p);
        }
        return out;
    }

    /** The configured provider after {@code id} in the default order (used to get a second opinion on Redo). */
    public String other(String id) {
        return order(null).stream().map(LlmProvider::id).filter(x -> !x.equals(id)).findFirst().orElse(id);
    }

    public List<LlmProvider.ProviderStatus> statuses() {
        return order(null).isEmpty() && providers.isEmpty() ? List.of()
                : providers.values().stream().map(LlmProvider::status).toList();
    }

    public List<String> defaultOrder() {
        return order(null).stream().map(LlmProvider::id).toList();
    }
}
