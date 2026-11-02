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
    public Conversation create(String title) {
        Conversation conversation = new Conversation();
        conversation.setTitle(title);
        //todo 未实现登录认证，还不能从 JWT 中获取真实的用户 ID
        conversation.setModel("deepseek-flash");
        mapper.insert(conversation);
        return mapper.findById(conversation.getId());
    }

    public List<Conversation> list() {
        return mapper.findAll();
    }

    @Transactional
    public boolean rename(Long id, String title) {
        return mapper.updateTitle(id, title) > 0;
    }

    @Transactional
    public boolean delete(Long id) {
        return mapper.deleteById(id) > 0;
    }
}