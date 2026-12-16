package com.rh.deepseekserver.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password,
        String captchaToken
) {
    public LoginRequest(String username, String password) {
        this(username, password, null);
    }
}