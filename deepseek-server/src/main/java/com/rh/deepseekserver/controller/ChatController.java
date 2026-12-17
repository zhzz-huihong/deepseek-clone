package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.ChatRequest;
import com.rh.deepseekserver.dto.ChatStreamEvent;
import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.ChatService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/chat")
@Validated
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping(
            value = "/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public Flux<ServerSentEvent<Object>> streamChat(
            @Valid @RequestBody ChatRequest request) {

        // 会话归属、生成互斥等同步异常仍交给全局异常处理器，
        // 这样可以在 SSE 响应开始前返回正确的 HTTP 状态码。
        Flux<ChatStreamEvent> content = chatService.streamChatEvents(
                CurrentUser.id(),
                request.conversationId(),
                request.message().trim(),
                request.useRag(),
                request.topK(),
                request.useThinking(),
                request.useWebSearch()
        );

        return wrapSseStream(content);
    }

    @PostMapping(
            value = "/messages/{messageId}/edit",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public Flux<ServerSentEvent<Object>> editMessageAndStream(
            @PathVariable @Positive Long messageId,
            @Valid @RequestBody ChatRequest request) {

        Flux<ChatStreamEvent> content = chatService.editAndStreamChatEvents(
                CurrentUser.id(),
                request.conversationId(),
                messageId,
                request.message().trim(),
                request.useRag(),
                request.topK(),
                request.useThinking(),
                request.useWebSearch()
        );

        return wrapSseStream(content);
    }

    private Flux<ServerSentEvent<Object>> wrapSseStream(Flux<ChatStreamEvent> content) {
        return content
                .map(item -> event(item.name(), item.data()))
                .concatWithValues(event("done", "{}"))
                // SSE 已经开始后不能再修改 HTTP 状态码，使用 error 事件通知前端。
                // onErrorResume 位于 concatWithValues 之后，发生错误时不会继续发送 done。
                .onErrorResume(error -> Flux.just(
                        event("error", "AI 生成失败，请稍后重试")
                ));
    }

    private ServerSentEvent<Object> event(String name, Object data) {
        return ServerSentEvent.builder(data)
                .event(name)
                .build();
    }
}
