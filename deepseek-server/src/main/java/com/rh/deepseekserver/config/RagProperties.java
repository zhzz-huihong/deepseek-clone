package com.rh.deepseekserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.rag")
public record RagProperties(
        boolean enabled,
        int defaultTopK,
        int maxTopK,
        int maxContextTokens,
        double minScore
) {
    public RagProperties {
        if (defaultTopK < 1 || maxTopK < defaultTopK || maxTopK > 20) {
            throw new IllegalArgumentException("RAG topK 配置不合法");
        }
        if (maxContextTokens < 100) {
            throw new IllegalArgumentException("RAG 上下文 Token 预算过小");
        }
        if (minScore < 0 || minScore > 1) {
            throw new IllegalArgumentException("RAG minScore 必须在 0~1");
        }
    }
}
