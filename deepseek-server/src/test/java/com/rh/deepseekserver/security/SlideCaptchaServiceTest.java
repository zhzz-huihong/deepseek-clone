package com.rh.deepseekserver.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlideCaptchaServiceTest {

    @Test
    void shouldGenerateVerifyAndConsumeSingleUseToken() {
        SlideCaptchaService service = new SlideCaptchaService();
        var challenge = service.generateChallenge();

        assertNotNull(challenge.captchaId());
        assertTrue(challenge.bgImage().startsWith("data:image/png;base64,"));
        assertTrue(challenge.pieceImage().startsWith("data:image/png;base64,"));

        Integer targetX = service.peekTargetXForTest(challenge.captchaId());
        assertNotNull(targetX);

        List<SlideCaptchaService.TrackPoint> track = List.of(
                new SlideCaptchaService.TrackPoint(0, 100, 0),
                new SlideCaptchaService.TrackPoint(targetX / 2.0, 101, 200),
                new SlideCaptchaService.TrackPoint(targetX, 100, 480)
        );

        String token = service.verifyChallenge(challenge.captchaId(), targetX + 2, 480L, track);
        assertNotNull(token);

        // 同一 challenge 不可重复校验
        assertThrows(
                IllegalArgumentException.class,
                () -> service.verifyChallenge(challenge.captchaId(), targetX, 480L, track)
        );

        // captchaToken 仅可一次性消费
        assertTrue(service.consumeVerifiedToken(token));
        assertFalse(service.consumeVerifiedToken(token));
    }

    @Test
    void shouldRejectMisalignedOrInstantDrag() {
        SlideCaptchaService service = new SlideCaptchaService();
        var c1 = service.generateChallenge();
        int target1 = service.peekTargetXForTest(c1.captchaId());

        assertThrows(
                IllegalArgumentException.class,
                () -> service.verifyChallenge(c1.captchaId(), target1 + 30, 500L, null)
        );

        var c2 = service.generateChallenge();
        int target2 = service.peekTargetXForTest(c2.captchaId());
        assertThrows(
                IllegalArgumentException.class,
                () -> service.verifyChallenge(c2.captchaId(), target2, 20L, null)
        );
    }
}
