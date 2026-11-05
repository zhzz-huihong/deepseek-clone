package com.rh.deepseekserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.knowledge.delete")
public record KnowledgeDeleteProperties(int batchSize, int leaseSeconds, int fixedDelayMs, int maxAttempts) {
    public KnowledgeDeleteProperties {
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("batchSize must be 1..100");
        if (leaseSeconds < 30) throw new IllegalArgumentException("leaseSeconds must be >= 30");
        if (fixedDelayMs < 1000) throw new IllegalArgumentException("fixedDelayMs must be >= 1000");
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
    }
}
