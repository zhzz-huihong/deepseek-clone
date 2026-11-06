package com.rh.deepseekserver.context;

import com.rh.deepseekserver.entity.ChatMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ContextBuilderTest {

    private ContextBuilder builder;

    @BeforeEach
    void setUp() {
        builder = new ContextBuilder(new TokenEstimator());
    }

    private ChatMessage msg(String role, String content, String status) {
        ChatMessage message = new ChatMessage();
        message.setRole(role);
        message.setContent(content);
        message.setStatus(status);
        return message;
    }

    @Test
    void shouldPreserveMessageOrder() {
        var history = List.of(
                msg("user", "你好", "COMPLETED"),
                msg("assistant", "你好！", "COMPLETED"),
                msg("user", "什么是 JVM？", "COMPLETED"),
                msg("assistant", "Java 虚拟机", "COMPLETED")
        );

        List<Map<String, String>> result =
                builder.build(history, "什么是堆内存？", 1000);

        assertEquals(6, result.size());
        assertEquals("system", result.get(0).get("role"));
        assertEquals("你好", result.get(1).get("content"));
        assertEquals("你好！", result.get(2).get("content"));
        assertEquals("什么是 JVM？", result.get(3).get("content"));
        assertEquals("Java 虚拟机", result.get(4).get("content"));
        assertEquals("什么是堆内存？", result.get(5).get("content"));
    }

    @Test
    void shouldTruncateOldHistory() {
        var history = List.of(
                msg("user", "很早之前的问题", "COMPLETED"),
                msg("assistant", "很早之前的回答", "COMPLETED"),
                msg("user", "最新问题", "COMPLETED"),
                msg("assistant", "最新回答", "COMPLETED")
        );

        // 此预算仅够容纳最近一轮历史
        var result = builder.build(history, "继续", 60);

        assertEquals(2, result.size());
        assertEquals("继续", result.get(1).get("content"));
        assertThrows(
                IndexOutOfBoundsException.class,
                ()-> result.get(2).get("content")
        );
    }

    @Test
    void shouldFilterFailedAssistant() {
        var history = List.of(
                msg("user", "失败的问题", "COMPLETED"),
                msg("assistant", "失败回答", "FAILED"),
                msg("user", "正常问题", "COMPLETED"),
                msg("assistant", "正常回答", "COMPLETED")
        );

        var result = builder.build(history, "新问题", 1000);

        assertFalse(result.stream()
                .anyMatch(m -> "失败回答".equals(m.get("content"))));

        assertTrue(result.stream()
                .anyMatch(m -> "正常回答".equals(m.get("content"))));
    }

    @Test
    void shouldRejectOversizedCurrentMessage() {
        String largeMessage = "Java".repeat(1000);

        assertThrows(
                IllegalArgumentException.class,
                () -> builder.build(List.of(), largeMessage, 100)
        );
    }

    @Test
    void shouldIncludeRagInstructionsContextAndQuestion() {
        var result = builder.build(
                List.of(),
                "什么是三级缓存？",
                1000,
                "只能根据知识库资料回答，并使用引用编号。",
                "[1] 三级缓存用于解决循环依赖。"
        );

        assertEquals(2, result.size());
        assertEquals("system", result.get(0).get("role"));
        assertTrue(result.get(0).get("content")
                .contains("只能根据知识库资料回答"));

        assertEquals("user", result.get(1).get("role"));
        assertTrue(result.get(1).get("content")
                .contains("<knowledge_context>"));
        assertTrue(result.get(1).get("content")
                .contains("[1] 三级缓存用于解决循环依赖。"));
        assertTrue(result.get(1).get("content")
                .endsWith("什么是三级缓存？"));
    }

    @Test
    void shouldReserveRagTokensBeforeSelectingHistory() {
        var history = List.of(
                msg("user", "历史问题", "COMPLETED"),
                msg("assistant", "历史回答", "COMPLETED")
        );

        String instructions = "根据资料回答。";
        String ragContext = "这是一段会优先占用输入预算的知识库资料。";
        TokenEstimator estimator = new TokenEstimator();

        var ragOnly = builder.build(
                List.of(),
                "继续",
                10_000,
                instructions,
                ragContext
        );
        int ragReserved = estimator.estimate(ragOnly.get(0).get("content"))
                + estimator.estimate(ragOnly.get(1).get("content"))
                + 32;
        int historyCost = estimator.estimate("历史问题")
                + estimator.estimate("历史回答")
                + 16;
        int budget = ragReserved + historyCost - 1;

        var withoutRag = builder.build(
                history,
                "继续",
                budget
        );
        var withRag = builder.build(
                history,
                "继续",
                budget,
                instructions,
                ragContext
        );

        assertEquals(4, withoutRag.size());
        assertEquals(2, withRag.size());
    }

    @Test
    void shouldRejectOversizedRagContext() {
        String largeContext = "知识库内容".repeat(200);

        assertThrows(
                IllegalArgumentException.class,
                () -> builder.build(
                        List.of(),
                        "请回答",
                        100,
                        "根据资料回答。",
                        largeContext
                )
        );
    }
}
