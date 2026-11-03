
package com.rh.deepseekserver.service;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 这个方案适合当前单实例 Spring Boot 项目。未来部署多个实例时，应考虑 Redis 或数据库协调，不能仅依赖 JVM 内存。
 */
@Component
public class ConversationStreamGuard {

    private final Set<Long> activeConversations =
            ConcurrentHashMap.newKeySet();

    /**
     * 尝试获取当前会话的生成权
     */
    public boolean tryAcquire(Long conversationId) {
        return activeConversations.add(conversationId);
    }

    /**
     * 释放生成权
     */
    public void release(Long conversationId) {
        activeConversations.remove(conversationId);
    }

    public boolean isActive(Long conversationId) {
        return activeConversations.contains(conversationId);
    }
}
