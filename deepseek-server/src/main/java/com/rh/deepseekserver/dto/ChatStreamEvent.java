package com.rh.deepseekserver.dto;

import com.rh.deepseekserver.rag.RagCitation;

import java.util.List;
import java.util.Map;

public record ChatStreamEvent(String name, Object data) {

    public static ChatStreamEvent message(String content) {
        return new ChatStreamEvent("message", content);
    }

    public static ChatStreamEvent sources(List<RagCitation> citations) {
        return new ChatStreamEvent(
                "sources",
                Map.of("sources", List.copyOf(citations))
        );
    }
}
