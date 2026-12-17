package com.rh.deepseekserver.rag;

/**
 * 可以发送给前端的引用元数据，不包含 Chunk 正文和本地文件路径。
 */
public record RagCitation(
        Long documentId,
        Long chunkId,
        Integer chunkIndex,
        double score,
        String citation,
        String filename
) {
    public RagCitation(
            Long documentId,
            Long chunkId,
            Integer chunkIndex,
            double score,
            String citation
    ) {
        this(documentId, chunkId, chunkIndex, score, citation, null);
    }

    public static RagCitation from(RagSource source) {
        return new RagCitation(
                source.documentId(),
                source.chunkId(),
                source.chunkIndex(),
                source.score(),
                source.citation(),
                source.filename()
        );
    }
}
