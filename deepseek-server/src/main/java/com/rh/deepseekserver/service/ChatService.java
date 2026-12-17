package com.rh.deepseekserver.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rh.deepseekserver.context.ContextBuilder;
import com.rh.deepseekserver.dto.ChatStreamEvent;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import com.rh.deepseekserver.rag.QueryRewriteService;
import com.rh.deepseekserver.rag.RagChatOrchestrator;
import com.rh.deepseekserver.rag.RagCitation;
import com.rh.deepseekserver.search.WebSearchCitation;
import com.rh.deepseekserver.search.WebSearchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

@Service
public class ChatService {

    private static final int INPUT_BUDGET = 6000;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final DeepSeekClient deepSeekClient;
    private final ChatMessageService messageService;
    private final ContextBuilder contextBuilder;
    private final ConversationService conversationService;
    private final ConversationStreamGuard streamGuard;
    private final RagChatOrchestrator ragChatOrchestrator;
    private final WebSearchService webSearchService;
    private final UserLlmConfigService userLlmConfigService;
    private final QueryRewriteService queryRewriteService;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatService.class);

    /**
     * 阻塞式 RAG / 联网搜索准备完成后交给聊天流程的数据。
     */
    public record RagInput(
            String instructions,
            String context,
            List<RagCitation> citations,
            List<WebSearchCitation> webCitations
    ) {
        public RagInput(String instructions, String context) {
            this(instructions, context, List.of(), List.of());
        }

        public RagInput(
                String instructions,
                String context,
                List<RagCitation> citations
        ) {
            this(instructions, context, citations, List.of());
        }

        public RagInput {
            citations = citations == null
                    ? List.of()
                    : List.copyOf(citations);
            webCitations = webCitations == null
                    ? List.of()
                    : List.copyOf(webCitations);
        }

        public static RagInput empty() {
            return new RagInput(null, null, List.of(), List.of());
        }
    }

    private record ChatSession(List<ChatMessage> history, String autoTitle) {}

    private record PreparedRequest(
            List<Map<String, String>> messages,
            List<RagCitation> citations,
            List<WebSearchCitation> webCitations,
            String autoTitle
    ) {}

    public ChatService(
            DeepSeekClient deepSeekClient,
            ChatMessageService messageService,
            ContextBuilder contextBuilder,
            ConversationService conversationService,
            ConversationStreamGuard streamGuard,
            RagChatOrchestrator ragChatOrchestrator
    ) {
        this(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                null
        );
    }

    public ChatService(
            DeepSeekClient deepSeekClient,
            ChatMessageService messageService,
            ContextBuilder contextBuilder,
            ConversationService conversationService,
            ConversationStreamGuard streamGuard,
            RagChatOrchestrator ragChatOrchestrator,
            WebSearchService webSearchService
    ) {
        this(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                webSearchService,
                null
        );
    }

    public ChatService(
            DeepSeekClient deepSeekClient,
            ChatMessageService messageService,
            ContextBuilder contextBuilder,
            ConversationService conversationService,
            ConversationStreamGuard streamGuard,
            RagChatOrchestrator ragChatOrchestrator,
            WebSearchService webSearchService,
            UserLlmConfigService userLlmConfigService
    ) {
        this(
                deepSeekClient,
                messageService,
                contextBuilder,
                conversationService,
                streamGuard,
                ragChatOrchestrator,
                webSearchService,
                userLlmConfigService,
                null
        );
    }

    @Autowired
    public ChatService(
            DeepSeekClient deepSeekClient,
            ChatMessageService messageService,
            ContextBuilder contextBuilder,
            ConversationService conversationService,
            ConversationStreamGuard streamGuard,
            RagChatOrchestrator ragChatOrchestrator,
            WebSearchService webSearchService,
            UserLlmConfigService userLlmConfigService,
            QueryRewriteService queryRewriteService
    ) {
        this.deepSeekClient = deepSeekClient;
        this.messageService = messageService;
        this.contextBuilder = contextBuilder;
        this.conversationService = conversationService;
        this.streamGuard = streamGuard;
        this.ragChatOrchestrator = ragChatOrchestrator;
        this.webSearchService = webSearchService;
        this.userLlmConfigService = userLlmConfigService;
        this.queryRewriteService = queryRewriteService;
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
                RagInput::empty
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
        return streamChat(
                userId,
                conversationId,
                message,
                () -> new RagInput(ragInstructions, ragContext)
        );
    }

    /**
     * 带阻塞式 RAG 准备过程的流式聊天入口。
     * Supplier 内可以调用同步的 Embedding、Qdrant 和 MyBatis 查询；
     * ChatService 会统一将它调度到 boundedElastic，调用方不要提前执行。
     */
    public Flux<String> streamChat(
            Long userId,
            Long conversationId,
            String message,
            Supplier<RagInput> blockingRagPreparation
    ) {
        Objects.requireNonNull(
                blockingRagPreparation,
                "RAG 准备过程不能为空"
        );
        return streamChatEventsWithPreparation(
                userId,
                conversationId,
                message,
                searchQuery -> blockingRagPreparation.get(),
                false,
                false,
                false,
                null
        )
                .filter(event -> "message".equals(event.name()))
                .map(event -> (String) event.data());
    }

    /**
     * Controller 使用的完整 SSE 业务事件流。
     */
    public Flux<ChatStreamEvent> streamChatEvents(
            Long userId,
            Long conversationId,
            String message,
            boolean ragEnabled,
            Integer topK
    ) {
        return streamChatEvents(
                userId,
                conversationId,
                message,
                ragEnabled,
                topK,
                false
        );
    }

    /**
     * Controller 使用的完整 SSE 业务事件流（支持深度思考模式）。
     */
    public Flux<ChatStreamEvent> streamChatEvents(
            Long userId,
            Long conversationId,
            String message,
            boolean ragEnabled,
            Integer topK,
            boolean thinkingEnabled
    ) {
        return streamChatEvents(
                userId,
                conversationId,
                message,
                ragEnabled,
                topK,
                thinkingEnabled,
                false
        );
    }

    /**
     * Controller 使用的完整 SSE 业务事件流（支持 RAG、深度思考与联网搜索）。
     */
    public Flux<ChatStreamEvent> streamChatEvents(
            Long userId,
            Long conversationId,
            String message,
            boolean ragEnabled,
            Integer topK,
            boolean thinkingEnabled,
            boolean webSearchEnabled
    ) {
        return streamChatEventsWithPreparation(
                userId,
                conversationId,
                message,
                buildRetrievalPreparation(userId, ragEnabled, topK, webSearchEnabled),
                thinkingEnabled,
                ragEnabled,
                webSearchEnabled,
                null
        );
    }

    /**
     * 编辑指定用户消息，截断该条及其之后的历史消息并重新流式生成。
     */
    public Flux<ChatStreamEvent> editAndStreamChatEvents(
            Long userId,
            Long conversationId,
            Long messageId,
            String newMessage,
            boolean ragEnabled,
            Integer topK,
            boolean thinkingEnabled,
            boolean webSearchEnabled
    ) {
        if (messageId == null || messageId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息ID不合法");
        }
        if (newMessage == null || newMessage.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息内容不能为空");
        }
        return streamChatEventsWithPreparation(
                userId,
                conversationId,
                newMessage.trim(),
                buildRetrievalPreparation(userId, ragEnabled, topK, webSearchEnabled),
                thinkingEnabled,
                ragEnabled,
                webSearchEnabled,
                messageId
        );
    }

    private Function<String, RagInput> buildRetrievalPreparation(
            Long userId,
            boolean ragEnabled,
            Integer topK,
            boolean webSearchEnabled
    ) {
        return searchQuery -> {
            var ragPrepared = ragChatOrchestrator.prepare(
                    userId,
                    searchQuery,
                    ragEnabled,
                    topK
            );
            var webPrepared = (webSearchEnabled && webSearchService != null)
                    ? webSearchService.prepare(searchQuery, true, ragEnabled)
                    : WebSearchService.PreparedWebSearch.disabled();

            String combinedInstructions = mergeInstructions(
                    ragPrepared.instructions(),
                    webPrepared.instructions()
            );
            String combinedContext = mergeContext(
                    ragPrepared.context().contextText(),
                    webPrepared.context().contextText()
            );

            return new RagInput(
                    combinedInstructions,
                    combinedContext,
                    ragPrepared.context().citations(),
                    webPrepared.context().citations()
            );
        };
    }

    private String mergeInstructions(String ragInstructions, String webInstructions) {
        boolean hasRag = ragInstructions != null && !ragInstructions.isBlank();
        boolean hasWeb = webInstructions != null && !webInstructions.isBlank();
        if (hasRag && hasWeb) {
            return ragInstructions.trim() + "\n\n" + webInstructions.trim();
        }
        if (hasWeb) {
            return webInstructions.trim();
        }
        return ragInstructions;
    }

    private String mergeContext(String ragContext, String webContext) {
        boolean hasRag = ragContext != null && !ragContext.isBlank();
        boolean hasWeb = webContext != null && !webContext.isBlank();
        if (hasRag && hasWeb) {
            return "【知识库参考资料】\n" + ragContext.trim()
                    + "\n\n【联网搜索结果】\n" + webContext.trim();
        }
        if (hasWeb) {
            return "【联网搜索结果】\n" + webContext.trim();
        }
        return ragContext;
    }

    private Flux<ChatStreamEvent> streamChatEventsWithPreparation(
            Long userId,
            Long conversationId,
            String message,
            Function<String, RagInput> blockingRagPreparation,
            boolean thinkingEnabled,
            boolean ragEnabled,
            boolean webSearchEnabled,
            Long editFromMessageId
    ) {
        // 注意：这里的 userId 必须来自已验证的 JWT 身份
        if (userId == null) {
            throw new IllegalArgumentException("用户ID 不能为空");
        }
        Objects.requireNonNull(
                blockingRagPreparation,
                "RAG 准备过程不能为空"
        );

        // 在返回 Flux 之前检查归属。
        // 适合由 MVC Controller 同步调用，以便返回 HTTP 404。
        if (!conversationService.existsOwned(userId, conversationId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "会话不存在"
            );
        }

        // 编辑模式：校验目标消息属于该会话且为用户消息
        if (editFromMessageId != null) {
            ChatMessage target = messageService.findInConversation(conversationId, editFromMessageId);
            if (target == null) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "要编辑的消息不存在"
                );
            }
            if (!"user".equalsIgnoreCase(target.getRole())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "仅支持编辑用户消息"
                );
            }
        }

        // 校验用户是否已配置自己的 API Key（未配置则返回 HTTP 428）
        String userApiKey = userLlmConfigService != null
                ? userLlmConfigService.requireApiKey(userId)
                : null;
        if (ragEnabled && userLlmConfigService != null) {
            userLlmConfigService.requireEmbeddingApiKey(userId);
        }

        // 在返回 Flux 前获取生成权，以便同步返回 409
        if (!streamGuard.tryAcquire(conversationId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "该会话正在生成回答，请稍后重试"
            );
        }

        boolean needsRetrieval = ragEnabled || webSearchEnabled;

        return Flux.defer(() ->
                doStreamChat(
                        userId,
                        conversationId,
                        message,
                        blockingRagPreparation,
                        thinkingEnabled,
                        needsRetrieval,
                        userApiKey,
                        editFromMessageId
                )
        ).doFinally(signal -> {
            streamGuard.release(conversationId);
        });
    }

    /**
     * 原有流式生成逻辑
     */
    private Flux<ChatStreamEvent> doStreamChat(
            Long userId,
            Long conversationId,
            String message,
            Function<String, RagInput> blockingRagPreparation,
            boolean thinkingEnabled,
            boolean needsRetrieval,
            String userApiKey,
            Long editFromMessageId
    ) {
        // 每个订阅独立维护缓冲区与最终状态
        StringBuilder buffer = new StringBuilder();
        StringBuilder reasoningBuffer = new StringBuilder();
        AtomicBoolean finalized = new AtomicBoolean(false);
        AtomicReference<Long> assistantMessageId =
                new AtomicReference<>();
        AtomicReference<List<RagCitation>> citationsRef =
                new AtomicReference<>(List.of());
        AtomicReference<List<WebSearchCitation>> webCitationsRef =
                new AtomicReference<>(List.of());

        // 1. MyBatis 是阻塞式调用：查询历史，并在同一事务中创建本轮消息（编辑模式会先截断目标及后续消息）。
        Mono<ChatSession> session = Mono.fromCallable(() -> {
                    List<ChatMessage> history;
                    ChatMessage assistant;
                    if (editFromMessageId != null) {
                        history = messageService.list(conversationId).stream()
                                .filter(m -> m.getId() != null && m.getId() < editFromMessageId)
                                .toList();
                        assistant = messageService.truncateAndStartExchange(
                                conversationId,
                                editFromMessageId,
                                message
                        );
                    } else {
                        history = messageService.list(conversationId);
                        assistant = messageService.startExchange(
                                conversationId,
                                message
                        );
                    }
                    assistantMessageId.set(assistant.getId());
                    String autoTitle = history.isEmpty()
                            ? conversationService.autoRenameIfDefault(
                                    userId,
                                    conversationId,
                                    message
                            )
                            : null;
                    return new ChatSession(history, autoTitle);
                })
                .subscribeOn(Schedulers.boundedElastic());

        // 2. 多轮 Query 改写 + Embedding、Qdrant 和 MyBatis RAG 查询均属于阻塞式调用。
        // 必须在消息创建后执行，才能在检索失败时持久化 FAILED。
        Mono<PreparedRequest> preparedMessages =
                session.flatMap(chatSession ->
                        Mono.fromCallable(() -> {
                                    String searchQuery = message;
                                    if (needsRetrieval
                                            && queryRewriteService != null
                                            && !chatSession.history().isEmpty()
                                            && userApiKey != null) {
                                        searchQuery = queryRewriteService.rewrite(
                                                chatSession.history(),
                                                message,
                                                userApiKey
                                        );
                                    }

                                    RagInput ragInput =
                                            blockingRagPreparation.apply(searchQuery);
                                    if (ragInput == null) {
                                        ragInput = RagInput.empty();
                                    }

                                    List<Map<String, String>> messages =
                                            contextBuilder.build(
                                            chatSession.history(),
                                            message,
                                            INPUT_BUDGET,
                                            ragInput.instructions(),
                                            ragInput.context()
                                    );
                                    return new PreparedRequest(
                                            messages,
                                            ragInput.citations(),
                                            ragInput.webCitations(),
                                            chatSession.autoTitle()
                                    );
                                })
                                .subscribeOn(Schedulers.boundedElastic())
                );

        // 3. DeepSeek WebClient 保持响应式流，不切换到 boundedElastic。
        Flux<ChatStreamEvent> generated = preparedMessages
                .flatMapMany(prepared -> {
                    citationsRef.set(prepared.citations());
                    webCitationsRef.set(prepared.webCitations());

                    Flux<ChatStreamEvent> titleEvent =
                            (prepared.autoTitle() == null || prepared.autoTitle().isBlank())
                                    ? Flux.empty()
                                    : Flux.just(ChatStreamEvent.title(
                                            prepared.autoTitle()
                                    ));

                    Flux<ChatStreamEvent> sources =
                            prepared.citations().isEmpty()
                                    ? Flux.empty()
                                    : Flux.just(ChatStreamEvent.sources(
                                            prepared.citations()
                                    ));

                    Flux<ChatStreamEvent> webSources =
                            prepared.webCitations().isEmpty()
                                    ? Flux.empty()
                                    : Flux.just(ChatStreamEvent.webSources(
                                            prepared.webCitations()
                                    ));

                    Flux<ChatStreamEvent> content;
                    if (userApiKey != null) {
                        content = deepSeekClient.streamChat(prepared.messages(), thinkingEnabled, userApiKey)
                                .flatMapIterable(chunk -> {
                                    List<ChatStreamEvent> events = new ArrayList<>(2);
                                    if (thinkingEnabled && chunk.hasReasoning()) {
                                        reasoningBuffer.append(chunk.reasoning());
                                        events.add(ChatStreamEvent.reasoning(chunk.reasoning()));
                                    }
                                    if (chunk.hasContent()) {
                                        buffer.append(chunk.content());
                                        events.add(ChatStreamEvent.message(chunk.content()));
                                    }
                                    return events;
                                });
                    } else if (thinkingEnabled) {
                        content = deepSeekClient.streamChat(prepared.messages(), true)
                                .flatMapIterable(chunk -> {
                                    List<ChatStreamEvent> events = new ArrayList<>(2);
                                    if (chunk.hasReasoning()) {
                                        reasoningBuffer.append(chunk.reasoning());
                                        events.add(ChatStreamEvent.reasoning(chunk.reasoning()));
                                    }
                                    if (chunk.hasContent()) {
                                        buffer.append(chunk.content());
                                        events.add(ChatStreamEvent.message(chunk.content()));
                                    }
                                    return events;
                                });
                    } else {
                        content = deepSeekClient.streamChat(prepared.messages())
                                .doOnNext(buffer::append)
                                .map(ChatStreamEvent::message);
                    }

                    return Flux.concat(titleEvent, sources, webSources, content);
                });

        // 4. 完成时先持久化 COMPLETED，再向下游发送完成信号。
        // 失败时先持久化 FAILED，再将原错误交给 Controller 转成 SSE error。
        return generated
                .concatWith(Flux.defer(() ->
                        finalizeMessageMono(
                                assistantMessageId.get(),
                                buffer,
                                reasoningBuffer,
                                citationsRef.get(),
                                webCitationsRef.get(),
                                finalized,
                                "COMPLETED"
                        ).thenMany(Flux.empty())
                ))
                .onErrorResume(error ->
                        finalizeMessageMono(
                                assistantMessageId.get(),
                                buffer,
                                reasoningBuffer,
                                citationsRef.get(),
                                webCitationsRef.get(),
                                finalized,
                                "FAILED"
                        ).thenMany(Flux.error(error))
                )
                // 下游取消后无法等待响应式清理链完成，因此显式调度持久化。
                .doOnCancel(() -> finalizeMessageAsync(
                        assistantMessageId.get(),
                        buffer,
                        reasoningBuffer,
                        citationsRef.get(),
                        webCitationsRef.get(),
                        finalized,
                        "CANCELLED"
                ));
    }

    private Mono<Void> finalizeMessageMono(
            Long messageId,
            StringBuilder buffer,
            StringBuilder reasoningBuffer,
            List<RagCitation> citations,
            List<WebSearchCitation> webCitations,
            AtomicBoolean finalized,
            String status) {

        if (messageId == null) {
            return Mono.empty();
        }

        return Mono.fromRunnable(() ->
                        finalizeMessage(
                                messageId,
                                buffer,
                                reasoningBuffer,
                                citations,
                                webCitations,
                                finalized,
                                status
                        ))
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    private void finalizeMessageAsync(
            Long messageId,
            StringBuilder buffer,
            StringBuilder reasoningBuffer,
            List<RagCitation> citations,
            List<WebSearchCitation> webCitations,
            AtomicBoolean finalized,
            String status) {

        if (messageId == null) {
            return;
        }

        Schedulers.boundedElastic().schedule(() ->
                finalizeMessage(
                        messageId,
                        buffer,
                        reasoningBuffer,
                        citations,
                        webCitations,
                        finalized,
                        status
                ));
    }

    /**
     * 保证同一次生成最多执行一次最终状态更新
     */
    private void finalizeMessage(
            Long messageId,
            StringBuilder buffer,
            StringBuilder reasoningBuffer,
            List<RagCitation> citations,
            List<WebSearchCitation> webCitations,
            AtomicBoolean finalized,
            String status
    ) {

        if (!finalized.compareAndSet(false, true)) {
            return;
        }

        try {
            String content = buffer.toString();
            String reasoning = reasoningBuffer.length() > 0 ? reasoningBuffer.toString() : null;
            String sourcesJson = serializeRagCitations(citations, content);
            String webSourcesJson = serializeWebCitations(webCitations);

            if (sourcesJson != null || webSourcesJson != null) {
                messageService.update(
                        messageId,
                        content,
                        reasoning,
                        sourcesJson,
                        webSourcesJson,
                        status
                );
            } else if (reasoning != null) {
                messageService.update(
                        messageId,
                        content,
                        reasoning,
                        status
                );
            } else {
                messageService.update(
                        messageId,
                        content,
                        status
                );
            }
        } catch (Exception e) {
            log.error(
                    "AI 消息状态更新失败，messageId={}, status={}",
                    messageId,
                    status,
                    e
            );
        }
    }

    private String serializeRagCitations(List<RagCitation> citations, String content) {
        if (citations == null || citations.isEmpty()) {
            return null;
        }
        List<RagCitation> toSave = citations;
        if (content != null && !content.isBlank()) {
            List<RagCitation> cited = citations.stream()
                    .filter(c -> c.citation() != null && content.contains(c.citation()))
                    .toList();
            if (!cited.isEmpty()) {
                toSave = cited;
            }
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(toSave);
        } catch (JsonProcessingException e) {
            log.warn("序列化知识库引用来源失败", e);
            return null;
        }
    }

    private String serializeWebCitations(List<WebSearchCitation> webCitations) {
        if (webCitations == null || webCitations.isEmpty()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(webCitations);
        } catch (JsonProcessingException e) {
            log.warn("序列化联网搜索来源失败", e);
            return null;
        }
    }
}
