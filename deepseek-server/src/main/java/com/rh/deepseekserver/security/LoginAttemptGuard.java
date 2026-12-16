package com.rh.deepseekserver.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存级登录/注册防攻击守卫：
 * 1. 按客户端 IP 滑动窗口限流（防止批量撞库与 BCrypt CPU 耗尽）
 * 2. 按用户名失败次数计数与临时锁定（防止代理池分布式猜密）
 * 3. 定期清理过期记录并限制最大条目数（防止内存泄漏 / OOM）
 */
@Component
public class LoginAttemptGuard {

    private static final long WINDOW_MILLIS = 60_000L;
    private static final int MAX_TRACKED_KEYS = 50_000;
    private static final int CAPTCHA_MAX_PER_MINUTE = 30;

    private final int loginMaxPerMinute;
    private final int registerMaxPerMinute;
    private final int captchaThreshold;
    private final int maxFailures;
    private final long lockMillis;
    private final boolean trustProxyHeaders;
    private final Clock clock;

    private final ConcurrentHashMap<String, Deque<Long>> loginIpWindows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> registerIpWindows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> captchaIpWindows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AccountFailureState> accountFailures = new ConcurrentHashMap<>();

    @Autowired
    public LoginAttemptGuard(
            @Value("${app.auth.rate-limit.login-max-per-minute:10}") int loginMaxPerMinute,
            @Value("${app.auth.rate-limit.register-max-per-minute:5}") int registerMaxPerMinute,
            @Value("${app.auth.rate-limit.captcha-threshold:2}") int captchaThreshold,
            @Value("${app.auth.rate-limit.max-failures:5}") int maxFailures,
            @Value("${app.auth.rate-limit.lock-minutes:15}") long lockMinutes,
            @Value("${app.auth.rate-limit.trust-proxy-headers:false}") boolean trustProxyHeaders
    ) {
        this(
                loginMaxPerMinute,
                registerMaxPerMinute,
                captchaThreshold,
                maxFailures,
                lockMinutes * 60_000L,
                trustProxyHeaders,
                Clock.systemUTC()
        );
    }

    LoginAttemptGuard(
            int loginMaxPerMinute,
            int registerMaxPerMinute,
            int maxFailures,
            long lockMillis,
            boolean trustProxyHeaders,
            Clock clock
    ) {
        this(
                loginMaxPerMinute,
                registerMaxPerMinute,
                2,
                maxFailures,
                lockMillis,
                trustProxyHeaders,
                clock
        );
    }

    LoginAttemptGuard(
            int loginMaxPerMinute,
            int registerMaxPerMinute,
            int captchaThreshold,
            int maxFailures,
            long lockMillis,
            boolean trustProxyHeaders,
            Clock clock
    ) {
        this.loginMaxPerMinute = Math.max(1, loginMaxPerMinute);
        this.registerMaxPerMinute = Math.max(1, registerMaxPerMinute);
        this.captchaThreshold = Math.max(1, captchaThreshold);
        this.maxFailures = Math.max(1, maxFailures);
        this.lockMillis = Math.max(1_000L, lockMillis);
        this.trustProxyHeaders = trustProxyHeaders;
        this.clock = clock;
    }

    /**
     * 提取客户端 IP；默认仅信任 remoteAddr，避免被恶意伪造 X-Forwarded-For 绕过限流。
     */
    public String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        if (trustProxyHeaders) {
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                int comma = xff.indexOf(',');
                String first = (comma >= 0 ? xff.substring(0, comma) : xff).trim();
                if (!first.isEmpty()) {
                    return first;
                }
            }
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
        }
        String remote = request.getRemoteAddr();
        return (remote == null || remote.isBlank()) ? "unknown" : remote;
    }

    /**
     * 校验登录请求：先做 IP 滑动窗口限流，再检查目标账号是否处于锁定期。
     */
    public void checkLoginAllowed(String clientIp, String username) {
        long now = clock.millis();
        checkIpWindow(loginIpWindows, normalizeIp(clientIp), loginMaxPerMinute, now, "登录请求过于频繁");
        checkAccountNotLocked(normalizeUsername(username), now);
    }

    /**
     * 校验注册请求：按 IP 滑动窗口限流。
     */
    public void checkRegisterAllowed(String clientIp) {
        long now = clock.millis();
        checkIpWindow(registerIpWindows, normalizeIp(clientIp), registerMaxPerMinute, now, "注册请求过于频繁");
    }

    /**
     * 校验验证码获取/校验请求：按 IP 滑动窗口限流，防止接口被刷。
     */
    public void checkCaptchaRequestAllowed(String clientIp) {
        long now = clock.millis();
        checkIpWindow(captchaIpWindows, normalizeIp(clientIp), CAPTCHA_MAX_PER_MINUTE, now, "验证码请求过于频繁");
    }

    /**
     * 判断该用户名是否已达到触发滑动拼图验证码的连续失败次数阈值。
     */
    public boolean isCaptchaRequired(String username) {
        String key = normalizeUsername(username);
        if (key.isEmpty()) {
            return false;
        }
        AccountFailureState state = accountFailures.get(key);
        if (state == null) {
            return false;
        }
        long now = clock.millis();
        synchronized (state) {
            if (state.lockedUntil > 0 && now >= state.lockedUntil) {
                return false;
            }
            if (state.firstFailureAt > 0 && now - state.firstFailureAt >= lockMillis) {
                return false;
            }
            return state.failures >= captchaThreshold;
        }
    }

    /**
     * 记录一次登录失败；达到阈值时触发临时锁定。
     */
    public void recordLoginFailure(String username) {
        String key = normalizeUsername(username);
        if (key.isEmpty()) {
            return;
        }
        long now = clock.millis();
        evictIfOversized(accountFailures, now);

        AccountFailureState state = accountFailures.computeIfAbsent(key, k -> new AccountFailureState());
        synchronized (state) {
            // 如果之前已过观察期或已过锁定期，则重新开始计数
            if (state.lockedUntil > 0 && now >= state.lockedUntil) {
                state.failures = 0;
                state.lockedUntil = 0;
                state.firstFailureAt = 0;
            } else if (state.firstFailureAt > 0 && now - state.firstFailureAt >= lockMillis) {
                state.failures = 0;
                state.firstFailureAt = 0;
            }

            if (state.failures == 0) {
                state.firstFailureAt = now;
            }
            state.failures++;
            state.lastActivityAt = now;

            if (state.failures >= maxFailures) {
                state.lockedUntil = now + lockMillis;
            }
        }
    }

    /**
     * 登录成功后清除该账号的失败计数。
     */
    public void recordLoginSuccess(String username) {
        String key = normalizeUsername(username);
        if (!key.isEmpty()) {
            accountFailures.remove(key);
        }
    }

    private void checkIpWindow(
            ConcurrentHashMap<String, Deque<Long>> store,
            String ip,
            int limit,
            long now,
            String prefix
    ) {
        evictIfOversized(store, now);
        Deque<Long> timestamps = store.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            long cutoff = now - WINDOW_MILLIS;
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= limit) {
                long oldest = timestamps.peekFirst();
                long retryMillis = Math.max(1_000L, (oldest + WINDOW_MILLIS) - now);
                long retrySeconds = (retryMillis + 999L) / 1_000L;
                throw new RateLimitExceededException(
                        prefix + "，请 " + retrySeconds + " 秒后再试",
                        retrySeconds
                );
            }
            timestamps.addLast(now);
        }
    }

    private void checkAccountNotLocked(String normalizedUsername, long now) {
        if (normalizedUsername.isEmpty()) {
            return;
        }
        AccountFailureState state = accountFailures.get(normalizedUsername);
        if (state == null) {
            return;
        }
        synchronized (state) {
            if (state.lockedUntil > now) {
                long remainingMillis = state.lockedUntil - now;
                long remainingSeconds = (remainingMillis + 999L) / 1_000L;
                String humanWait = formatWaitDuration(remainingSeconds);
                throw new RateLimitExceededException(
                        "登录失败次数过多，账号已暂时锁定，请 " + humanWait + "后再试",
                        remainingSeconds
                );
            }
            if (state.lockedUntil > 0 && now >= state.lockedUntil) {
                state.failures = 0;
                state.lockedUntil = 0;
                state.firstFailureAt = 0;
            }
        }
    }

    private static String formatWaitDuration(long seconds) {
        if (seconds < 60) {
            return seconds + " 秒";
        }
        long minutes = (seconds + 59) / 60;
        return minutes + " 分钟";
    }

    private static String normalizeIp(String ip) {
        return (ip == null || ip.isBlank()) ? "unknown" : ip.trim();
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private void evictIfOversized(ConcurrentHashMap<String, ?> map, long now) {
        if (map.size() >= MAX_TRACKED_KEYS) {
            cleanupExpiredAt(now);
        }
    }

    @Scheduled(fixedDelay = 300_000L)
    public void cleanupExpired() {
        cleanupExpiredAt(clock.millis());
    }

    void cleanupExpiredAt(long now) {
        cleanupIpMap(loginIpWindows, now);
        cleanupIpMap(registerIpWindows, now);
        cleanupIpMap(captchaIpWindows, now);

        accountFailures.entrySet().removeIf(entry -> {
            AccountFailureState state = entry.getValue();
            synchronized (state) {
                boolean lockExpired = state.lockedUntil == 0 || now >= state.lockedUntil;
                boolean idleExpired = now - state.lastActivityAt >= lockMillis;
                return lockExpired && idleExpired;
            }
        });
    }

    private void cleanupIpMap(ConcurrentHashMap<String, Deque<Long>> map, long now) {
        long cutoff = now - WINDOW_MILLIS;
        map.entrySet().removeIf(entry -> {
            Deque<Long> timestamps = entry.getValue();
            synchronized (timestamps) {
                while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                    timestamps.pollFirst();
                }
                return timestamps.isEmpty();
            }
        });
    }

    private static final class AccountFailureState {
        int failures;
        long firstFailureAt;
        long lockedUntil;
        long lastActivityAt;
    }
}
