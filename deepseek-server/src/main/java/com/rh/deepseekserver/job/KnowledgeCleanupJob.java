package com.rh.deepseekserver.job;

import com.rh.deepseekserver.entity.DocumentDeleteTask;
import com.rh.deepseekserver.service.KnowledgeCleanupService;
import com.rh.deepseekserver.service.KnowledgeDeleteTaskCoordinator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Component
public class KnowledgeCleanupJob {
    private final KnowledgeDeleteTaskCoordinator coordinator;
    private final KnowledgeCleanupService cleanup;
    private final String workerId = UUID.randomUUID().toString();

    public KnowledgeCleanupJob(KnowledgeDeleteTaskCoordinator coordinator, KnowledgeCleanupService cleanup) {
        this.coordinator = coordinator;
        this.cleanup = cleanup;
    }

    @Scheduled(fixedDelayString = "${app.knowledge.delete.fixed-delay-ms:30000}")
    public void run() {
        List<DocumentDeleteTask> batch = coordinator.claim(workerId);
        for (DocumentDeleteTask task : batch) {
            try {
                cleanup.cleanupExternalResources(task);
                coordinator.complete(task, workerId);
            } catch (Exception e) {
                boolean permanent = e instanceof SecurityException
                        || e instanceof IllegalArgumentException
                        || (e instanceof WebClientResponseException w
                            && w.getStatusCode().is4xxClientError() && w.getStatusCode().value() != 429);
                // Never expose exception body, file path or credentials in the database.
                coordinator.fail(task, workerId, permanent, e.getClass().getSimpleName());
            }
        }
    }
}
