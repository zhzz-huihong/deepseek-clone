package com.rh.deepseekserver.rag;

import org.springframework.stereotype.Service;

@Service
public class RagChatOrchestrator {

    private final RagRetrievalService retrievalService;
    private final RagPromptBuilder promptBuilder;

    public RagChatOrchestrator(
            RagRetrievalService retrievalService,
            RagPromptBuilder promptBuilder
    ) {
        this.retrievalService = retrievalService;
        this.promptBuilder = promptBuilder;
    }

    public RagPreparedChat prepare(
            Long userId,
            String question,
            boolean ragEnabled,
            Integer topK
    ) {
        if (!ragEnabled) {
            return RagPreparedChat.disabled();
        }

        RagContext context = retrievalService.retrieve(
                userId,
                question,
                topK
        );
        return new RagPreparedChat(
                true,
                promptBuilder.buildInstructions(context),
                context
        );
    }

    public record RagPreparedChat(
            boolean ragEnabled,
            String instructions,
            RagContext context
    ) {
        public static RagPreparedChat disabled() {
            return new RagPreparedChat(
                    false,
                    null,
                    RagContext.empty()
            );
        }
    }
}
