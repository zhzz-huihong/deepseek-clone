
package com.rh.deepseekserver.security;

import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private JwtService jwtService;

    private static final String SECRET =
            "0123456789abcdef0123456789abcdef" +
            "0123456789abcdef0123456789abcdef";

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(SECRET);
    }

    @Test
    void shouldGenerateAndParseJwt() {
        String token = jwtService.generateToken(100L);

        assertNotNull(token);
        assertEquals(100L, jwtService.parseUserId(token));
    }

    @Test
    void shouldRejectMalformedToken() {
        assertThrows(
                JwtException.class,
                () -> jwtService.parseUserId("invalid.jwt.token")
        );
    }

    @Test
    void shouldRejectTokenWithWrongSignature() {
        JwtService anotherService = new JwtService(
                "abcdef0123456789abcdef0123456789" +
                "abcdef0123456789abcdef0123456789"
        );

        String token = anotherService.generateToken(100L);

        assertThrows(
                JwtException.class,
                () -> jwtService.parseUserId(token)
        );
    }

    @Test
    void shouldRejectShortSecret() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService("short-secret")
        );
    }

    @Test
    void shouldRejectExpiredToken() {
        var key = io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8)
        );

        java.time.Instant now = java.time.Instant.now();

        String expiredToken = io.jsonwebtoken.Jwts.builder()
                .subject("100")
                .issuedAt(java.util.Date.from(now.minusSeconds(7200)))
                .expiration(java.util.Date.from(now.minusSeconds(3600)))
                .signWith(key)
                .compact();

        assertThrows(
                io.jsonwebtoken.ExpiredJwtException.class,
                () -> jwtService.parseUserId(expiredToken)
        );
    }
}
