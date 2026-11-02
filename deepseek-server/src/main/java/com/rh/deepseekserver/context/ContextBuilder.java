package com.rh.deepseekserver.context;

import com.rh.deepseekserver.entity.ChatMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Component
public class ContextBuilder {

    private static final String SYSTEM_PROMPT =
            "你是一名专业的 AI 助手。";

    private final TokenEstimator estimator;

    public ContextBuilder(TokenEstimator estimator) {
        this.estimator = estimator;
    }
    public List<Map<String, String>> build(
            List<ChatMessage> history,
            String currentMessage) {

        List<Map<String, String>> messages = new ArrayList<>();

        messages.add(Map.of(
                "role", "system",
                "content", "你是一名专业的 AI 助手。"
        ));

        for (ChatMessage item : history) {

            if (!"COMPLETED".equals(item.getStatus())) {
                continue;
            }

            if (!"user".equals(item.getRole())
                    && !"assistant".equals(item.getRole())) {
                continue;
            }

            messages.add(Map.of(
                    "role", item.getRole(),
                    "content", item.getContent()
            ));
        }

        messages.add(Map.of(
                "role", "user",
                "content", currentMessage
        ));

        return messages;
    }

    /**
     * 添加token 预算管理
     * @param history
     * @param currentMessage
     * @return
     */
    public List<Map<String, String>> build(
            List<ChatMessage> history,
            String currentMessage,
            int inputBudget) {

        List<Map<String, String>> result = new ArrayList<>();

        /////////////////////////////////////////////////////////////
        //计算预算
        int reserved = estimator.estimate(SYSTEM_PROMPT)
                + estimator.estimate(currentMessage)
                + 32;

        if (reserved > inputBudget) {
            throw new IllegalArgumentException(
                    "当前问题超过输入 Token 预算"
            );
        }

        int remaining = inputBudget - reserved;
        /////////////////////////////////////////////////////////////

        List<Map<String, String>> selected = new ArrayList<>();

        // 从最近一轮向前选择完整对话
        for (int i = history.size() - 1; i >= 1; i -= 2) {  //正式使用前，应先按请求轮次分组，或者通过 turn_id 关联 user 和 assistant 消息，而不能始终依赖 i -= 2
            ChatMessage assistant = history.get(i);
            ChatMessage user = history.get(i - 1);

            if (!"user".equals(user.getRole())
                    || !"assistant".equals(assistant.getRole())
                    || !"COMPLETED".equals(user.getStatus())
                    || !"COMPLETED".equals(assistant.getStatus())) {
                continue;
            }

            int cost = estimator.estimate(user.getContent())
                    + estimator.estimate(assistant.getContent())
                    + 16;

            if (cost > remaining) {
                break;
            }

            remaining -= cost;

            selected.add(Map.of(
                    "role", "assistant",
                    "content", assistant.getContent()
            ));

            selected.add(Map.of(
                    "role", "user",
                    "content", user.getContent()
            ));
        }

        Collections.reverse(selected);

        result.add(Map.of(
                "role", "system",
                "content", SYSTEM_PROMPT
        ));

        result.addAll(selected);

        result.add(Map.of(
                "role", "user",
                "content", currentMessage
        ));

        return result;
    }
}