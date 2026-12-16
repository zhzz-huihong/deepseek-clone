package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.config.RagProperties;
import com.rh.deepseekserver.context.TokenEstimator;
import com.rh.deepseekserver.service.KnowledgeVectorService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Service
public class RagRetrievalService {

    private static final int QDRANT_MAX_TOP_K = 20;

    private final KnowledgeVectorService vectorService;
    private final RagProperties properties;
    private final TokenEstimator tokenEstimator;

    public RagRetrievalService(
            KnowledgeVectorService vectorService,
            RagProperties properties,
            TokenEstimator tokenEstimator
    ) {
        this.vectorService = vectorService;
        this.properties = properties;
        this.tokenEstimator = tokenEstimator;
    }

    public RagContext retrieve(
            Long userId,
            String question,
            Integer requestedTopK
    ) {
        if (!properties.enabled()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "RAG 功能当前未启用"
            );
        }
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("问题不能为空");
        }

        int topK = requestedTopK == null
                ? properties.defaultTopK()
                : requestedTopK;
        if (topK < 1 || topK > properties.maxTopK()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "topK 必须在 1~" + properties.maxTopK() + " 之间"
            );
        }

        // 给 MySQL 二次过滤和历史孤儿向量留出候选余量。
        int candidateK = Math.min(
                Math.max(topK * 3, topK),
                QDRANT_MAX_TOP_K
        );
        var results = vectorService.search(
                userId,
                question,
                candidateK
        );

        List<RagSource> sources = new ArrayList<>();
        StringBuilder context = new StringBuilder();
        int remainingTokens = properties.maxContextTokens();

        for (var result : results) {
            if (sources.size() >= topK) {
                break;
            }
            if (result.score() < properties.minScore()) {
                continue;
            }
            if (result.content() == null || result.content().isBlank()) {
                continue;
            }

            String citation = "[" + (sources.size() + 1) + "]";
            String header = citation
                    + " 文档ID=" + result.documentId()
                    + " Chunk=" + result.chunkIndex()
                    + "\n";
            int headerTokens = tokenEstimator.estimate(header);
            int separatorTokens = tokenEstimator.estimate("\n");
            if (headerTokens + separatorTokens >= remainingTokens) {
                break;
            }

            String selectedContent = tokenEstimator.truncate(
                    result.content().trim(),
                    remainingTokens - headerTokens - separatorTokens
            );
            if (selectedContent.isBlank()) {
                break;
            }

            String block = header + selectedContent + "\n";
            int blockTokens = tokenEstimator.estimate(block);
            context.append(block);
            remainingTokens -= blockTokens;

            sources.add(new RagSource(
                    result.documentId(),
                    result.chunkId(),
                    result.chunkIndex(),
                    result.score(),
                    citation,
                    selectedContent
            ));

            if (remainingTokens <= 0) {
                break;
            }
        }

        return new RagContext(context.toString(), sources);
    }
}
