package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.mapper.ChatMessageMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ChatMessageService {

    private final ChatMessageMapper mapper;

    public ChatMessageService(ChatMessageMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public ChatMessage save(
            Long conversationId,
            String role,
            String content,
            String status) {

        ChatMessage message = new ChatMessage();
        message.setConversationId(conversationId);
        message.setRole(role);
        message.setContent(content);
        message.setStatus(status);

        mapper.insert(message);
        return message;
    }

    /**
     * 在同一个事务中创建一轮用户消息和待生成的 AI 消息。
     * 避免用户消息写入成功、AI 消息创建失败后留下半轮数据。
     */
    @Transactional
    public ChatMessage startExchange(
            Long conversationId,
            String userContent) {

        ChatMessage user = new ChatMessage();
        user.setConversationId(conversationId);
        user.setRole("user");
        user.setContent(userContent);
        user.setStatus("COMPLETED");
        mapper.insert(user);

        ChatMessage assistant = new ChatMessage();
        assistant.setConversationId(conversationId);
        assistant.setRole("assistant");
        assistant.setContent("");
        assistant.setStatus("STREAMING");
        mapper.insert(assistant);

        return assistant;
    }

    @Transactional
    public void update(
            Long id,
            String content,
            String status) {

        int rows = mapper.updateContentAndStatus(
                id, content, status
        );

        if (rows != 1) {
            throw new IllegalStateException(
                    "消息更新失败，ID：" + id
            );
        }
    }

    @Transactional
    public void update(
            Long id,
            String content,
            String reasoningContent,
            String status) {

        int rows = mapper.updateContentReasoningAndStatus(
                id, content, reasoningContent, status
        );

        if (rows != 1) {
            throw new IllegalStateException(
                    "消息更新失败，ID：" + id
            );
        }
    }

    @Transactional
    public void update(
            Long id,
            String content,
            String reasoningContent,
            String sourcesJson,
            String webSourcesJson,
            String status) {

        int rows = mapper.updateFull(
                id, content, reasoningContent, sourcesJson, webSourcesJson, status
        );

        if (rows != 1) {
            throw new IllegalStateException(
                    "消息更新失败，ID：" + id
            );
        }
    }

    public List<ChatMessage> list(Long conversationId) {
        return mapper.findByConversationId(conversationId);
    }

    public ChatMessage findInConversation(Long conversationId, Long messageId) {
        return mapper.findByIdAndConversationId(messageId, conversationId);
    }

    /**
     * 在同一事务中截断指定用户消息及其之后的所有历史消息，
     * 并创建编辑后的新一轮用户消息与待生成 AI 消息。
     */
    @Transactional
    public ChatMessage truncateAndStartExchange(
            Long conversationId,
            Long fromMessageId,
            String newUserContent) {
        mapper.deleteFromId(conversationId, fromMessageId);
        return startExchange(conversationId, newUserContent);
    }
}
