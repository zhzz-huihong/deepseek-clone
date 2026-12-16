
package com.rh.deepseekserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.embedding")
public record EmbeddingProperties(
        String baseUrl,
        String apiKey,
        String model,
        int dimensions,
        int batchSize,
        int timeoutSeconds
) {
    public EmbeddingProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException(
                    "Embedding base-url 不能为空");
        }

        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException(
                    "Embedding API Key 不能为空");
        }

        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException(
                    "Embedding model 不能为空");
        }

        if (dimensions <= 0) {
            throw new IllegalArgumentException(
                    "Embedding dimensions 必须大于 0");
        }

        if (batchSize < 1 || batchSize > 20) {
            throw new IllegalArgumentException(
                    "Embedding batch-size 必须在 1~20 之间");
        }

        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "Embedding timeout-seconds 必须大于 0");
        }
    }
}
