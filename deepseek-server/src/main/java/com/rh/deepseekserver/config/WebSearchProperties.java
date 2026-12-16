package com.rh.deepseekserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.web-search")
public record WebSearchProperties(
        boolean enabled,
        int maxResults,
        int timeoutSeconds,
        int maxContextTokens
) {
    public WebSearchProperties {
        if (maxResults <= 0) {
            maxResults = 5;
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 10;
        }
        if (maxContextTokens <= 0) {
            maxContextTokens = 2000;
        }
    }
}
