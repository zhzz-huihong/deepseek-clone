package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.mapper.KnowledgeChunkMapper;
import com.rh.deepseekserver.service.KnowledgeVectorService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于用户已索引知识库分块的轻量 BM25 关键词检索服务：
 * - 提取英文/数字/版本号精确词元（如 v1.0、GF-2、HTTP、428）
 * - 提取中文去停用词后的 2-gram / 3-gram 词元
 * - 按 BM25（k1=1.5, b=0.75）打分，补齐纯向量检索对精确术语与编号的召回短板
 */
@Service
public class KeywordSearchService {

    private static final double BM25_K1 = 1.5;
    private static final double BM25_B = 0.75;
    private static final double EXACT_ALNUM_BOOST = 1.35;

    private static final Pattern ALNUM_TOKEN = Pattern.compile("[a-zA-Z0-9]+(?:[._-][a-zA-Z0-9]+)*");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fa5]+");

    private static final Set<String> STOP_WORDS = Set.of(
            "的", "了", "吗", "呢", "啊", "吧", "呀", "嘛",
            "什么", "哪些", "怎么", "如何", "为什么", "是否", "可以", "能否",
            "一下", "请问", "帮我", "告诉", "介绍", "说明", "解释", "具体",
            "主要", "包含", "包括", "分别", "负责", "关于", "以及", "或者",
            "一个", "这个", "那个", "这些", "那些", "我们", "你们", "他们"
    );

    private record QueryTerm(String term, boolean exactAlnum) {}

    private final KnowledgeChunkMapper chunkMapper;

    public KeywordSearchService(KnowledgeChunkMapper chunkMapper) {
        this.chunkMapper = chunkMapper;
    }

    public List<KnowledgeVectorService.SearchResult> search(
            Long userId,
            String query,
            int limit
    ) {
        if (userId == null || query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }

        List<QueryTerm> queryTerms = extractQueryTerms(query);
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        List<KnowledgeChunkMapper.IndexedChunk> chunks = chunkMapper.listIndexedByUser(userId);
        if (chunks == null || chunks.isEmpty()) {
            return List.of();
        }

        int n = chunks.size();
        String[] lowerContents = new String[n];
        double totalLength = 0.0;
        for (int i = 0; i < n; i++) {
            String content = chunks.get(i).content();
            String lower = content == null ? "" : content.toLowerCase(Locale.ROOT);
            lowerContents[i] = lower;
            totalLength += lower.length();
        }
        double avgDocLen = Math.max(1.0, totalLength / n);

        // 计算每个查询词的文档频率 DF 与各文档 TF
        int termCount = queryTerms.size();
        int[] df = new int[termCount];
        int[][] tf = new int[termCount][n];

        for (int t = 0; t < termCount; t++) {
            String term = queryTerms.get(t).term();
            for (int i = 0; i < n; i++) {
                int count = countOccurrences(lowerContents[i], term);
                if (count > 0) {
                    tf[t][i] = count;
                    df[t]++;
                }
            }
        }

        List<KnowledgeVectorService.SearchResult> scored = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double docLen = Math.max(1.0, lowerContents[i].length());
            double score = 0.0;

            for (int t = 0; t < termCount; t++) {
                int freq = tf[t][i];
                if (freq == 0) {
                    continue;
                }
                double idf = Math.log(1.0 + (n - df[t] + 0.5) / (df[t] + 0.5));
                double denom = freq + BM25_K1 * (1.0 - BM25_B + BM25_B * (docLen / avgDocLen));
                double termScore = idf * ((freq * (BM25_K1 + 1.0)) / denom);
                if (queryTerms.get(t).exactAlnum()) {
                    termScore *= EXACT_ALNUM_BOOST;
                }
                score += termScore;
            }

            if (score > 0.0) {
                var chunk = chunks.get(i);
                scored.add(new KnowledgeVectorService.SearchResult(
                        chunk.documentId(),
                        chunk.chunkId(),
                        chunk.chunkIndex(),
                        score,
                        chunk.content(),
                        chunk.filename()
                ));
            }
        }

        scored.sort(Comparator.comparingDouble(KnowledgeVectorService.SearchResult::score).reversed());
        return scored.size() > limit ? scored.subList(0, limit) : scored;
    }

    List<QueryTerm> extractQueryTerms(String query) {
        String lower = query.toLowerCase(Locale.ROOT);
        Map<String, QueryTerm> unique = new LinkedHashMap<>();

        // 1. 英文/数字/版本号/代码词元
        Matcher alnumMatcher = ALNUM_TOKEN.matcher(lower);
        while (alnumMatcher.find()) {
            String token = alnumMatcher.group();
            if (token.length() >= 2) {
                unique.putIfAbsent(token, new QueryTerm(token, true));
            }
        }

        // 2. 中文 2-gram 与 3-gram 词元（过滤常见停用词）
        Matcher cjkMatcher = CJK_RUN.matcher(lower);
        while (cjkMatcher.find()) {
            String run = cjkMatcher.group();
            if (run.length() == 1) {
                continue;
            }
            if (run.length() == 2) {
                if (!STOP_WORDS.contains(run)) {
                    unique.putIfAbsent(run, new QueryTerm(run, false));
                }
                continue;
            }
            for (int i = 0; i <= run.length() - 2; i++) {
                String bi = run.substring(i, i + 2);
                if (!STOP_WORDS.contains(bi)) {
                    unique.putIfAbsent(bi, new QueryTerm(bi, false));
                }
            }
            for (int i = 0; i <= run.length() - 3; i++) {
                String tri = run.substring(i, i + 3);
                unique.putIfAbsent(tri, new QueryTerm(tri, false));
            }
        }

        return new ArrayList<>(unique.values());
    }

    private static int countOccurrences(String text, String term) {
        if (text.isEmpty() || term.isEmpty()) {
            return 0;
        }
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(term, idx)) != -1) {
            count++;
            idx += term.length();
        }
        return count;
    }
}
