package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.Conversation;
import com.rh.deepseekserver.mapper.ConversationMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ConversationService {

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
    public boolean delete(Long userId, Long conversationId) {
        return mapper.deleteOwned(conversationId, userId) > 0;
    }

    public boolean existsOwned(Long userId, Long conversationId){
        Conversation owned = mapper.findOwned(conversationId, userId);
        return owned != null;
    };
}