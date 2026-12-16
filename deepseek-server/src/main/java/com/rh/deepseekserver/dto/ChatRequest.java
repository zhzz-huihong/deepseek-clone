package com.rh.deepseekserver.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 使用 Java 17 的 record，减少 DTO 样板代码
 * @param message
 */
public record ChatRequest(
        @NotNull(message = "conversationId 不能为空")
        @Positive(message = "conversationId 必须大于 0")
        Long conversationId,
        @NotBlank(message = "消息内容不能为空")
        @Size(max = 20_000, message = "消息内容不能超过 20000 个字符")
        String message,
        Boolean ragEnabled,
        @Min(value = 1, message = "topK 不能小于 1")
        @Max(value = 10, message = "topK 不能大于 10")
        Integer topK,
        Boolean thinkingEnabled,
        Boolean webSearchEnabled
) {
    public ChatRequest {
        ragEnabled = Boolean.TRUE.equals(ragEnabled);
        topK = topK == null ? 5 : topK;
        thinkingEnabled = Boolean.TRUE.equals(thinkingEnabled);
        webSearchEnabled = Boolean.TRUE.equals(webSearchEnabled);
    }

    public boolean useRag() {
        return Boolean.TRUE.equals(ragEnabled);
    }

    public boolean useThinking() {
        return Boolean.TRUE.equals(thinkingEnabled);
    }

    public boolean useWebSearch() {
        return Boolean.TRUE.equals(webSearchEnabled);
    }
}
