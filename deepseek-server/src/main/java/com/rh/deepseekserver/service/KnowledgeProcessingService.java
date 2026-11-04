
package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.KnowledgeChunk;
import com.rh.deepseekserver.entity.KnowledgeDocument;
import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import com.rh.deepseekserver.mapper.KnowledgeDocumentMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.List;

@Service
public class KnowledgeProcessingService {

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final PdfTextExtractor extractor;
    private final TextChunker chunker;
    private final TransactionTemplate transactionTemplate;

    public KnowledgeProcessingService(
            KnowledgeDocumentMapper documentMapper,
            KnowledgeChunkMapper chunkMapper,
            PdfTextExtractor extractor,
            TextChunker chunker,
            TransactionTemplate transactionTemplate
    ) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.extractor = extractor;
        this.chunker = chunker;
        this.transactionTemplate = transactionTemplate;
    }

    public int process(Long userId, Long documentId) {

        KnowledgeDocument document =
                documentMapper.findOwned(documentId, userId);

        if (document == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "文档不存在"
            );
        }

        // 原子地从 UPLOADED/FAILED 切换到 PROCESSING，
        // 防止同一文档被重复处理
        int acquired = documentMapper.acquireProcessing(
                documentId, userId
        );

        if (acquired == 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档正在处理或已完成处理"
            );
        }

        try {
            String text = extractor.extract(
                    Path.of(document.getStoragePath())
            );

            List<String> parts = chunker.split(text);

            if (parts.isEmpty()) {
                throw new IllegalStateException(
                        "文档没有可保存的文本"
                );
            }

            // 仅数据库写入部分进入事务
            return transactionTemplate.execute(status -> {

                chunkMapper.deleteByDocument(
                        userId, documentId
                );

                for (int i = 0; i < parts.size(); i++) {
                    String content = parts.get(i);

                    KnowledgeChunk chunk =
                            new KnowledgeChunk();

                    chunk.setDocumentId(documentId);
                    chunk.setUserId(userId);
                    chunk.setChunkIndex(i);
                    chunk.setContent(content);
                    chunk.setCharCount(content.length());

                    chunkMapper.insert(chunk);
                }

                int updated = documentMapper.updateStatus(
                        documentId, userId, "READY"
                );

                if (updated != 1) {
                    throw new IllegalStateException(
                            "更新文档状态失败"
                    );
                }

                return parts.size();
            });

        } catch (Exception e) {
            // 处理失败后记录 FAILED
            documentMapper.updateStatus(
                    documentId, userId, "FAILED"
            );

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "文档解析失败：" + e.getMessage(),
                    e
            );
        }
    }
}
