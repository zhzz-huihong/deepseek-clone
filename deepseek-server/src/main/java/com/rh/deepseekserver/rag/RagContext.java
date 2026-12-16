package com.rh.deepseekserver.rag;

import java.util.List;

public record RagContext(
        String contextText,
        List<RagSource> sources
) {
    public RagContext {
        contextText = contextText == null ? "" : contextText;
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    public static RagContext empty() {
        return new RagContext("", List.of());
    }

    public boolean hasSources() {
        return !sources.isEmpty();
    }

    public List<RagCitation> citations() {
        return sources.stream()
                .map(RagCitation::from)
                .toList();
    }
}
