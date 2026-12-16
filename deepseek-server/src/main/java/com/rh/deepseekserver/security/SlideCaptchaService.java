package com.rh.deepseekserver.security;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯 Java2D 滑动拼图验证码服务（无第三方依赖）：
 * - 生成背景图（含缺口）与拼图滑块图（Base64 PNG）
 * - 校验滑块对齐坐标 + 基础人工拖动行为（时长、轨迹点数）
 * - 一次性 challenge & 一次性 verifiedToken，防重放
 */
@Service
public class SlideCaptchaService {

    public static final int BG_WIDTH = 310;
    public static final int BG_HEIGHT = 155;
    private static final int SQUARE = 42;
    private static final int TAB_R = 8;
    private static final int PAD = 2;
    public static final int PIECE_WIDTH = SQUARE + TAB_R + PAD * 2;   // 54
    public static final int PIECE_HEIGHT = SQUARE + TAB_R + PAD * 2;  // 54

    private static final int TOLERANCE_PX = 6;
    private static final long CHALLENGE_TTL_MS = 120_000L;
    private static final long TOKEN_TTL_MS = 120_000L;
    private static final long MIN_DRAG_MS = 150L;
    private static final long MAX_DRAG_MS = 20_000L;
    private static final int MAX_ENTRIES = 20_000;

    private static final Color[][] PALETTES = {
            { new Color(0x1E3A8A), new Color(0x2563EB), new Color(0x60A5FA) },
            { new Color(0x0F766E), new Color(0x14B8A6), new Color(0x5EEAD4) },
            { new Color(0x312E81), new Color(0x4F46E5), new Color(0x818CF8) },
            { new Color(0x334155), new Color(0x475569), new Color(0x94A3B8) },
            { new Color(0x0369A1), new Color(0x0EA5E9), new Color(0x7DD3FC) },
    };

    public record SlideCaptchaChallengeResponse(
            String captchaId,
            String bgImage,
            String pieceImage,
            int bgWidth,
            int bgHeight,
            int pieceWidth,
            int pieceHeight,
            int y
    ) {}

    public record TrackPoint(double x, double y, long t) {}

    private record StoredChallenge(int targetX, long expiresAt) {}

    private record StoredToken(long expiresAt) {}

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final ConcurrentHashMap<String, StoredChallenge> challenges = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, StoredToken> verifiedTokens = new ConcurrentHashMap<>();

    public SlideCaptchaService() {
        this(Clock.systemUTC());
    }

    SlideCaptchaService(Clock clock) {
        this.clock = clock;
    }

    public SlideCaptchaChallengeResponse generateChallenge() {
        long now = clock.millis();
        if (challenges.size() >= MAX_ENTRIES) {
            cleanupExpiredAt(now);
        }

        int minX = 75;
        int maxX = BG_WIDTH - PIECE_WIDTH - 16;
        int targetX = minX + random.nextInt(maxX - minX + 1);

        int minY = 14;
        int maxY = BG_HEIGHT - PIECE_HEIGHT - 14;
        int targetY = minY + random.nextInt(maxY - minY + 1);

        BufferedImage original = renderBackground();
        Area localShape = buildPuzzleShape();

        // 1. 裁剪出拼图滑块图（透明背景 + 清晰白边）
        BufferedImage piece = new BufferedImage(PIECE_WIDTH, PIECE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D pg = piece.createGraphics();
        applyQualityHints(pg);
        pg.setClip(localShape);
        pg.drawImage(original, -targetX, -targetY, null);
        pg.setClip(null);
        pg.setColor(new Color(255, 255, 255, 230));
        pg.setStroke(new BasicStroke(1.8f));
        pg.draw(localShape);
        pg.dispose();

        // 2. 在背景图上绘制缺口阴影与边框
        BufferedImage bgWithHole = new BufferedImage(BG_WIDTH, BG_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D bg = bgWithHole.createGraphics();
        applyQualityHints(bg);
        bg.drawImage(original, 0, 0, null);
        bg.translate(targetX, targetY);
        bg.setColor(new Color(15, 23, 42, 145));
        bg.fill(localShape);
        bg.setColor(new Color(255, 255, 255, 190));
        bg.setStroke(new BasicStroke(1.5f));
        bg.draw(localShape);
        bg.dispose();

        String captchaId = UUID.randomUUID().toString();
        challenges.put(captchaId, new StoredChallenge(targetX, now + CHALLENGE_TTL_MS));

        return new SlideCaptchaChallengeResponse(
                captchaId,
                toDataUri(bgWithHole),
                toDataUri(piece),
                BG_WIDTH,
                BG_HEIGHT,
                PIECE_WIDTH,
                PIECE_HEIGHT,
                targetY
        );
    }

    /**
     * 校验滑动拼图结果，通过后签发一次性 captchaToken。
     */
    public String verifyChallenge(
            String captchaId,
            int x,
            Long durationMs,
            List<TrackPoint> track
    ) {
        if (captchaId == null || captchaId.isBlank()) {
            throw new IllegalArgumentException("验证码参数无效，请刷新重试");
        }

        // 一次性消费，防止对同一 challenge 反复探测
        StoredChallenge challenge = challenges.remove(captchaId.trim());
        long now = clock.millis();
        if (challenge == null || now > challenge.expiresAt()) {
            throw new IllegalArgumentException("验证码已过期，请刷新重试");
        }

        if (durationMs != null && (durationMs < MIN_DRAG_MS || durationMs > MAX_DRAG_MS)) {
            throw new IllegalArgumentException("滑动行为异常，请重试");
        }

        if (track != null && !track.isEmpty() && track.size() < 3) {
            throw new IllegalArgumentException("滑动轨迹异常，请重试");
        }

        if (Math.abs(x - challenge.targetX()) > TOLERANCE_PX) {
            throw new IllegalArgumentException("拼图未对齐，请重试");
        }

        if (verifiedTokens.size() >= MAX_ENTRIES) {
            cleanupExpiredAt(now);
        }

        String token = UUID.randomUUID().toString();
        verifiedTokens.put(token, new StoredToken(now + TOKEN_TTL_MS));
        return token;
    }

    /**
     * 登录提交时一次性消费已通过验证的 captchaToken。
     */
    public boolean consumeVerifiedToken(String captchaToken) {
        if (captchaToken == null || captchaToken.isBlank()) {
            return false;
        }
        StoredToken stored = verifiedTokens.remove(captchaToken.trim());
        return stored != null && clock.millis() <= stored.expiresAt();
    }

    /**
     * 仅用于测试获取当前挑战的目标 X。
     */
    Integer peekTargetXForTest(String captchaId) {
        StoredChallenge challenge = challenges.get(captchaId);
        return challenge == null ? null : challenge.targetX();
    }

    private BufferedImage renderBackground() {
        BufferedImage img = new BufferedImage(BG_WIDTH, BG_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        applyQualityHints(g);

        Color[] palette = PALETTES[random.nextInt(PALETTES.length)];
        GradientPaint gradient = new GradientPaint(
                0, 0, palette[0],
                BG_WIDTH, BG_HEIGHT, palette[2]
        );
        g.setPaint(gradient);
        g.fillRect(0, 0, BG_WIDTH, BG_HEIGHT);

        // 叠加柔和几何图形，增加视觉层次与抗简单差分识别能力
        for (int i = 0; i < 9; i++) {
            int r = 24 + random.nextInt(60);
            int cx = random.nextInt(BG_WIDTH) - r / 2;
            int cy = random.nextInt(BG_HEIGHT) - r / 2;
            Color base = palette[random.nextInt(palette.length)];
            g.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), 45 + random.nextInt(55)));
            if (i % 2 == 0) {
                g.fillOval(cx, cy, r, r);
            } else {
                g.fillRoundRect(cx, cy, r, r / 2 + 16, 14, 14);
            }
        }

        // 细微斜线纹理
        g.setColor(new Color(255, 255, 255, 26));
        g.setStroke(new BasicStroke(1.2f));
        for (int i = -BG_HEIGHT; i < BG_WIDTH; i += 24) {
            g.drawLine(i, 0, i + BG_HEIGHT, BG_HEIGHT);
        }

        // 随机高亮光斑
        for (int i = 0; i < 6; i++) {
            int s = 8 + random.nextInt(18);
            int px = random.nextInt(BG_WIDTH - s);
            int py = random.nextInt(BG_HEIGHT - s);
            g.setColor(new Color(255, 255, 255, 38 + random.nextInt(40)));
            g.fillOval(px, py, s, s);
        }

        g.dispose();
        return img;
    }

    private Area buildPuzzleShape() {
        double sx = PAD;
        double sy = PAD + TAB_R;

        Area area = new Area(new RoundRectangle2D.Double(sx, sy, SQUARE, SQUARE, 6, 6));

        // 顶部凸起半圆
        area.add(new Area(new Ellipse2D.Double(
                sx + SQUARE / 2.0 - TAB_R,
                sy - TAB_R,
                TAB_R * 2.0,
                TAB_R * 2.0
        )));

        // 右侧凸起半圆
        area.add(new Area(new Ellipse2D.Double(
                sx + SQUARE - TAB_R,
                sy + SQUARE / 2.0 - TAB_R,
                TAB_R * 2.0,
                TAB_R * 2.0
        )));

        // 底部凹陷缺口
        area.subtract(new Area(new Ellipse2D.Double(
                sx + SQUARE / 2.0 - TAB_R,
                sy + SQUARE - TAB_R,
                TAB_R * 2.0,
                TAB_R * 2.0
        )));

        return area;
    }

    private static void applyQualityHints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    private static String toDataUri(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("生成滑动验证码图片失败", e);
        }
    }

    @Scheduled(fixedDelay = 300_000L)
    public void cleanupExpired() {
        cleanupExpiredAt(clock.millis());
    }

    void cleanupExpiredAt(long now) {
        challenges.entrySet().removeIf(entry -> now > entry.getValue().expiresAt());
        verifiedTokens.entrySet().removeIf(entry -> now > entry.getValue().expiresAt());
    }
}
