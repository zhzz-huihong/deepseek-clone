package com.rh.deepseekserver.dto;

import jakarta.validation.constraints.Size;

public record ConversationRequest(
        @Size(max = 255, message = "会话标题不能超过 255 个字符")
        String title
) {
        public ConversationRequest {
                title = title == null || title.isBlank()
                        ? "新对话"
                        : title.trim();
        }
}