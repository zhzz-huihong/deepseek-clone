package com.rh.deepseekserver.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LlmConfigRequest(
        @NotBlank(message = "API Key 不能为空")
        @Size(min = 8, max = 256, message = "API Key 长度应在 8 到 256 个字符之间")
        String apiKey
) {
}
