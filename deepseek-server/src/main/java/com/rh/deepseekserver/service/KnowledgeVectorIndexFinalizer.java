package com.rh.deepseekserver.service;

import com.rh.deepseekserver.dto.ChunkEmbedding;
import com.rh.deepseekserver.entity.KnowledgeDocument;
import com.rh.deepseekserver.mapper.KnowledgeDeleteDocumentMapper;
import com.rh.deepseekserver.mapper.KnowledgeDocumentMapper;
import com.rh.deepseekserver.vector.QdrantVectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class KnowledgeVectorIndexFinalizer {

    private final KnowledgeDeleteDocumentMapper documentMapper;
    private final QdrantVectorStore vectorStore;
    private final KnowledgeDocumentMapper knowledgeDocumentMapper;

    public KnowledgeVectorIndexFinalizer(
            KnowledgeDeleteDocumentMapper documentMapper,
            QdrantVectorStore vectorStore
    ) {
        this(documentMapper, vectorStore, null);
    }

    @Autowired
    public KnowledgeVectorIndexFinalizer(
            KnowledgeDeleteDocumentMapper documentMapper,
            QdrantVectorStore vectorStore,
            KnowledgeDocumentMapper knowledgeDocumentMapper
    ) {
        this.documentMapper = documentMapper;
        this.vectorStore = vectorStore;
        this.knowledgeDocumentMapper = knowledgeDocumentMapper;
    }

    @Transactional
    public int finalizeIndex(
            Long userId,
            Long documentId,
            List<ChunkEmbedding> embeddings
    ) {
        // 与删除请求锁定同一条 knowledge_document 记录
        KnowledgeDocument document =
                documentMapper.lockOwned(documentId, userId);

        if (document == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "文档不存在"
            );
        }

        // Embedding 期间可能已经被删除，因此必须再次检查
        if (document.getDeletedAt() != null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档已被删除，取消向量写入"
            );
        }

        if (!"READY".equals(document.getStatus())
                && !"INDEXED".equals(document.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档状态不允许建立索引"
            );
        }

        vectorStore.deleteByDocument(userId, documentId);
        vectorStore.upsert(embeddings);

        if (knowledgeDocumentMapper != null) {
            knowledgeDocumentMapper.updateStatus(documentId, userId, "INDEXED");
        }

        return embeddings.size();
    }
}