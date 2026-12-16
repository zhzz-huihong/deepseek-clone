
package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.KnowledgeVectorService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/knowledge")
@Validated
public class KnowledgeVectorController {

    private final KnowledgeVectorService service;

    public KnowledgeVectorController(
            KnowledgeVectorService service
    ) {
        this.service = service;
    }

    public record SearchRequest(
            @NotBlank String question,
            @Min(1) @Max(20) Integer topK
    ) {}

    public record SearchResponse(
            String question,
            int total,
            List<KnowledgeVectorService.SearchResult> results
    ) {}

    /**
     * 文档向量索引。
     */
    @PostMapping("/documents/{id}/index")
    public KnowledgeVectorService.IndexResult index(
            @PathVariable @Positive Long id
    ) {
        return service.indexDocument(
                CurrentUser.id(), id);
    }

    /**
     * 向量相似度搜索。
     */
    @PostMapping("/search")
    public SearchResponse search(
            @Valid @RequestBody SearchRequest request
    ) {
        int topK = request.topK() == null
                ? 5 : request.topK();

        var results = service.search(
                CurrentUser.id(),
                request.question(),
                topK
        );

        return new SearchResponse(
                request.question(),
                results.size(),
                results
        );
    }

    /**
     * 删除指定文档的向量索引。
     */
    @DeleteMapping("/documents/{id}/vectors")
    public ResponseEntity<Void> deleteVectors(
            @PathVariable @Positive Long id
    ) {
        service.deleteDocumentVectors(
                CurrentUser.id(), id);

        return ResponseEntity.noContent().build();
    }
}
