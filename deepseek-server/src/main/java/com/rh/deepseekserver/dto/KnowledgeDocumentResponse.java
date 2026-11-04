package com.rh.deepseekserver.dto;

import com.rh.deepseekserver.entity.KnowledgeDocument;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public record KnowledgeDocumentResponse(
        Long id,
        String filename,
        Long fileSize,
        String status,
        LocalDateTime createdAt
) {
    public static KnowledgeDocumentResponse from(
            KnowledgeDocument document
    ) {
        return new KnowledgeDocumentResponse(
                document.getId(),
                document.getFilename(),
                document.getFileSize(),
                document.getStatus(),
                document.getCreatedAt()
        );
    }

    public static List<KnowledgeDocumentResponse> fromList(List<KnowledgeDocument> documentList){
        List<KnowledgeDocumentResponse> knowledgeDocumentResponseList = new ArrayList<>();
        for (KnowledgeDocument knowledgeDocument : documentList) {
            KnowledgeDocumentResponse from = from(knowledgeDocument);
            knowledgeDocumentResponseList.add(from);
        }
        return knowledgeDocumentResponseList;
    }
}