package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.ChatRequest;
import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.ChatService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }
    @PostMapping(
            value = "/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public Flux<ServerSentEvent<String>> streamChat(
            @Valid @RequestBody ChatRequest request) {

        // 会话归属、生成互斥等同步异常仍交给全局异常处理器，
        // 这样可以在 SSE 响应开始前返回正确的 HTTP 状态码。
        Flux<String> content = chatService.streamChat(
                CurrentUser.id(),
                request.conversationId(),
                request.message().trim()
        );

        return content
                .map(chunk -> event("message", chunk))
                .concatWithValues(event("done", "{}"))
                // SSE 已经开始后不能再修改 HTTP 状态码，使用 error 事件通知前端。
                // onErrorResume 位于 concatWithValues 之后，发生错误时不会继续发送 done。
                .onErrorResume(error -> Flux.just(
                        event("error", "AI 生成失败，请稍后重试")
                ));
    }

    private ServerSentEvent<String> event(String name, String data) {
        return ServerSentEvent.<String>builder()
                .event(name)
                .data(data)
                .build();
    }
}
