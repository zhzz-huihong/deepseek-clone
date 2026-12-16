
package com.rh.deepseekserver.vector;

import com.fasterxml.jackson.databind.JsonNode;
import com.rh.deepseekserver.config.QdrantProperties;
import com.rh.deepseekserver.dto.ChunkEmbedding;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class QdrantVectorStore {

    private final WebClient client;
    private final QdrantProperties properties;

    public QdrantVectorStore(
            WebClient.Builder builder,
            QdrantProperties properties
    ) {
        this.properties = properties;

        WebClient.Builder configured = builder.clone()
                .baseUrl(properties.baseUrl());

        if (!properties.apiKey().isBlank()) {
            configured.defaultHeader(
                    "api-key", properties.apiKey());
        }

        this.client = configured.build();
    }

    /**
     * 创建 Collection。
     * 如果已存在，则检查向量维度和距离类型。
     */
    public void ensureCollection() {

        JsonNode response = client.get()
                .uri("/collections/{name}",
                        properties.collection())
                .exchangeToMono(resp -> {
                    if (resp.statusCode().value() == 404) {
                        return resp.releaseBody()
                                .thenReturn(nullNode());
                    }
                    if (resp.statusCode().isError()) {
                        return resp.createException()
                                .flatMap(reactor.core.publisher.Mono::error);
                    }
                    return resp.bodyToMono(JsonNode.class);
                })
                .timeout(timeout())
                .block();

        if (response == null || response.isNull()) {
            createCollection();
            return;
        }

        JsonNode vectors = response.path("result")
                .path("config")
                .path("params")
                .path("vectors");

        int size = vectors.path("size").asInt(-1);
        String distance = vectors.path("distance").asText();

        if (size != properties.dimensions()
                || !"Cosine".equalsIgnoreCase(distance)) {
            throw new IllegalStateException(
                    "已有 Qdrant Collection 配置不匹配，"
                    + "期望 dimensions="
                    + properties.dimensions()
                    + ", distance=Cosine");
        }
    }

    private void createCollection() {
        Map<String, Object> body = Map.of(
                "vectors", Map.of(
                        "size", properties.dimensions(),
                        "distance", "Cosine"
                )
        );

        client.put()
                .uri("/collections/{name}",
                        properties.collection())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout())
                .block();
    }

    /**
     * 批量写入 Point。
     *
     * Point ID 使用 MySQL chunkId，
     * 重复写入相同 ID 会覆盖已有 Point。
     */
    public void upsert(List<ChunkEmbedding> embeddings) {
        if (embeddings == null || embeddings.isEmpty()) {
            return;
        }

        List<Map<String, Object>> points =
                new ArrayList<>();

        for (ChunkEmbedding item : embeddings) {
            if (item.chunkId() == null
                    || item.chunkId() <= 0
                    || item.documentId() == null
                    || item.userId() == null
                    || item.chunkIndex() == null) {
                throw new IllegalArgumentException(
                        "ChunkEmbedding 元数据不完整");
            }

            if (item.vector() == null
                    || item.vector().length
                       != properties.dimensions()) {
                throw new IllegalArgumentException(
                        "向量维度不正确，chunkId="
                        + item.chunkId());
            }

            double norm = 0;
            for (float value : item.vector()) {
                if (!Float.isFinite(value)) {
                    throw new IllegalArgumentException(
                            "向量包含非法数值");
                }
                norm += (double) value * value;
            }
            if (norm <= 0) {
                throw new IllegalArgumentException(
                        "不允许写入零向量");
            }

            Map<String, Object> payload = Map.of(
                    "userId", item.userId(),
                    "documentId", item.documentId(),
                    "chunkId", item.chunkId(),
                    "chunkIndex", item.chunkIndex()
            );

            points.add(Map.of(
                    "id", item.chunkId(),
                    "vector", item.vector(),
                    "payload", payload
            ));
        }

        Map<String, Object> body =
                Map.of("points", points);

        JsonNode response = client.put()
                .uri(uri -> uri
                        .path("/collections/{name}/points")
                        .queryParam("wait", true)
                        .build(properties.collection()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout())
                .block();

        checkCompleted(response, "向量写入");
    }

    /**
     * 按 userId 隔离的语义检索。
     */
    public List<VectorSearchResult> search(
            Long userId,
            float[] queryVector,
            int topK
    ) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException(
                    "userId 不合法");
        }
        if (topK < 1 || topK > 50) {
            throw new IllegalArgumentException(
                    "topK 必须在 1~50 之间");
        }
        if (queryVector == null
                || queryVector.length
                   != properties.dimensions()) {
            throw new IllegalArgumentException(
                    "查询向量维度不正确");
        }

        double norm = 0;
        for (float value : queryVector) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException(
                        "查询向量包含非法数值");
            }
            norm += (double) value * value;
        }
        if (norm <= 0) {
            throw new IllegalArgumentException(
                    "查询向量不能为零向量");
        }

        Map<String, Object> filter = Map.of(
                "must", List.of(
                        match("userId", userId)
                )
        );

        Map<String, Object> body = Map.of(
                "query", queryVector,
                "filter", filter,
                "limit", topK,
                "with_payload", true,
                "with_vector", false
        );

        JsonNode response = client.post()
                .uri("/collections/{name}/points/query",
                        properties.collection())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout())
                .block();

        if (response == null
                || !response.path("result")
                        .path("points").isArray()) {
            throw new IllegalStateException(
                    "Qdrant 检索响应格式错误");
        }

        List<VectorSearchResult> results =
                new ArrayList<>();

        for (JsonNode point :
                response.path("result").path("points")) {

            JsonNode payload = point.path("payload");

            long resultUserId =
                    requiredLong(payload, "userId");

            // 二次检查，不能只依赖数据库过滤
            if (resultUserId != userId.longValue()) {
                continue;
            }

            results.add(new VectorSearchResult(
                    requiredLong(payload, "chunkId"),
                    requiredLong(payload, "documentId"),
                    resultUserId,
                    requiredInt(payload, "chunkIndex"),
                    point.path("score").asDouble()
            ));
        }

        return results;
    }

    /**
     * 删除当前用户指定文档的向量。
     */
    public void deleteByDocument(
            Long userId,
            Long documentId
    ) {
        if (userId == null || documentId == null) {
            throw new IllegalArgumentException(
                    "删除条件不能为空");
        }

        Map<String, Object> filter = Map.of(
                "must", List.of(
                        match("userId", userId),
                        match("documentId", documentId)
                )
        );

        Map<String, Object> body = Map.of(
                "filter", filter
        );

        JsonNode response = client.post()
                .uri(uri -> uri
                        .path("/collections/{name}/points/delete")
                        .queryParam("wait", true)
                        .build(properties.collection()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout())
                .block();

        checkCompleted(response, "向量删除");
    }

    private Map<String, Object> match(
            String key, Object value
    ) {
        return Map.of(
                "key", key,
                "match", Map.of("value", value)
        );
    }

    private long requiredLong(
            JsonNode payload, String key
    ) {
        JsonNode node = payload.path(key);
        if (!node.isIntegralNumber()
                || !node.canConvertToLong()) {
            throw new IllegalStateException(
                    "Qdrant payload 缺少合法字段：" + key);
        }
        return node.asLong();
    }

    private int requiredInt(
            JsonNode payload, String key
    ) {
        JsonNode node = payload.path(key);
        if (!node.isIntegralNumber()
                || !node.canConvertToInt()) {
            throw new IllegalStateException(
                    "Qdrant payload 缺少合法字段：" + key);
        }
        return node.asInt();
    }

    private void checkCompleted(
            JsonNode response, String operation
    ) {
        if (response == null
                || !response.path("status")
                        .asText().equals("ok")
                || !"completed".equalsIgnoreCase(
                        response.path("result")
                                .path("status").asText())) {
            throw new IllegalStateException(
                    operation + "未确认完成");
        }
    }

    private Duration timeout() {
        return Duration.ofSeconds(
                properties.timeoutSeconds());
    }

    private JsonNode nullNode() {
        return com.fasterxml.jackson.databind.node
                .NullNode.getInstance();
    }
}
