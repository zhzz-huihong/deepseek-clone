package com.rh.deepseekserver.service;

import com.rh.deepseekserver.config.KnowledgeDeleteProperties;
import com.rh.deepseekserver.entity.DocumentDeleteTask;
import com.rh.deepseekserver.entity.KnowledgeDocument;
import com.rh.deepseekserver.mapper.DocumentDeleteTaskMapper;
import com.rh.deepseekserver.mapper.KnowledgeDeleteDocumentMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KnowledgeDocumentDeletionService {
    private final KnowledgeDeleteDocumentMapper documents;
    private final DocumentDeleteTaskMapper tasks;
    private final KnowledgeDeleteProperties properties;

    public KnowledgeDocumentDeletionService(KnowledgeDeleteDocumentMapper documents,
            DocumentDeleteTaskMapper tasks, KnowledgeDeleteProperties properties) {
        this.documents = documents;
        this.tasks = tasks;
        this.properties = properties;
    }

    public record DeleteResponse(Long documentId, String deleteStatus) {}

    /**
     * 将文档软删除与删除任务表 放在同一个事务
     * @param userId
     * @param documentId
     * @return
     */
    @Transactional
    public DeleteResponse requestDelete(Long userId, Long documentId) {
        KnowledgeDocument doc = documents.lockOwned(documentId, userId);
        if (doc == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "文档不存在");

        Boolean deleted = documents.isDeleted(documentId, userId);
        if (Boolean.TRUE.equals(deleted)) {
            DocumentDeleteTask existing = tasks.findByDocument(documentId, userId);
            if (existing == null) throw new IllegalStateException("软删除文档缺少删除任务，请人工修复");
            return new DeleteResponse(documentId, existing.getStatus());
        }
        if (documents.softDelete(documentId, userId) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文档状态已变化");
        }
        tasks.insert(documentId, userId, doc.getStoragePath(), properties.maxAttempts());
        return new DeleteResponse(documentId, "PENDING");
    }
}
