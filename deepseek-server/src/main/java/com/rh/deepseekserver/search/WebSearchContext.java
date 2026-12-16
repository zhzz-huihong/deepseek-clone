package com.rh.deepseekserver.search;

import java.util.List;

public record WebSearchContext(
        String contextText,
        List<WebSearchCitation> citations
) {
    public WebSearchContext {
        contextText = contextText == null ? "" : contextText;
        citations = citations == null ? List.of() : List.copyOf(citations);
    }

    public static WebSearchContext empty() {
        return new WebSearchContext("", List.of());
    }

    public boolean hasSources() {
        return !citations.isEmpty();
    }
}
