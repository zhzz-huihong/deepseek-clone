package com.rh.deepseekserver.service;

import com.rh.deepseekserver.context.ContextBuilder;
import com.rh.deepseekserver.dto.ChatStreamEvent;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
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
import java.util.function.Supplier;

@Service
public class ChatService {

    private static final int INPUT_BUDGET = 6000;

    private final DeepSeekClient deepSeekClient;
    private final ChatMessageService messageService;
    private final ContextBuilder contextBuilder;
    private final ConversationService conversationService;
    private final ConversationStreamGuard streamGuard;
    private final RagChatOrchestrator ragChatOrchestrator;
    private final WebSearchService webSearchService;
    private final UserLlmConfigService userLlmConfigService;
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

    @Autowired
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
        this.deepSeekClient = deepSeekClient;
        this.messageService = messageService;
        this.contextBuilder = contextBuilder;
        this.conversationService = conversationService;
        this.streamGuard = streamGuard;
        this.ragChatOrchestrator = ragChatOrchestrator;
        this.webSearchService = webSearchService;
        this.userLlmConfigService = userLlmConfigService;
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
        return streamChatEventsWithPreparation(
                userId,
                conversationId,
                message,
                blockingRagPreparation,
                false,
                false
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
                () -> {
                    var ragPrepared = ragChatOrchestrator.prepare(
                            userId,
                            message,
                            ragEnabled,
                            topK
                    );
                    var webPrepared = (webSearchEnabled && webSearchService != null)
                            ? webSearchService.prepare(message, true, ragEnabled)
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
                },
                thinkingEnabled,
                ragEnabled
        );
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
            Supplier<RagInput> blockingRagPreparation,
            boolean thinkingEnabled,
            boolean ragEnabled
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

        return Flux.defer(() ->
                doStreamChat(
                        userId,
                        conversationId,
                        message,
                        blockingRagPreparation,
                        thinkingEnabled,
                        userApiKey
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
            Supplier<RagInput> blockingRagPreparation,
            boolean thinkingEnabled,
            String userApiKey
    ) {
        // 每个订阅独立维护缓冲区与最终状态
        StringBuilder buffer = new StringBuilder();
        StringBuilder reasoningBuffer = new StringBuilder();
        AtomicBoolean finalized = new AtomicBoolean(false);
        AtomicReference<Long> assistantMessageId =
                new AtomicReference<>();

        // 1. MyBatis 是阻塞式调用：查询历史，并在同一事务中创建本轮消息。
        Mono<ChatSession> session = Mono.fromCallable(() -> {
                    List<ChatMessage> history =
                            messageService.list(conversationId);
                    ChatMessage assistant =
                            messageService.startExchange(
                                    conversationId,
                                    message
                            );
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

        // 2. Embedding、Qdrant 和 MyBatis RAG 查询同样是阻塞式调用。
        // 必须在消息创建后执行，才能在检索失败时持久化 FAILED。
        Mono<PreparedRequest> preparedMessages =
                session.flatMap(chatSession ->
                        Mono.fromCallable(() -> {
                                    RagInput ragInput =
                                            blockingRagPreparation.get();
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
                                finalized,
                                "COMPLETED"
                        ).thenMany(Flux.empty())
                ))
                .onErrorResume(error ->
                        finalizeMessageMono(
                                assistantMessageId.get(),
                                buffer,
                                reasoningBuffer,
                                finalized,
                                "FAILED"
                        ).thenMany(Flux.error(error))
                )
                // 下游取消后无法等待响应式清理链完成，因此显式调度持久化。
                .doOnCancel(() -> finalizeMessageAsync(
                        assistantMessageId.get(),
                        buffer,
                        reasoningBuffer,
                        finalized,
                        "CANCELLED"
                ));
    }

    private Mono<Void> finalizeMessageMono(
            Long messageId,
            StringBuilder buffer,
            StringBuilder reasoningBuffer,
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
            AtomicBoolean finalized,
            String status
    ) {

        if (!finalized.compareAndSet(false, true)) {
            return;
        }

        try {
            if (reasoningBuffer.length() > 0) {
                messageService.update(
                        messageId,
                        buffer.toString(),
                        reasoningBuffer.toString(),
                        status
                );
            } else {
                messageService.update(
                        messageId,
                        buffer.toString(),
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
}
