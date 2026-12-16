package com.rh.deepseekserver.rag;

public record RagSource(
        Long documentId,
        Long chunkId,
        Integer chunkIndex,
        double score,
        String citation,
        String content
) {}
