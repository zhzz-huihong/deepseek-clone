package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.KnowledgeDocumentDeletionService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge/documents")
public class KnowledgeDocumentDeletionController {
    private final KnowledgeDocumentDeletionService deletion;

    public KnowledgeDocumentDeletionController(KnowledgeDocumentDeletionService deletion) {
        this.deletion = deletion;
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<KnowledgeDocumentDeletionService.DeleteResponse> delete(@PathVariable @Positive Long id) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(deletion.requestDelete(CurrentUser.id(), id));
    }
}
