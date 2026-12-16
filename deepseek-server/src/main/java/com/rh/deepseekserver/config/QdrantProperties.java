
package com.rh.deepseekserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.qdrant")
public record QdrantProperties(
        String baseUrl,
        String collection,
        int dimensions,
        int timeoutSeconds,
        String apiKey
) {
    public QdrantProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException(
                    "Qdrant base-url 不能为空");
        }
        if (collection == null || collection.isBlank()
                || !collection.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Qdrant collection 名称不合法");
        }
        if (dimensions <= 0) {
            throw new IllegalArgumentException(
                    "Qdrant dimensions 必须大于 0");
        }
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "Qdrant timeout-seconds 必须大于 0");
        }
        if (apiKey == null) {
            apiKey = "";
        }
    }
}
