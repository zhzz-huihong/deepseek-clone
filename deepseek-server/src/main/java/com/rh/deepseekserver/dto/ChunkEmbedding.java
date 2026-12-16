
package com.rh.deepseekserver.dto;

public record ChunkEmbedding(
        Long chunkId,
        Long documentId,
        Long userId,
        Integer chunkIndex,
        float[] vector
) {
}
