package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KeywordSearchServiceTest {

    @Test
    void shouldRankExactTermsAndChineseKeywordsWithBm25() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        when(mapper.listIndexedByUser(1L)).thenReturn(List.of(
                new KnowledgeChunkMapper.IndexedChunk(
                        101L, 1L, 0,
                        "天穹遥感平台支持影像订阅管理与风险辅助看板统计。",
                        "遥感说明.pdf"
                ),
                new KnowledgeChunkMapper.IndexedChunk(
                        102L, 1L, 1,
                        "影像数据接入模块支持 GF-2 和 Sentinel-2 卫星数据，文件规范遵循 v1.0 标准。",
                        "遥感说明.pdf"
                ),
                new KnowledgeChunkMapper.IndexedChunk(
                        103L, 2L, 0,
                        "普通办公审批流程与财务报销制度说明。",
                        "行政手册.pdf"
                )
        ));

        KeywordSearchService service = new KeywordSearchService(mapper);

        var results = service.search(1L, "GF-2 影像数据接入遵循哪个版本规范？", 5);

        assertFalse(results.isEmpty());
        assertEquals(102L, results.get(0).chunkId());
        assertEquals("遥感说明.pdf", results.get(0).filename());
    }
}
