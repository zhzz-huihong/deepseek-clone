
package com.rh.deepseekserver.vector;

public record VectorSearchResult(
        Long chunkId,
        Long documentId,
        Long userId,
        Integer chunkIndex,
        double score
) {
}
