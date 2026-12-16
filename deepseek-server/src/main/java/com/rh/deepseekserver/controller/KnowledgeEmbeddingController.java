
package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.ChunkEmbedding;
import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.KnowledgeEmbeddingService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeEmbeddingController {

    private final KnowledgeEmbeddingService service;

    public KnowledgeEmbeddingController(
            KnowledgeEmbeddingService service
    ) {
        this.service = service;
    }

    public record TextRequest(String text) {}

    public record VectorPreview(
            int dimensions,
            float[] firstValues
    ) {}

    public record ChunkPreview(
            Long chunkId,
            Integer chunkIndex,
            int dimensions,
            float[] firstValues
    ) {}

    public record DocumentEmbeddingPreview(
            Long documentId,
            int chunkCount,
            List<ChunkPreview> chunks
    ) {}

    @PostMapping("/embedding/test")
    public VectorPreview test(
            @RequestBody TextRequest request
    ) {
        if (request == null
                || request.text() == null
                || request.text().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "测试文本不能为空");
        }

        float[] vector = service.embedQuery(
                CurrentUser.id(),
                request.text());

        return new VectorPreview(
                vector.length,
                Arrays.copyOf(vector,
                        Math.min(8, vector.length))
        );
    }

    @PostMapping(
            "/documents/{id}/embedding/preview"
    )
    public DocumentEmbeddingPreview preview(
            @PathVariable @Positive Long id
    ) {
        Long userId = CurrentUser.id();

        List<ChunkEmbedding> embeddings =
                service.embedDocument(userId, id);

        List<ChunkPreview> previews =
                embeddings.stream()
                        .map(item -> new ChunkPreview(
                                item.chunkId(),
                                item.chunkIndex(),
                                item.vector().length,
                                Arrays.copyOf(
                                        item.vector(),
                                        Math.min(
                                                8,
                                                item.vector().length)
                                )
                        ))
                        .toList();

        return new DocumentEmbeddingPreview(
                id,
                embeddings.size(),
                previews
        );
    }
}
