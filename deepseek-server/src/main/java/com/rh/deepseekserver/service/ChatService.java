package com.rh.deepseekserver.service;

import com.rh.deepseekserver.context.ContextBuilder;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ChatService {

    private final DeepSeekClient deepSeekClient;
    private final ChatMessageService messageService;
    private final ContextBuilder contextBuilder;

    public ChatService(DeepSeekClient deepSeekClient, ChatMessageService messageService, ContextBuilder contextBuilder) {
        this.deepSeekClient = deepSeekClient;
        this.messageService = messageService;
        this.contextBuilder = contextBuilder;
    }

    public String chat(String message) {
        return deepSeekClient.chat(message);
    }

    public Flux<String> streamChat(@NotBlank String message) {
        return deepSeekClient.streamChat(message);
    }

    /**
     * 流式 核心实现
     * @param conversationId
     * @param message
     * @return
     */
    public Flux<String> streamChat(
            Long conversationId,
            String message) {
        int inputBudget = 6000;
        return Flux.defer(() -> { //Flux.defer() 保证在订阅时才创建消息，避免尚未执行请求就产生数据库记录
//////////////////////////////////////////////////////////////////////////////////////////////
            // ContextBuilder构建  多轮对话上下文管理
            // 1. 查询历史消息
            List<ChatMessage> history =
                    messageService.list(conversationId);

            // 2. 构建上下文
            List<Map<String, String>> messages =
                    contextBuilder.build(history, message, inputBudget);
//////////////////////////////////////////////////////////////////////////////////////////////
            // 1. 保存用户消息
            messageService.save(
                    conversationId,
                    "user",
                    message,
                    "COMPLETED"
            );

            // 2. 创建 AI 消息
            var assistant = messageService.save(
                    conversationId,
                    "assistant",
                    "",
                    "STREAMING"
            );

            StringBuilder buffer = new StringBuilder();
            AtomicBoolean finalized = new AtomicBoolean();

            return deepSeekClient.streamChat(messages)
                    .doOnNext(buffer::append)
                    .doOnComplete(() -> {
                        if (finalized.compareAndSet(false, true)) {
                            messageService.update(
                                    assistant.getId(),
                                    buffer.toString(),
                                    "COMPLETED"
                            );
                        }
                    })
                    .doOnError(error -> {
                        if (finalized.compareAndSet(false, true)) {
                            messageService.update(
                                    assistant.getId(),
                                    buffer.toString(),
                                    "FAILED"
                            );
                        }
                    })
                    .doFinally(signal -> {
                        if (signal == SignalType.CANCEL
                                && finalized.compareAndSet(false, true)) {
                            messageService.update(
                                    assistant.getId(),
                                    buffer.toString(),
                                    "CANCELLED"
                            );
                        }
                    });
        });
    }
}