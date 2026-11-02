package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.mapper.ChatMessageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChatMessageServiceTest {

    @Mock
    private ChatMessageMapper mapper;

    private ChatMessageService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new ChatMessageService(mapper);
    }

    @Test
    void shouldSaveUserMessage() {
        when(mapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage message = invocation.getArgument(0);
            message.setId(100L);
            return 1;
        });

        ChatMessage result = service.save(
                1L, "user", "你好", "COMPLETED"
        );

        assertEquals(100L, result.getId());
        assertEquals(1L, result.getConversationId());
        assertEquals("user", result.getRole());
        assertEquals("你好", result.getContent());
        assertEquals("COMPLETED", result.getStatus());

        verify(mapper, times(1)).insert(any(ChatMessage.class));
    }

    @Test
    void shouldUpdateAssistantToCompleted() {
        when(mapper.updateContentAndStatus(
                100L, "AI 回答", "COMPLETED"
        )).thenReturn(1);

        service.update(100L, "AI 回答", "COMPLETED");

        verify(mapper).updateContentAndStatus(
                100L, "AI 回答", "COMPLETED"
        );
    }

    @Test
    void shouldUpdateAssistantToCancelled() {
        when(mapper.updateContentAndStatus(
                100L, "部分回答", "CANCELLED"
        )).thenReturn(1);

        service.update(100L, "部分回答", "CANCELLED");

        verify(mapper).updateContentAndStatus(
                100L, "部分回答", "CANCELLED"
        );
    }

    @Test
    void shouldThrowWhenUpdateFails() {
        when(mapper.updateContentAndStatus(
                anyLong(), anyString(), anyString()
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> service.update(999L, "内容", "COMPLETED")
        );
    }
}