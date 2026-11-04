
package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.KnowledgeDocumentResponse;
import com.rh.deepseekserver.entity.KnowledgeChunk;
import com.rh.deepseekserver.entity.KnowledgeDocument;
import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.KnowledgeDocumentService;

import com.rh.deepseekserver.service.KnowledgeProcessingService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/knowledge/documents")
@Validated
public class KnowledgeDocumentController {

    private final KnowledgeDocumentService service;
    private final KnowledgeProcessingService processingService;
    private final KnowledgeChunkMapper chunkMapper;

    public KnowledgeDocumentController(
            KnowledgeDocumentService service, KnowledgeProcessingService processingService, KnowledgeChunkMapper chunkMapper
    ) {
        this.service = service;
        this.processingService = processingService;
        this.chunkMapper = chunkMapper;
    }

    /**
     * 上传 PDF
     */
    @PostMapping(
            value = "/upload",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<KnowledgeDocumentResponse> upload(
            @RequestParam("file") MultipartFile file
    ) {
        Long userId = CurrentUser.id();

        KnowledgeDocument document =
                service.upload(userId, file);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(KnowledgeDocumentResponse.from(document));
    }

    /**
     * 查询当前用户文档列表
     */
    @GetMapping
    public List<KnowledgeDocumentResponse> list() {
        return KnowledgeDocumentResponse.fromList(service.list(CurrentUser.id()));
    }

    /**
     * 查询指定文档
     */
    @GetMapping("/{id}")
    public KnowledgeDocumentResponse get(
            @PathVariable @Positive Long id
    ) {
        return KnowledgeDocumentResponse.from(service.get(CurrentUser.id(), id));
    }

    /**
     * 删除文档
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable @Positive Long id
    ) {
        service.delete(CurrentUser.id(), id);

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/process")
    public ResponseEntity<Map<String, Object>> process(
            @PathVariable @Positive Long id
    ) {
        int chunkCount = processingService.process(
                CurrentUser.id(), id
        );

        return ResponseEntity.ok(
                Map.of(
                        "documentId", id,
                        "status", "READY",
                        "chunkCount", chunkCount
                )
        );
    }

    @GetMapping("/{id}/chunks")
    public List<KnowledgeChunk> chunks(
            @PathVariable @Positive Long id
    ) {
        Long userId = CurrentUser.id();

        // 验证文档归属，即使文档尚无分块也要检查
        service.get(userId, id);

        return chunkMapper.listOwned(userId, id);
    }
}
