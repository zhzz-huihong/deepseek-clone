
package com.rh.deepseekserver.service;

import com.rh.deepseekserver.llm.EmbeddingClient;
import com.rh.deepseekserver.config.EmbeddingProperties;
import com.rh.deepseekserver.entity.KnowledgeChunk;
import com.rh.deepseekserver.entity.KnowledgeDocument;
import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KnowledgeEmbeddingServiceTest {

    @Test
    void shouldEmbedChunksInBatches() {

        var documentService =
                mock(KnowledgeDocumentService.class);

        var chunkMapper =
                mock(KnowledgeChunkMapper.class);

        var embeddingClient =
                mock(EmbeddingClient.class);

        var properties = new EmbeddingProperties(
                "https://example.com",
                "test-key",
                "qwen3.7-text-embedding-flash",
                1024,
                20,
                60
        );

        var service = new KnowledgeEmbeddingService(
                documentService,
                chunkMapper,
                embeddingClient,
                properties
        );

        var document = new KnowledgeDocument();
        document.setId(1L);
        document.setUserId(10086L);
        document.setStatus("READY");

        when(documentService.get(10086L, 1L))
                .thenReturn(document);

        List<KnowledgeChunk> chunks =
                new ArrayList<>();

        for (int i = 0; i < 35; i++) {
            var chunk = new KnowledgeChunk();
            chunk.setId((long) i + 1);
            chunk.setDocumentId(1L);
            chunk.setUserId(10086L);
            chunk.setChunkIndex(i);
            chunk.setContent("测试文本 " + i);
            chunks.add(chunk);
        }

        when(chunkMapper.listOwned(10086L, 1L))
                .thenReturn(chunks);

        when(embeddingClient.embedBatch(anyList()))
                .thenAnswer(invocation -> {

                    List<String> texts =
                            invocation.getArgument(0);

                    return texts.stream()
                            .map(text -> new float[1024])
                            .toList();
                });

        var result =
                service.embedDocument(10086L, 1L);

        assertEquals(35, result.size());
        assertEquals(1L, result.get(0).chunkId());
        assertEquals(35L, result.get(34).chunkId());
        assertEquals(1024, result.get(0).vector().length);

        verify(embeddingClient, times(2))
                .embedBatch(anyList());

        verify(embeddingClient).embedBatch(
                argThat(list -> list.size() == 20)
        );

        verify(embeddingClient).embedBatch(
                argThat(list -> list.size() == 15)
        );
    }
}
