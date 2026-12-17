
package com.rh.deepseekserver.service;

import com.rh.deepseekserver.llm.EmbeddingClient;
import com.rh.deepseekserver.config.EmbeddingProperties;
import com.rh.deepseekserver.dto.ChunkEmbedding;
import com.rh.deepseekserver.entity.KnowledgeChunk;
import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final UserLlmConfigService userLlmConfigService;

    public KnowledgeEmbeddingService(
            KnowledgeDocumentService documentService,
            KnowledgeChunkMapper chunkMapper,
            EmbeddingClient embeddingClient,
            EmbeddingProperties properties
    ) {
        this(documentService, chunkMapper, embeddingClient, properties, null);
    }

    @Autowired
    public KnowledgeEmbeddingService(
            KnowledgeDocumentService documentService,
            KnowledgeChunkMapper chunkMapper,
            EmbeddingClient embeddingClient,
            EmbeddingProperties properties,
            UserLlmConfigService userLlmConfigService
    ) {
        this.documentService = documentService;
        this.chunkMapper = chunkMapper;
        this.embeddingClient = embeddingClient;
        this.properties = properties;
        this.userLlmConfigService = userLlmConfigService;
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

        // 2. 必须先完成 Day 2 文本处理（允许对已索引文档重新生成向量）
        if (!"READY".equals(document.getStatus())
                && !"INDEXED".equals(document.getStatus())) {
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

        String embeddingApiKey = userLlmConfigService != null
                ? userLlmConfigService.requireEmbeddingApiKey(userId)
                : null;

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

            // 5. 调用向量模型（优先使用当前用户配置的 Key）
            List<float[]> vectors = embeddingApiKey != null
                    ? embeddingClient.embedBatch(texts, embeddingApiKey)
                    : embeddingClient.embedBatch(texts);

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
     * 用户问题向量化（兼容旧调用）。
     */
    public float[] embedQuery(String question) {
        return embedQuery(null, question);
    }

    /**
     * 使用当前用户配置的向量模型 Key 进行问题向量化。
     */
    public float[] embedQuery(Long userId, String question) {

        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException(
                    "问题不能为空");
        }

        if (userLlmConfigService != null && userId != null) {
            String embeddingApiKey = userLlmConfigService.requireEmbeddingApiKey(userId);
            return embeddingClient.embed(question.trim(), embeddingApiKey);
        }

        return embeddingClient.embed(question.trim());
    }
}
