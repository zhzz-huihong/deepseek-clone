
package com.rh.deepseekserver.service;

import com.rh.deepseekserver.dto.ChunkEmbedding;
import com.rh.deepseekserver.entity.KnowledgeChunk;
import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import com.rh.deepseekserver.vector.QdrantVectorStore;
import com.rh.deepseekserver.vector.VectorSearchResult;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 删除和写入不是原子操作,后续生产化可以使用版本化索引、任务状态及重试机制
 */
@Service
public class KnowledgeVectorService {

    private final KnowledgeDocumentService documentService;
    private final KnowledgeEmbeddingService embeddingService;
    private final KnowledgeChunkMapper chunkMapper;
    private final QdrantVectorStore vectorStore;
    private final KnowledgeVectorIndexFinalizer knowledgeVectorIndexFinalizer;

    public KnowledgeVectorService(
            KnowledgeDocumentService documentService,
            KnowledgeEmbeddingService embeddingService,
            KnowledgeChunkMapper chunkMapper,
            QdrantVectorStore vectorStore, KnowledgeVectorIndexFinalizer knowledgeVectorIndexFinalizer
    ) {
        this.documentService = documentService;
        this.embeddingService = embeddingService;
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.knowledgeVectorIndexFinalizer = knowledgeVectorIndexFinalizer;
    }

    public record IndexResult(
            Long documentId,
            String status,
            int vectorCount
    ) {}

    public record SearchResult(
            Long documentId,
            Long chunkId,
            Integer chunkIndex,
            double score,
            String content,
            String filename
    ) {
        public SearchResult(
                Long documentId,
                Long chunkId,
                Integer chunkIndex,
                double score,
                String content
        ) {
            this(documentId, chunkId, chunkIndex, score, content, null);
        }
    }

    /**
     * 将文档的所有 Chunk 写入 Qdrant。
     */
    public IndexResult indexDocument(
            Long userId,
            Long documentId
    ) {
        var document = documentService.get(
                userId, documentId);

        if (!"READY".equals(document.getStatus())
                && !"INDEXED".equals(document.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档尚未完成解析");
        }

        // Day 3：生成所有 Chunk 的向量
        List<ChunkEmbedding> embeddings =
                embeddingService.embedDocument(
                        userId, documentId);

        if (embeddings.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档没有可索引的文本");
        }

        // 确保 Collection 已创建
        vectorStore.ensureCollection();

        int count = knowledgeVectorIndexFinalizer.finalizeIndex(
                userId,
                documentId,
                embeddings
        );

        return new IndexResult(
                documentId,
                "INDEXED",
                count
        );
    }

    /**
     * 根据用户问题进行语义检索。
     */
    public List<SearchResult> search(
            Long userId,
            String question,
            int topK
    ) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException(
                    "用户 ID 不合法");
        }

        if (question == null || question.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "问题不能为空");
        }

        if (topK < 1 || topK > 20) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "topK 必须在 1~20 之间");
        }

        // Day 3：问题向量化（使用当前用户的向量模型 Key）
        float[] queryVector =
                embeddingService.embedQuery(userId, question);

        // 按当前用户过滤
        List<VectorSearchResult> hits =
                vectorStore.search(
                        userId, queryVector, topK);

        List<SearchResult> results =
                new ArrayList<>();
        Map<Long, String> filenameCache = new HashMap<>();

        for (VectorSearchResult hit : hits) {

            KnowledgeChunk chunk =
                    chunkMapper.findOwnedById(
                            userId, hit.chunkId());

            // MySQL 中已不存在的 Chunk 不返回
            if (chunk == null) {
                continue;
            }

            // 防止过期向量关联错误文档
            if (!chunk.getDocumentId()
                    .equals(hit.documentId())) {
                continue;
            }

            String filename = filenameCache.computeIfAbsent(
                    chunk.getDocumentId(),
                    docId -> resolveFilename(userId, docId)
            );

            results.add(new SearchResult(
                    chunk.getDocumentId(),
                    chunk.getId(),
                    chunk.getChunkIndex(),
                    hit.score(),
                    chunk.getContent(),
                    filename
            ));
        }

        return results;
    }

    private String resolveFilename(Long userId, Long documentId) {
        try {
            var doc = documentService.get(userId, documentId);
            return doc != null ? doc.getFilename() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * 删除文档对应的全部向量。
     *
     * 必须先检查当前用户是否拥有该文档。
     */
    public void deleteDocumentVectors(
            Long userId,
            Long documentId
    ) {
        documentService.get(userId, documentId);

        vectorStore.deleteByDocument(
                userId, documentId);
    }
}
