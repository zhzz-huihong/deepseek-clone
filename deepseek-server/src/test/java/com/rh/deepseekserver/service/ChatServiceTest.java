package com.rh.deepseekserver.service;

import com.rh.deepseekserver.context.ContextBuilder;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import com.rh.deepseekserver.rag.RagChatOrchestrator;
import com.rh.deepseekserver.rag.RagContext;
import com.rh.deepseekserver.rag.RagSource;
import com.rh.deepseekserver.search.WebSearchCitation;
import com.rh.deepseekserver.search.WebSearchContext;
import com.rh.deepseekserver.search.WebSearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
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
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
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
    private RagChatOrchestrator ragChatOrchestrator;
    private WebSearchService webSearchService;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        deepSeekClient = mock(DeepSeekClient.class);
        messageService = mock(ChatMessageService.class);
        contextBuilder = mock(ContextBuilder.class);
        conversationService = mock(ConversationService.class);
        streamGuard = mock(ConversationStreamGuard.class);
        ragChatOrchestrator = mock(RagChatOrchestrator.class);
        webSearchService = mock(WebSearchService.class);

        chatService = new ChatService(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                webSearchService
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

    @Test
    void shouldEmitSourcesBeforeAssistantContent() {
        RagSource source = new RagSource(
                7L,
                70L,
                0,
                0.88,
                "[1]",
                "知识库正文"
        );
        RagContext ragContext = new RagContext(
                "[1] 知识库正文",
                List.of(source)
        );
        when(ragChatOrchestrator.prepare(
                1L,
                "问题",
                true,
                5
        )).thenReturn(new RagChatOrchestrator.RagPreparedChat(
                true,
                "根据资料回答",
                ragContext
        ));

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
                .thenReturn(Flux.just("回答"));

        var events = chatService.streamChatEvents(
                        1L,
                        10L,
                        "问题",
                        true,
                        5
                )
                .collectList()
                .block();

        assertEquals(2, events.size());
        assertEquals("sources", events.get(0).name());
        assertEquals("message", events.get(1).name());
        assertEquals("回答", events.get(1).data());
        verify(messageService).update(
                eq(99L),
                eq("回答"),
                isNull(),
                contains("\"documentId\":7"),
                isNull(),
                eq("COMPLETED")
        );
    }

    @Test
    void shouldEmitReasoningAndPersistReasoningContentWhenThinkingEnabled() {
        when(ragChatOrchestrator.prepare(
                1L,
                "问题",
                false,
                5
        )).thenReturn(new RagChatOrchestrator.RagPreparedChat(
                false,
                null,
                RagContext.empty()
        ));

        List<Map<String, String>> modelMessages = List.of(
                Map.of("role", "user", "content", "问题")
        );
        when(contextBuilder.build(
                anyList(),
                anyString(),
                anyInt(),
                isNull(),
                anyString()
        )).thenReturn(modelMessages);
        when(deepSeekClient.streamChat(modelMessages, true))
                .thenReturn(Flux.just(
                        new DeepSeekClient.StreamChunk("先分析", ""),
                        new DeepSeekClient.StreamChunk("再推导", ""),
                        new DeepSeekClient.StreamChunk("", "最终答案")
                ));

        var events = chatService.streamChatEvents(
                        1L,
                        10L,
                        "问题",
                        false,
                        5,
                        true
                )
                .collectList()
                .block();

        assertEquals(3, events.size());
        assertEquals("reasoning", events.get(0).name());
        assertEquals("先分析", events.get(0).data());
        assertEquals("reasoning", events.get(1).name());
        assertEquals("再推导", events.get(1).data());
        assertEquals("message", events.get(2).name());
        assertEquals("最终答案", events.get(2).data());
        verify(messageService).update(99L, "最终答案", "先分析再推导", "COMPLETED");
    }

    @Test
    void shouldEmitWebSourcesBeforeAssistantContentWhenWebSearchEnabled() {
        when(ragChatOrchestrator.prepare(
                1L,
                "问题",
                false,
                5
        )).thenReturn(new RagChatOrchestrator.RagPreparedChat(
                false,
                null,
                RagContext.empty()
        ));

        WebSearchCitation citation = new WebSearchCitation(
                "[1]",
                "DeepSeek 官网",
                "https://www.deepseek.com/",
                "最新公告",
                "deepseek.com"
        );
        when(webSearchService.prepare("问题", true, false))
                .thenReturn(new WebSearchService.PreparedWebSearch(
                        true,
                        "联网搜索指令",
                        new WebSearchContext("[1] DeepSeek 官网", List.of(citation))
                ));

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
                .thenReturn(Flux.just("联网回答"));

        var events = chatService.streamChatEvents(
                        1L,
                        10L,
                        "问题",
                        false,
                        5,
                        false,
                        true
                )
                .collectList()
                .block();

        assertEquals(2, events.size());
        assertEquals("web_sources", events.get(0).name());
        assertEquals("message", events.get(1).name());
        assertEquals("联网回答", events.get(1).data());
        verify(messageService).update(
                eq(99L),
                eq("联网回答"),
                isNull(),
                isNull(),
                contains("\"title\":\"DeepSeek 官网\""),
                eq("COMPLETED")
        );
    }

    @Test
    void shouldEmitAutoTitleEventOnFirstMessage() {
        when(ragChatOrchestrator.prepare(
                1L,
                "问题",
                false,
                5
        )).thenReturn(new RagChatOrchestrator.RagPreparedChat(
                false,
                null,
                RagContext.empty()
        ));
        when(conversationService.autoRenameIfDefault(1L, 10L, "问题"))
                .thenReturn("问题");

        List<Map<String, String>> modelMessages = List.of(
                Map.of("role", "user", "content", "问题")
        );
        when(contextBuilder.build(
                anyList(),
                anyString(),
                anyInt(),
                isNull(),
                anyString()
        )).thenReturn(modelMessages);
        when(deepSeekClient.streamChat(modelMessages))
                .thenReturn(Flux.just("好的"));

        var events = chatService.streamChatEvents(
                        1L,
                        10L,
                        "问题",
                        false,
                        5
                )
                .collectList()
                .block();

        assertEquals(2, events.size());
        assertEquals("title", events.get(0).name());
        assertEquals("问题", events.get(0).data());
        assertEquals("message", events.get(1).name());
        assertEquals("好的", events.get(1).data());
    }

    @Test
    void shouldRejectWith428WhenUserApiKeyNotConfigured() {
        UserLlmConfigService llmConfigService = mock(UserLlmConfigService.class);
        when(llmConfigService.requireApiKey(1L))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.PRECONDITION_REQUIRED,
                        "请先配置您自己的 DeepSeek API Key"
                ));

        ChatService serviceWithKeyCheck = new ChatService(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                webSearchService,
                llmConfigService
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> serviceWithKeyCheck.streamChatEvents(1L, 10L, "问题", false, 5)
        );

        assertEquals(HttpStatus.PRECONDITION_REQUIRED, ex.getStatusCode());
        verify(streamGuard, never()).tryAcquire(10L);
    }

    @Test
    void shouldPassUserApiKeyToDeepSeekClient() {
        UserLlmConfigService llmConfigService = mock(UserLlmConfigService.class);
        when(llmConfigService.requireApiKey(1L)).thenReturn("sk-user-key-123");

        ChatService serviceWithKeyCheck = new ChatService(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                webSearchService,
                llmConfigService
        );

        when(ragChatOrchestrator.prepare(1L, "问题", false, 5))
                .thenReturn(new RagChatOrchestrator.RagPreparedChat(false, null, RagContext.empty()));

        List<Map<String, String>> modelMessages = List.of(
                Map.of("role", "user", "content", "问题")
        );
        when(contextBuilder.build(anyList(), anyString(), anyInt(), isNull(), anyString()))
                .thenReturn(modelMessages);
        when(deepSeekClient.streamChat(modelMessages, false, "sk-user-key-123"))
                .thenReturn(Flux.just(new DeepSeekClient.StreamChunk("", "收到")));

        var events = serviceWithKeyCheck.streamChatEvents(1L, 10L, "问题", false, 5)
                .collectList()
                .block();

        assertEquals(1, events.size());
        assertEquals("message", events.get(0).name());
        assertEquals("收到", events.get(0).data());
        verify(deepSeekClient).streamChat(modelMessages, false, "sk-user-key-123");
    }

    @Test
    void shouldRejectWith428WhenRagEnabledAndEmbeddingApiKeyMissing() {
        UserLlmConfigService llmConfigService = mock(UserLlmConfigService.class);
        when(llmConfigService.requireApiKey(1L)).thenReturn("sk-user-key-123");
        when(llmConfigService.requireEmbeddingApiKey(1L))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.PRECONDITION_REQUIRED,
                        "请先配置您的向量模型 API Key"
                ));

        ChatService serviceWithKeyCheck = new ChatService(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                webSearchService,
                llmConfigService
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> serviceWithKeyCheck.streamChatEvents(1L, 10L, "问题", true, 5)
        );

        assertEquals(HttpStatus.PRECONDITION_REQUIRED, ex.getStatusCode());
        verify(streamGuard, never()).tryAcquire(10L);
    }

    @Test
    void shouldTruncateAndRegenerateWhenEditingUserMessage() {
        ChatMessage priorUser = new ChatMessage();
        priorUser.setId(50L);
        priorUser.setRole("user");
        priorUser.setContent("第一轮问题");

        ChatMessage targetUser = new ChatMessage();
        targetUser.setId(52L);
        targetUser.setRole("user");
        targetUser.setContent("旧的第二轮问题");

        ChatMessage newAssistant = new ChatMessage();
        newAssistant.setId(100L);

        when(messageService.findInConversation(10L, 52L)).thenReturn(targetUser);
        when(messageService.list(10L)).thenReturn(List.of(priorUser, targetUser));
        when(messageService.truncateAndStartExchange(10L, 52L, "修改后的问题"))
                .thenReturn(newAssistant);
        when(ragChatOrchestrator.prepare(1L, "修改后的问题", false, 5))
                .thenReturn(new RagChatOrchestrator.RagPreparedChat(false, null, RagContext.empty()));

        List<Map<String, String>> modelMessages = List.of(
                Map.of("role", "user", "content", "修改后的问题")
        );
        when(contextBuilder.build(anyList(), eq("修改后的问题"), anyInt(), isNull(), anyString()))
                .thenReturn(modelMessages);
        when(deepSeekClient.streamChat(modelMessages))
                .thenReturn(Flux.just("新回答"));

        var events = chatService.editAndStreamChatEvents(
                        1L, 10L, 52L, "修改后的问题", false, 5, false, false
                )
                .collectList()
                .block();

        assertEquals(1, events.size());
        assertEquals("新回答", events.get(0).data());
        verify(messageService).truncateAndStartExchange(10L, 52L, "修改后的问题");
        verify(messageService).update(100L, "新回答", "COMPLETED");
    }

    @Test
    void shouldRejectEditingAssistantMessage() {
        ChatMessage assistantMsg = new ChatMessage();
        assistantMsg.setId(53L);
        assistantMsg.setRole("assistant");
        when(messageService.findInConversation(10L, 53L)).thenReturn(assistantMsg);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> chatService.editAndStreamChatEvents(1L, 10L, 53L, "改一下", false, 5, false, false)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(streamGuard, never()).tryAcquire(10L);
    }
}
