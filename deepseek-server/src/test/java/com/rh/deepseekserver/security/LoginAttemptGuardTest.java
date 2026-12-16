package com.rh.deepseekserver.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginAttemptGuardTest {

    private static final class MutableClock extends Clock {
        private final AtomicLong millis;

        MutableClock(long initialMillis) {
            this.millis = new AtomicLong(initialMillis);
        }

        void advanceMillis(long delta) {
            millis.addAndGet(delta);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }
    }

    @Test
    void shouldLimitLoginRequestsPerIpWithinSlidingWindow() {
        MutableClock clock = new MutableClock(1_000_000L);
        LoginAttemptGuard guard = new LoginAttemptGuard(3, 2, 5, 15 * 60_000L, false, clock);

        guard.checkLoginAllowed("10.0.0.1", "user1");
        guard.checkLoginAllowed("10.0.0.1", "user2");
        guard.checkLoginAllowed("10.0.0.1", "user3");

        RateLimitExceededException ex = assertThrows(
                RateLimitExceededException.class,
                () -> guard.checkLoginAllowed("10.0.0.1", "user4")
        );
        assertTrue(ex.getRetryAfterSeconds() > 0);

        // 其他 IP 不受影响
        assertDoesNotThrow(() -> guard.checkLoginAllowed("10.0.0.2", "user4"));

        // 超过 60 秒后窗口滑动放行
        clock.advanceMillis(60_001L);
        assertDoesNotThrow(() -> guard.checkLoginAllowed("10.0.0.1", "user4"));
    }

    @Test
    void shouldLockAccountAfterMaxFailuresAndUnlockAfterCooldown() {
        MutableClock clock = new MutableClock(2_000_000L);
        LoginAttemptGuard guard = new LoginAttemptGuard(100, 100, 5, 15 * 60_000L, false, clock);

        for (int i = 0; i < 5; i++) {
            guard.checkLoginAllowed("10.0.0." + i, "Admin");
            guard.recordLoginFailure(" admin ");
        }

        // 即使切换新 IP，同一账号仍被锁定
        RateLimitExceededException ex = assertThrows(
                RateLimitExceededException.class,
                () -> guard.checkLoginAllowed("10.0.0.99", "ADMIN")
        );
        assertTrue(ex.getMessage().contains("暂时锁定"));
        assertTrue(ex.getRetryAfterSeconds() >= 899);

        // 15 分钟后自动解锁
        clock.advanceMillis(15 * 60_000L + 1L);
        assertDoesNotThrow(() -> guard.checkLoginAllowed("10.0.0.99", "admin"));
    }

    @Test
    void shouldResetFailureCountOnLoginSuccess() {
        MutableClock clock = new MutableClock(3_000_000L);
        LoginAttemptGuard guard = new LoginAttemptGuard(100, 100, 3, 15 * 60_000L, false, clock);

        guard.recordLoginFailure("alice");
        guard.recordLoginFailure("alice");
        guard.recordLoginSuccess("alice");

        // 重置后再失败 2 次不会触发锁定
        guard.recordLoginFailure("alice");
        guard.recordLoginFailure("alice");
        assertDoesNotThrow(() -> guard.checkLoginAllowed("127.0.0.1", "alice"));
    }

    @Test
    void shouldIgnoreSpoofedForwardedHeaderWhenTrustProxyDisabled() {
        LoginAttemptGuard untrusted = new LoginAttemptGuard(10, 5, 5, 60_000L, false, Clock.systemUTC());
        LoginAttemptGuard trusted = new LoginAttemptGuard(10, 5, 5, 60_000L, true, Clock.systemUTC());

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.168.1.50");
        request.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");

        assertEquals("192.168.1.50", untrusted.resolveClientIp(request));
        assertEquals("1.2.3.4", trusted.resolveClientIp(request));
    }

    @Test
    void shouldRequireCaptchaAfterTwoConsecutiveFailures() {
        MutableClock clock = new MutableClock(4_000_000L);
        LoginAttemptGuard guard = new LoginAttemptGuard(100, 100, 2, 5, 15 * 60_000L, false, clock);

        assertEquals(false, guard.isCaptchaRequired("bob"));
        guard.recordLoginFailure("bob");
        assertEquals(false, guard.isCaptchaRequired("bob"));
        guard.recordLoginFailure("bob");
        assertEquals(true, guard.isCaptchaRequired("bob"));

        guard.recordLoginSuccess("bob");
        assertEquals(false, guard.isCaptchaRequired("bob"));
    }
}
