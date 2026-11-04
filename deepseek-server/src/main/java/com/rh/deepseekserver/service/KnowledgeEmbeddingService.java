
package com.rh.deepseekserver.service;

import com.rh.deepseekserver.llm.EmbeddingClient;
import com.rh.deepseekserver.config.EmbeddingProperties;
import com.rh.deepseekserver.dto.ChunkEmbedding;
import com.rh.deepseekserver.entity.KnowledgeChunk;
import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Service
public class KnowledgeEmbeddingService {

    private final KnowledgeDocumentService documentService;
    private final KnowledgeChunkMapper chunkMapper;
    private final EmbeddingClient embeddingClient;
    private final EmbeddingProperties properties;

    public KnowledgeEmbeddingService(
            KnowledgeDocumentService documentService,
            KnowledgeChunkMapper chunkMapper,
            EmbeddingClient embeddingClient,
            EmbeddingProperties properties
    ) {
        this.documentService = documentService;
        this.chunkMapper = chunkMapper;
        this.embeddingClient = embeddingClient;
        this.properties = properties;
    }

    /**
     * 对当前用户的指定文档进行向量化。
     *
     * Day 3：只生成向量，不写数据库。
     */
    public List<ChunkEmbedding> embedDocument(
            Long userId,
            Long documentId
    ) {
        // 1. 验证文档归属
        var document = documentService.get(
                userId, documentId);

        // 2. 必须先完成 Day 2 文本处理
        if (!"READY".equals(document.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档尚未完成文本解析");
        }

        // 3. 获取当前用户的所有分块
        List<KnowledgeChunk> chunks =
                chunkMapper.listOwned(userId, documentId);

        if (chunks.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档没有可向量化的文本分块");
        }

        List<ChunkEmbedding> result =
                new ArrayList<>(chunks.size());

        int batchSize = properties.batchSize();

        // 4. 按批次调用 Embedding API
        for (int start = 0;
             start < chunks.size();
             start += batchSize) {

            int end = Math.min(
                    start + batchSize,
                    chunks.size()
            );

            List<KnowledgeChunk> batch =
                    chunks.subList(start, end);

            List<String> texts = batch.stream()
                    .map(KnowledgeChunk::getContent)
                    .toList();

            // 5. 调用 Qwen Embedding
            List<float[]> vectors =
                    embeddingClient.embedBatch(texts);

            if (vectors.size() != batch.size()) {
                throw new IllegalStateException(
                        "向量数量与 Chunk 数量不一致");
            }

            // 6. 将向量关联回原始 Chunk
            for (int i = 0; i < batch.size(); i++) {

                KnowledgeChunk chunk = batch.get(i);

                ChunkEmbedding embedding =
                        new ChunkEmbedding(
                                chunk.getId(),
                                chunk.getDocumentId(),
                                chunk.getUserId(),
                                chunk.getChunkIndex(),
                                vectors.get(i)
                        );

                result.add(embedding);
            }
        }

        return result;
    }

    /**
     * 用户问题向量化。
     *
     * Day 5 的 RAG 检索将使用这个方法。
     */
    public float[] embedQuery(String question) {

        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException(
                    "问题不能为空");
        }

        return embeddingClient.embed(question.trim());
    }
}
