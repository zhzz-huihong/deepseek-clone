package com.rh.deepseekserver.service;

import com.rh.deepseekserver.config.KnowledgeDeleteProperties;
import com.rh.deepseekserver.entity.DocumentDeleteTask;
import com.rh.deepseekserver.mapper.DocumentDeleteTaskMapper;
import com.rh.deepseekserver.mapper.KnowledgeDeleteDocumentMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class KnowledgeDeleteTaskCoordinator {
    private final DocumentDeleteTaskMapper tasks;
    private final KnowledgeDeleteDocumentMapper documents;
    private final KnowledgeDeleteProperties properties;

    public KnowledgeDeleteTaskCoordinator(DocumentDeleteTaskMapper tasks,
            KnowledgeDeleteDocumentMapper documents, KnowledgeDeleteProperties properties) {
        this.tasks = tasks;
        this.documents = documents;
        this.properties = properties;
    }

    @Transactional
    public List<DocumentDeleteTask> claim(String workerId) {
        List<DocumentDeleteTask> claimed = tasks.lockDue(properties.batchSize());
        for (DocumentDeleteTask task : claimed) {
            tasks.markRunning(task.getId(), workerId, properties.leaseSeconds());
            documents.updateDeleteStatus(task.getDocumentId(), task.getUserId(), "RUNNING");
            task.setStatus("RUNNING");
            task.setLockedBy(workerId);
            task.setAttemptCount(task.getAttemptCount() + 1);
        }
        return claimed;
    }

    @Transactional
    public void complete(DocumentDeleteTask task, String workerId) {
        // This transaction is deliberately separate from Qdrant and Files.deleteIfExists.
        // If lease expired, roll back rather than let an old worker overwrite newer state.
        if (tasks.markSucceeded(task.getId(), workerId) != 1) {
            throw new IllegalStateException("任务租约已失效，无法完成");
        }
        documents.deleteChunks(task.getDocumentId(), task.getUserId());
        documents.updateDeleteStatus(task.getDocumentId(), task.getUserId(), "SUCCEEDED");
    }

    @Transactional
    public void fail(DocumentDeleteTask task, String workerId, boolean permanent, String error) {
        boolean dead = permanent || task.getAttemptCount() >= task.getMaxAttempts();
        String status = dead ? "DEAD" : "RETRY";
        int[] delays = {10,30,120,600,3600,7200,14400,28800};
        int index = Math.min(Math.max(task.getAttemptCount()-1,0), delays.length-1);
        int jitter = java.util.concurrent.ThreadLocalRandom.current().nextInt(0, Math.max(2, delays[index]/5));
        int updated = tasks.markFailed(task.getId(), workerId, status,
                dead ? 0 : delays[index] + jitter, sanitize(error));
        if (updated == 1) documents.updateDeleteStatus(task.getDocumentId(), task.getUserId(), status);
    }

    private String sanitize(String error) {
        // Avoid recording raw exception messages (paths, tokens, or response bodies).
        if (error == null) return "UNSPECIFIED_ERROR";
        return error.length() > 100 ? error.substring(0,100) : error;
    }
}
