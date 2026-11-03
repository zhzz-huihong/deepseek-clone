package com.rh.deepseekserver.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;

public final class CurrentUser {

    private CurrentUser() {}

    public static Long id() {
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Long userId)) {
            throw new AuthenticationCredentialsNotFoundException(
                    "用户未登录"
            );
        }

        return userId;
    }
}