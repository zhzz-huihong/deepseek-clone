package com.rh.deepseekserver.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
        String message
) {}