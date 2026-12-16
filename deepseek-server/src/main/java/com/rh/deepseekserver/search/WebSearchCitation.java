package com.rh.deepseekserver.search;

public record WebSearchCitation(
        String citation,
        String title,
        String url,
        String snippet,
        String source
) {
}
