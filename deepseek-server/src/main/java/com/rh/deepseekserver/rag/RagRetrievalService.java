package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.config.RagProperties;
import com.rh.deepseekserver.context.TokenEstimator;
import com.rh.deepseekserver.service.KnowledgeVectorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class RagRetrievalService {

    private static final int QDRANT_MAX_TOP_K = 20;
    private static final double RRF_K = 60.0;
    private static final double VECTOR_WEIGHT = 1.0;
    private static final double KEYWORD_WEIGHT = 0.8;

    private final KnowledgeVectorService vectorService;
    private final RagProperties properties;
    private final TokenEstimator tokenEstimator;
    private final KeywordSearchService keywordSearchService;

    public RagRetrievalService(
            KnowledgeVectorService vectorService,
            RagProperties properties,
            TokenEstimator tokenEstimator
    ) {
        this(vectorService, properties, tokenEstimator, null);
    }

    @Autowired
    public RagRetrievalService(
            KnowledgeVectorService vectorService,
            RagProperties properties,
            TokenEstimator tokenEstimator,
            KeywordSearchService keywordSearchService
    ) {
        this.vectorService = vectorService;
        this.properties = properties;
        this.tokenEstimator = tokenEstimator;
        this.keywordSearchService = keywordSearchService;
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

        // 1. 向量检索筛选（保留 minScore 门槛与非空内容）
        List<KnowledgeVectorService.SearchResult> vectorCandidates = new ArrayList<>();
        for (var result : results) {
            if (result.score() < properties.minScore()) {
                continue;
            }
            if (result.content() == null || result.content().isBlank()) {
                continue;
            }
            vectorCandidates.add(result);
        }

        // 2. 混合检索：叠加关键词 BM25 通道，并用 RRF（倒数排名融合）重排
        List<KnowledgeVectorService.SearchResult> selected;
        if (properties.isHybridEnabled() && keywordSearchService != null) {
            List<KnowledgeVectorService.SearchResult> keywordCandidates =
                    keywordSearchService.search(userId, question, candidateK);
            selected = fuseWithRrf(vectorCandidates, keywordCandidates, topK);
        } else {
            selected = vectorCandidates.size() > topK
                    ? new ArrayList<>(vectorCandidates.subList(0, topK))
                    : vectorCandidates;
        }

        // 3. 文档按最高相关度排序，同一文档内的多个片段按 chunkIndex 升序还原阅读顺序
        List<KnowledgeVectorService.SearchResult> ordered = orderSameDocumentChunks(selected);

        List<RagSource> sources = new ArrayList<>();
        StringBuilder context = new StringBuilder();
        int remainingTokens = properties.maxContextTokens();

        for (var result : ordered) {

            String citation = "[" + (sources.size() + 1) + "]";
            String docLabel = (result.filename() != null && !result.filename().isBlank())
                    ? result.filename()
                    : ("文档ID=" + result.documentId());
            String header = citation
                    + " 文档=" + docLabel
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
                    selectedContent,
                    result.filename()
            ));

            if (remainingTokens <= 0) {
                break;
            }
        }

        return new RagContext(context.toString(), sources);
    }

    private List<KnowledgeVectorService.SearchResult> fuseWithRrf(
            List<KnowledgeVectorService.SearchResult> vectorList,
            List<KnowledgeVectorService.SearchResult> keywordList,
            int topK
    ) {
        if (keywordList == null || keywordList.isEmpty()) {
            return vectorList.size() > topK
                    ? new ArrayList<>(vectorList.subList(0, topK))
                    : vectorList;
        }

        Map<Long, Double> rrfScores = new LinkedHashMap<>();
        Map<Long, KnowledgeVectorService.SearchResult> byChunkId = new LinkedHashMap<>();

        for (int i = 0; i < vectorList.size(); i++) {
            var item = vectorList.get(i);
            double contrib = VECTOR_WEIGHT / (RRF_K + i + 1);
            rrfScores.merge(item.chunkId(), contrib, Double::sum);
            byChunkId.putIfAbsent(item.chunkId(), item);
        }

        for (int i = 0; i < keywordList.size(); i++) {
            var item = keywordList.get(i);
            if (item.content() == null || item.content().isBlank()) {
                continue;
            }
            double contrib = KEYWORD_WEIGHT / (RRF_K + i + 1);
            rrfScores.merge(item.chunkId(), contrib, Double::sum);
            byChunkId.putIfAbsent(item.chunkId(), item);
        }

        return rrfScores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(topK)
                .map(entry -> {
                    var base = byChunkId.get(entry.getKey());
                    return new KnowledgeVectorService.SearchResult(
                            base.documentId(),
                            base.chunkId(),
                            base.chunkIndex(),
                            entry.getValue(),
                            base.content(),
                            base.filename()
                    );
                })
                .toList();
    }

    private List<KnowledgeVectorService.SearchResult> orderSameDocumentChunks(
            List<KnowledgeVectorService.SearchResult> filtered
    ) {
        if (filtered.size() <= 1) {
            return filtered;
        }
        Map<Long, List<KnowledgeVectorService.SearchResult>> grouped = new LinkedHashMap<>();
        for (var item : filtered) {
            grouped.computeIfAbsent(item.documentId(), k -> new ArrayList<>()).add(item);
        }

        List<KnowledgeVectorService.SearchResult> ordered = new ArrayList<>(filtered.size());
        for (var docChunks : grouped.values()) {
            docChunks.sort(Comparator.comparingInt(
                    item -> item.chunkIndex() == null ? Integer.MAX_VALUE : item.chunkIndex()
            ));
            ordered.addAll(docChunks);
        }
        return ordered;
    }
}
