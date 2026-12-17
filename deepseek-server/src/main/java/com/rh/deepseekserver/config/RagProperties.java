package com.rh.deepseekserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "app.rag")
public record RagProperties(
        boolean enabled,
        int defaultTopK,
        int maxTopK,
        int maxContextTokens,
        double minScore,
        Boolean hybridEnabled,
        Boolean queryRewriteEnabled
) {
    public RagProperties(
            boolean enabled,
            int defaultTopK,
            int maxTopK,
            int maxContextTokens,
            double minScore
    ) {
        this(enabled, defaultTopK, maxTopK, maxContextTokens, minScore, true, true);
    }

    @ConstructorBinding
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
        if (hybridEnabled == null) {
            hybridEnabled = true;
        }
        if (queryRewriteEnabled == null) {
            queryRewriteEnabled = true;
        }
    }

    public boolean isHybridEnabled() {
        return Boolean.TRUE.equals(hybridEnabled);
    }

    public boolean isQueryRewriteEnabled() {
        return Boolean.TRUE.equals(queryRewriteEnabled);
    }
}
