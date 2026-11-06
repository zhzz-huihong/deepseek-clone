package com.rh.deepseekserver.service;

import com.rh.deepseekserver.context.ContextBuilder;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ChatService {

    private static final int INPUT_BUDGET = 6000;

    private final DeepSeekClient deepSeekClient;
    private final ChatMessageService messageService;
    private final ContextBuilder contextBuilder;
    private final ConversationService conversationService;
    private final ConversationStreamGuard streamGuard;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatService.class);

    public ChatService(
            DeepSeekClient deepSeekClient,
            ChatMessageService messageService,
            ContextBuilder contextBuilder,
            ConversationService conversationService, ConversationStreamGuard streamGuard
    ) {
        this.deepSeekClient = deepSeekClient;
        this.messageService = messageService;
        this.contextBuilder = contextBuilder;
        this.conversationService = conversationService;
        this.streamGuard = streamGuard;
    }

    /**
     * 多用户流式聊天入口
     */
    public Flux<String> streamChat(
            Long userId,
            Long conversationId,
            String message
    ) {
        return streamChat(
                userId,
                conversationId,
                message,
                null,
                null
        );
    }

    /**
     * RAG 流式聊天入口。
     *
     * @param ragInstructions 服务端定义的可信固定指令
     * @param ragContext 当前用户知识库检索得到的不可信参考资料
     */
    public Flux<String> streamChat(
            Long userId,
            Long conversationId,
            String message,
            String ragInstructions,
            String ragContext
    ) {
        // 注意：这里的 userId 必须来自已验证的 JWT 身份
        if (userId == null) {
            throw new IllegalArgumentException("用户ID 不能为空");
        }

        // 在返回 Flux 之前检查归属。
        // 适合由 MVC Controller 同步调用，以便返回 HTTP 404。
        if (!conversationService.existsOwned(userId, conversationId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "会话不存在"
            );
        }

        // 在返回 Flux 前获取生成权，以便同步返回 409
        if (!streamGuard.tryAcquire(conversationId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "该会话正在生成回答，请稍后重试"
            );
        }

        return Flux.defer(() ->
                doStreamChat(
                        conversationId,
                        message,
                        ragInstructions,
                        ragContext
                )
        ).doFinally(signal -> {
            streamGuard.release(conversationId);
        });
    }

    /**
     * 原有流式生成逻辑
     */
    private Flux<String> doStreamChat(
            Long conversationId,
            String message,
            String ragInstructions,
            String ragContext
    ) {
        // 1. 查询历史消息
        List<ChatMessage> history =
                messageService.list(conversationId);

        // 2. 构建上下文
        List<Map<String, String>> messages =
                contextBuilder.build(
                        history,
                        message,
                        INPUT_BUDGET,
                        ragInstructions,
                        ragContext
                );

        // 3. 保存用户消息
        messageService.save(
                conversationId,
                "user",
                message,
                "COMPLETED"
        );

        // 4. 创建 AI 消息
        ChatMessage assistant = messageService.save(
                conversationId,
                "assistant",
                "",
                "STREAMING"
        );

        // 每个订阅独立维护缓冲区与最终状态
        StringBuilder buffer = new StringBuilder();
        AtomicBoolean finalized = new AtomicBoolean(false);

        // 5. 调用 DeepSeek
        return deepSeekClient.streamChat(messages)
                .doOnNext(buffer::append)
                .doOnComplete(() ->
                        finalizeMessage(
                                assistant.getId(),
                                buffer,
                                finalized,
                                "COMPLETED"
                        )
                )
                .doOnError(error ->
                        finalizeMessage(
                                assistant.getId(),
                                buffer,
                                finalized,
                                "FAILED"
                        )
                )
                .doFinally(signal -> {
                    if (signal == SignalType.CANCEL) {
                        finalizeMessage(
                                assistant.getId(),
                                buffer,
                                finalized,
                                "CANCELLED"
                        );
                    }
                });
    }

    /**
     * 保证同一次生成最多执行一次最终状态更新
     */
    private void finalizeMessage(
            Long messageId,
            StringBuilder buffer,
            AtomicBoolean finalized,
            String status
    ) {

        if (!finalized.compareAndSet(false, true)) {
            return;
        }

        try {
            messageService.update(
                    messageId,
                    buffer.toString(),
                    status
            );
        } catch (Exception e) {
            log.error(
                    "AI 消息状态更新失败，messageId={}, status={}",
                    messageId,
                    status,
                    e
            );
        }
    }
}
