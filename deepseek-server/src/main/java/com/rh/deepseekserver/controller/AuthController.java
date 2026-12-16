package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.*;
import com.rh.deepseekserver.security.JwtService;
import com.rh.deepseekserver.security.LoginAttemptGuard;
import com.rh.deepseekserver.security.RateLimitExceededException;
import com.rh.deepseekserver.security.SlideCaptchaService;
import com.rh.deepseekserver.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record SlideCaptchaVerifyRequest(
            String captchaId,
            int x,
            Long durationMs,
            List<SlideCaptchaService.TrackPoint> track
    ) {}

    private final AuthService authService;
    private final JwtService jwtService;
    private final LoginAttemptGuard loginAttemptGuard;
    private final SlideCaptchaService slideCaptchaService;

    public AuthController(
            AuthService authService,
            JwtService jwtService
    ) {
        this(authService, jwtService, (LoginAttemptGuard) null, (SlideCaptchaService) null);
    }

    public AuthController(
            AuthService authService,
            JwtService jwtService,
            LoginAttemptGuard loginAttemptGuard,
            SlideCaptchaService slideCaptchaService
    ) {
        this.authService = authService;
        this.jwtService = jwtService;
        this.loginAttemptGuard = loginAttemptGuard;
        this.slideCaptchaService = slideCaptchaService;
    }

    @Autowired
    public AuthController(
            AuthService authService,
            JwtService jwtService,
            ObjectProvider<LoginAttemptGuard> loginAttemptGuardProvider,
            ObjectProvider<SlideCaptchaService> slideCaptchaServiceProvider
    ) {
        this(
                authService,
                jwtService,
                loginAttemptGuardProvider.getIfAvailable(),
                slideCaptchaServiceProvider.getIfAvailable()
        );
    }

    @GetMapping("/captcha/slide")
    public ResponseEntity<?> getSlideCaptcha(HttpServletRequest httpRequest) {
        if (slideCaptchaService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "验证码服务未启用"));
        }
        try {
            if (loginAttemptGuard != null) {
                loginAttemptGuard.checkCaptchaRequestAllowed(
                        loginAttemptGuard.resolveClientIp(httpRequest)
                );
            }
            return ResponseEntity.ok(slideCaptchaService.generateChallenge());
        } catch (RateLimitExceededException e) {
            return tooManyRequests(e);
        }
    }

    @PostMapping("/captcha/verify")
    public ResponseEntity<?> verifySlideCaptcha(
            @RequestBody SlideCaptchaVerifyRequest request,
            HttpServletRequest httpRequest
    ) {
        if (slideCaptchaService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "验证码服务未启用"));
        }
        try {
            if (loginAttemptGuard != null) {
                loginAttemptGuard.checkCaptchaRequestAllowed(
                        loginAttemptGuard.resolveClientIp(httpRequest)
                );
            }
            if (request == null) {
                return ResponseEntity.badRequest()
                        .body(Map.of("verified", false, "message", "验证码参数不能为空"));
            }
            String token = slideCaptchaService.verifyChallenge(
                    request.captchaId(),
                    request.x(),
                    request.durationMs(),
                    request.track()
            );
            return ResponseEntity.ok(Map.of(
                    "verified", true,
                    "captchaToken", token
            ));
        } catch (RateLimitExceededException e) {
            return tooManyRequests(e);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(Map.of("verified", false, "message", e.getMessage()));
        }
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest) {

        try {
            if (loginAttemptGuard != null) {
                loginAttemptGuard.checkRegisterAllowed(
                        loginAttemptGuard.resolveClientIp(httpRequest)
                );
            }
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(authService.register(request));
        } catch (RateLimitExceededException e) {
            return tooManyRequests(e);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest) {

        try {
            if (loginAttemptGuard != null) {
                loginAttemptGuard.checkLoginAllowed(
                        loginAttemptGuard.resolveClientIp(httpRequest),
                        request.username()
                );

                // 连续失败达到阈值（默认 2 次）后，要求先完成滑动拼图验证
                if (loginAttemptGuard.isCaptchaRequired(request.username())
                        && slideCaptchaService != null) {
                    boolean validCaptcha = slideCaptchaService.consumeVerifiedToken(
                            request.captchaToken()
                    );
                    if (!validCaptcha) {
                        return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED)
                                .body(Map.of(
                                        "message", "请完成滑动拼图验证",
                                        "captchaRequired", true
                                ));
                    }
                }
            }

            UserResponse user = authService.login(request);
            if (loginAttemptGuard != null) {
                loginAttemptGuard.recordLoginSuccess(request.username());
            }
            String token = jwtService.generateToken(user.id());
            return ResponseEntity.ok(new LoginResponse(
                    user.id(),
                    user.username(),
                    token,
                    "Bearer"
            ));
        } catch (RateLimitExceededException e) {
            return tooManyRequests(e);
        } catch (IllegalArgumentException e) {
            boolean captchaRequired = false;
            if (loginAttemptGuard != null) {
                loginAttemptGuard.recordLoginFailure(request.username());
                captchaRequired = loginAttemptGuard.isCaptchaRequired(request.username());
            }
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of(
                            "message", "用户名或密码错误",
                            "captchaRequired", captchaRequired
                    ));
        }
    }

    private ResponseEntity<Map<String, Object>> tooManyRequests(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
                .body(Map.of(
                        "message", e.getMessage(),
                        "retryAfterSeconds", e.getRetryAfterSeconds()
                ));
    }
}