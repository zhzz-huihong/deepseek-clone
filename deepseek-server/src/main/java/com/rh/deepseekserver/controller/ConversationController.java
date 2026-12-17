package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.ConversationRequest;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.entity.Conversation;
import com.rh.deepseekserver.mapper.ConversationMapper;
import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.ChatMessageService;
import com.rh.deepseekserver.service.ConversationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final ConversationService service;
    private final ChatMessageService chatMessageService;

    public ConversationController(ConversationService service, ChatMessageService chatMessageService) {
        this.service = service;
        this.chatMessageService = chatMessageService;
    }

    /**
     * todo 直接返回 Conversation 实体，新增 userId 后会自动将该字段暴露到 JSON 响应中。后续建议使用响应 DTO，避免将内部数据库字段直接暴露给前端
     * @param request
     * @return
     */
    @PostMapping
    public Conversation create( @Valid @RequestBody ConversationRequest request) {
        return service.create(CurrentUser.id(), request.title().trim());
    }

    @GetMapping
    public List<Conversation> list() {
        return service.list(CurrentUser.id());
    }

    @PatchMapping("/{id}")
    public ResponseEntity<Void> rename(
            @PathVariable
            @Positive(message = "会话 ID 必须大于 0")
            Long id,
            @Valid @RequestBody ConversationRequest request) {

        boolean updated = service.rename(CurrentUser.id(),id, request.title().trim());
        return updated
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    public record PinRequest(boolean pinned) {}

    @PatchMapping("/{id}/pin")
    public ResponseEntity<Void> pin(
            @PathVariable
            @Positive(message = "会话 ID 必须大于 0")
            Long id,
            @RequestBody PinRequest request) {

        boolean pinned = request != null && request.pinned();
        boolean updated = service.setPinned(CurrentUser.id(), id, pinned);
        return updated
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable
            @Positive(message = "会话 ID 必须大于 0")
            Long id) {
        boolean deleted = service.delete(CurrentUser.id(),id);
        return deleted
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    @GetMapping("/{id}/messages")
    public ResponseEntity<List<ChatMessage>> messages(
            @PathVariable
            @Positive(message = "会话 ID 必须大于 0")
            Long id) {
        if (!service.existsOwned(CurrentUser.id(),id)) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(
                chatMessageService.list(id)
        );
    }
}