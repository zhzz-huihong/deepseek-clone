package com.rh.deepseekserver.dto;

public record LoginResponse(
        Long userId,
        String username,
        String accessToken,
        String tokenType
) {}