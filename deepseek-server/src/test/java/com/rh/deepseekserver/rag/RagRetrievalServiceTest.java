package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.config.RagProperties;
import com.rh.deepseekserver.context.TokenEstimator;
import com.rh.deepseekserver.service.KnowledgeVectorService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagRetrievalServiceTest {

    @Test
    void shouldFilterByScoreAndLimitSources() {
        KnowledgeVectorService vectorService =
                mock(KnowledgeVectorService.class);
        RagProperties properties = new RagProperties(
                true,
                2,
                10,
                200,
                0.5
        );
        RagRetrievalService service = new RagRetrievalService(
                vectorService,
                properties,
                new TokenEstimator()
        );

        when(vectorService.search(1L, "问题", 6))
                .thenReturn(List.of(
                        result(10L, 101L, 0, 0.9, "第一段资料"),
                        result(10L, 102L, 1, 0.4, "低分资料"),
                        result(11L, 103L, 0, 0.8, "第二段资料"),
                        result(12L, 104L, 0, 0.7, "超过 topK")
                ));

        RagContext context = service.retrieve(1L, "问题", 2);

        assertEquals(2, context.sources().size());
        assertEquals("[1]", context.sources().get(0).citation());
        assertEquals(103L, context.sources().get(1).chunkId());
        assertTrue(context.contextText().contains("第一段资料"));
        assertTrue(context.contextText().contains("第二段资料"));
        verify(vectorService).search(1L, "问题", 6);
    }

    @Test
    void shouldRejectWhenRagIsDisabled() {
        RagRetrievalService service = new RagRetrievalService(
                mock(KnowledgeVectorService.class),
                new RagProperties(false, 5, 10, 200, 0.3),
                new TokenEstimator()
        );

        assertThrows(
                ResponseStatusException.class,
                () -> service.retrieve(1L, "问题", 5)
        );
    }

    private KnowledgeVectorService.SearchResult result(
            Long documentId,
            Long chunkId,
            Integer chunkIndex,
            double score,
            String content
    ) {
        return new KnowledgeVectorService.SearchResult(
                documentId,
                chunkId,
                chunkIndex,
                score,
                content
        );
    }
}
