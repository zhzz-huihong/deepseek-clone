package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.config.RagProperties;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 多轮对话 Query 改写服务：
 * - 首轮对话直接跳过（0 额外延迟与成本）
 * - 多轮对话结合最近 3 轮上下文，将含指代/省略的问题改写为独立检索词
 * - 超时（5s）或异常时自动降级回原始问题，绝不阻断主对话流程
 */
@Service
public class QueryRewriteService {

    private static final Logger log = LoggerFactory.getLogger(QueryRewriteService.class);
    private static final int MAX_HISTORY_MESSAGES = 6; // 最近 3 轮（user + assistant）
    private static final int MAX_HISTORY_CHARS_PER_MSG = 260;
    private static final int MAX_REWRITE_TOKENS = 120;
    private static final int MAX_REWRITTEN_LENGTH = 200;
    private static final Duration REWRITE_TIMEOUT = Duration.ofSeconds(5);

    private static final String SYSTEM_PROMPT = """
            你是一个检索词改写助手。请结合最近对话上下文，将用户的最新问题改写为一个语义完整、脱离上下文也能独立理解的检索问题。
            规则：
            1. 只补全省略的主语、实体、模块名和指代关系，不要回答问题，不要发散添加未提及的概念。
            2. 如果最新问题本身已经语义完整独立，直接原样输出。
            3. 只输出改写后的单句问题，不要输出任何引号、前缀或解释。
            """;

    private final DeepSeekClient deepSeekClient;
    private final RagProperties ragProperties;

    public QueryRewriteService(
            DeepSeekClient deepSeekClient,
            RagProperties ragProperties
    ) {
        this.deepSeekClient = deepSeekClient;
        this.ragProperties = ragProperties;
    }

    public String rewrite(
            List<ChatMessage> history,
            String question,
            String apiKey
    ) {
        if (question == null || question.isBlank()) {
            return question;
        }
        String trimmedQuestion = question.trim();
        if (!ragProperties.isQueryRewriteEnabled()) {
            return trimmedQuestion;
        }
        if (history == null || history.isEmpty() || apiKey == null || apiKey.isBlank()) {
            return trimmedQuestion;
        }

        List<ChatMessage> recent = extractRecentHistory(history);
        if (recent.isEmpty()) {
            return trimmedQuestion;
        }

        StringBuilder userPrompt = new StringBuilder("【最近对话】\n");
        for (ChatMessage msg : recent) {
            String roleLabel = "user".equalsIgnoreCase(msg.getRole()) ? "用户" : "助手";
            String content = truncate(msg.getContent(), MAX_HISTORY_CHARS_PER_MSG);
            userPrompt.append(roleLabel).append("：").append(content).append("\n");
        }
        userPrompt.append("\n【最新问题】\n").append(trimmedQuestion);

        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt.toString())
        );

        try {
            String raw = deepSeekClient.chatOnce(
                    messages,
                    apiKey,
                    MAX_REWRITE_TOKENS,
                    REWRITE_TIMEOUT
            );
            String cleaned = cleanRewritten(raw);
            if (cleaned.isEmpty() || cleaned.length() > MAX_REWRITTEN_LENGTH) {
                return trimmedQuestion;
            }
            if (!cleaned.equals(trimmedQuestion)) {
                log.debug("Query 改写完成：{} -> {}", trimmedQuestion, cleaned);
            }
            return cleaned;
        } catch (Exception e) {
            log.warn("Query 改写失败，降级使用原始问题：{}", e.getMessage());
            return trimmedQuestion;
        }
    }

    private List<ChatMessage> extractRecentHistory(List<ChatMessage> history) {
        List<ChatMessage> valid = new ArrayList<>();
        for (ChatMessage msg : history) {
            if (msg == null || msg.getContent() == null || msg.getContent().isBlank()) {
                continue;
            }
            if (!"user".equalsIgnoreCase(msg.getRole()) && !"assistant".equalsIgnoreCase(msg.getRole())) {
                continue;
            }
            valid.add(msg);
        }
        if (valid.size() <= MAX_HISTORY_MESSAGES) {
            return valid;
        }
        return valid.subList(valid.size() - MAX_HISTORY_MESSAGES, valid.size());
    }

    private static String truncate(String text, int maxChars) {
        String singleLine = text.replaceAll("\\s+", " ").trim();
        if (singleLine.length() <= maxChars) {
            return singleLine;
        }
        return singleLine.substring(0, maxChars) + "…";
    }

    private static String cleanRewritten(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace("\r", " ").replace("\n", " ").trim();
        if ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("“") && s.endsWith("”"))
                || (s.startsWith("'") && s.endsWith("'"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }
}
