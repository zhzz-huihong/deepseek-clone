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

    @Test
    void shouldOrderSameDocumentChunksByChunkIndexAscending() {
        KnowledgeVectorService vectorService = mock(KnowledgeVectorService.class);
        RagProperties properties = new RagProperties(true, 5, 10, 500, 0.3);
        RagRetrievalService service = new RagRetrievalService(
                vectorService,
                properties,
                new TokenEstimator()
        );

        when(vectorService.search(1L, "功能模块", 15))
                .thenReturn(List.of(
                        result(2L, 22L, 2, 0.92, "片段二内容"),
                        result(2L, 20L, 0, 0.85, "片段零内容"),
                        result(2L, 21L, 1, 0.80, "片段一内容")
                ));

        RagContext context = service.retrieve(1L, "功能模块", 5);

        assertEquals(3, context.sources().size());
        assertEquals(0, context.sources().get(0).chunkIndex());
        assertEquals(1, context.sources().get(1).chunkIndex());
        assertEquals(2, context.sources().get(2).chunkIndex());
        assertTrue(context.contextText().indexOf("片段零内容") < context.contextText().indexOf("片段一内容"));
        assertTrue(context.contextText().indexOf("片段一内容") < context.contextText().indexOf("片段二内容"));
    }

    @Test
    void shouldFuseVectorAndKeywordResultsWithRrf() {
        KnowledgeVectorService vectorService = mock(KnowledgeVectorService.class);
        KeywordSearchService keywordService = mock(KeywordSearchService.class);
        RagProperties properties = new RagProperties(true, 2, 10, 500, 0.3, true, true);
        RagRetrievalService service = new RagRetrievalService(
                vectorService,
                properties,
                new TokenEstimator(),
                keywordService
        );

        when(vectorService.search(1L, "GF-2 接入规范", 6))
                .thenReturn(List.of(
                        result(10L, 101L, 0, 0.85, "向量第一段"),
                        result(11L, 102L, 0, 0.80, "向量和关键词双命中段")
                ));
        when(keywordService.search(1L, "GF-2 接入规范", 6))
                .thenReturn(List.of(
                        result(11L, 102L, 0, 9.5, "向量和关键词双命中段"),
                        result(12L, 103L, 0, 6.0, "纯关键词精确命中段")
                ));

        RagContext context = service.retrieve(1L, "GF-2 接入规范", 2);

        assertEquals(2, context.sources().size());
        // 双命中片段 102L 的 RRF 得分最高，排在首位
        assertEquals(102L, context.sources().get(0).chunkId());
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
