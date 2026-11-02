package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.ChatRequest;
import com.rh.deepseekserver.service.ChatService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.Map;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping
    public Map<String, String> chat(
            @Valid @RequestBody ChatRequest request) {

        String answer = chatService.chat(
                request.message());

        return Map.of("answer", answer);
    }

    @PostMapping(
            value = "/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public Flux<String> streamChat(
            @Valid @RequestBody ChatRequest request) {

        return chatService.streamChat(request.conversationId(), request.message().trim())
                .concatWithValues("[DONE]");
    }
}