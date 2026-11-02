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

    public List<ChatMessage> list(Long conversationId) {
        return mapper.findByConversationId(conversationId);
    }
}