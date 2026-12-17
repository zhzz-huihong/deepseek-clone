package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.Conversation;
import com.rh.deepseekserver.mapper.ConversationMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ConversationService {

    public static final String DEFAULT_TITLE = "新对话";
    private static final int AUTO_TITLE_MAX_LENGTH = 20;

    private final ConversationMapper mapper;

    public ConversationService(ConversationMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public Conversation create(Long userId, String title) {
        Conversation conversation = new Conversation();
        conversation.setTitle(title);
        conversation.setUserId(userId);
        conversation.setModel("deepseek-flash");
        mapper.insert(conversation);
        return mapper.findOwned(conversation.getId(),conversation.getUserId());
    }

    public List<Conversation> list(Long userId) {
        return mapper.listOwned(userId);
    }

    @Transactional
    public boolean rename(Long userId, Long conversationId, String title) {
        return mapper.renameOwned(conversationId, userId, title) > 0;
    }

    @Transactional
    public boolean setPinned(Long userId, Long conversationId, boolean pinned) {
        return mapper.updatePinOwned(conversationId, userId, pinned) > 0;
    }

    @Transactional
    public String autoRenameIfDefault(Long userId, Long conversationId, String message) {
        String generated = generateTitle(message);
        if (generated == null) {
            return null;
        }
        int updated = mapper.renameIfDefault(
                conversationId,
                userId,
                DEFAULT_TITLE,
                generated
        );
        return updated > 0 ? generated : null;
    }

    static String generateTitle(String message) {
        if (message == null) {
            return null;
        }
        String normalized = message
                .replaceAll("[\\r\\n]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.length() <= AUTO_TITLE_MAX_LENGTH) {
            return normalized;
        }
        return normalized.substring(0, AUTO_TITLE_MAX_LENGTH) + "…";
    }

    @Transactional
    public boolean delete(Long userId, Long conversationId) {
        return mapper.deleteOwned(conversationId, userId) > 0;
    }

    public boolean existsOwned(Long userId, Long conversationId){
        Conversation owned = mapper.findOwned(conversationId, userId);
        return owned != null;
    };
}