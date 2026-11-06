package com.rh.deepseekserver.service;

import com.rh.deepseekserver.context.ContextBuilder;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatServiceTest {

    private DeepSeekClient deepSeekClient;
    private ChatMessageService messageService;
    private ContextBuilder contextBuilder;
    private ConversationService conversationService;
    private ConversationStreamGuard streamGuard;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        deepSeekClient = mock(DeepSeekClient.class);
        messageService = mock(ChatMessageService.class);
        contextBuilder = mock(ContextBuilder.class);
        conversationService = mock(ConversationService.class);
        streamGuard = mock(ConversationStreamGuard.class);

        chatService = new ChatService(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard
        );

        when(conversationService.existsOwned(1L, 10L))
                .thenReturn(true);
        when(streamGuard.tryAcquire(10L)).thenReturn(true);
        when(messageService.list(10L)).thenReturn(List.of());

        ChatMessage assistant = new ChatMessage();
        assistant.setId(99L);
        when(messageService.startExchange(10L, "问题"))
                .thenReturn(assistant);
    }

    @Test
    void shouldRunBlockingRagOnBoundedElasticAndCompleteMessage() {
        AtomicReference<String> ragThread = new AtomicReference<>();
        List<Map<String, String>> modelMessages = List.of(
                Map.of("role", "user", "content", "问题")
        );

        when(contextBuilder.build(
                anyList(),
                anyString(),
                anyInt(),
                anyString(),
                anyString()
        )).thenReturn(modelMessages);
        when(deepSeekClient.streamChat(modelMessages))
                .thenReturn(Flux.just("答", "案"));

        List<String> chunks = chatService.streamChat(
                        1L,
                        10L,
                        "问题",
                        () -> {
                            ragThread.set(Thread.currentThread().getName());
                            return new ChatService.RagInput(
                                    "根据资料回答",
                                    "知识库资料"
                            );
                        }
                )
                .collectList()
                .block();

        assertEquals(List.of("答", "案"), chunks);
        assertTrue(ragThread.get().contains("boundedElastic"));
        verify(messageService).update(99L, "答案", "COMPLETED");
        verify(messageService, never()).update(99L, "答案", "FAILED");
        verify(streamGuard).release(10L);
    }

    @Test
    void shouldPersistFailedBeforePropagatingRagError() {
        IllegalStateException retrievalError =
                new IllegalStateException("Qdrant unavailable");

        IllegalStateException actual = assertThrows(
                IllegalStateException.class,
                () -> chatService.streamChat(
                                1L,
                                10L,
                                "问题",
                                () -> {
                                    throw retrievalError;
                                }
                        )
                        .collectList()
                        .block()
        );

        assertEquals(retrievalError, actual);
        var ordered = inOrder(messageService);
        ordered.verify(messageService).startExchange(10L, "问题");
        ordered.verify(messageService).update(99L, "", "FAILED");
        verify(deepSeekClient, never()).streamChat(anyList());
        verify(contextBuilder, never()).build(
                anyList(),
                anyString(),
                anyInt(),
                isNull(),
                isNull()
        );
        verify(streamGuard).release(10L);
    }
}
