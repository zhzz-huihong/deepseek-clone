package com.rh.deepseekserver.dto;

import java.time.LocalDateTime;

public record LlmConfigResponse(
        boolean configured,
        String provider,
        String maskedApiKey,
        LocalDateTime updatedAt
) {
    public static LlmConfigResponse unconfigured(String provider) {
        return new LlmConfigResponse(false, provider, "", null);
    }
}
