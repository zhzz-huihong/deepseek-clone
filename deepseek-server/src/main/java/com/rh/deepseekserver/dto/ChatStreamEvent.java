package com.rh.deepseekserver.dto;

import com.rh.deepseekserver.rag.RagCitation;
import com.rh.deepseekserver.search.WebSearchCitation;

import java.util.List;
import java.util.Map;

public record ChatStreamEvent(String name, Object data) {

    public static ChatStreamEvent message(String content) {
        return new ChatStreamEvent("message", content);
    }

    public static ChatStreamEvent reasoning(String content) {
        return new ChatStreamEvent("reasoning", content);
    }

    public static ChatStreamEvent title(String title) {
        return new ChatStreamEvent("title", title);
    }

    public static ChatStreamEvent sources(List<RagCitation> citations) {
        return new ChatStreamEvent(
                "sources",
                Map.of("sources", List.copyOf(citations))
        );
    }

    public static ChatStreamEvent webSources(List<WebSearchCitation> citations) {
        return new ChatStreamEvent(
                "web_sources",
                Map.of("sources", List.copyOf(citations))
        );
    }
}
