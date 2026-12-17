package com.rh.deepseekserver.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.rh.deepseekserver.config.EmbeddingProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Component
public class EmbeddingClient {

    private final WebClient webClient;
    private final EmbeddingProperties properties;

    public EmbeddingClient(
            WebClient.Builder builder,
            EmbeddingProperties properties
    ) {
        this.properties = properties;

        this.webClient = builder
                .baseUrl(properties.baseUrl())
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(16 * 1024 * 1024))
                .build();
    }

    /**
     * 校验用户提供的向量模型 API Key 是否有效。
     */
    public void validateApiKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("向量模型 API Key 不能为空");
        }
        try {
            embedBatch(List.of("ping"), apiKey.trim());
        } catch (IllegalStateException e) {
            if (e.getCause() instanceof WebClientResponseException wcre
                    && (wcre.getStatusCode().value() == 401 || wcre.getStatusCode().value() == 403)) {
                throw new IllegalArgumentException("向量模型 API Key 无效或已过期");
            }
            throw e;
        }
    }

    /**
     * 单条文本向量化。
     */
    public float[] embed(String text) {
        return embed(text, null);
    }

    /**
     * 使用指定用户 API Key 进行单条文本向量化。
     */
    public float[] embed(String text, String apiKey) {
        return embedBatch(List.of(text), apiKey).get(0);
    }

    /**
     * 批量向量化。
     *
     * 返回结果顺序与输入顺序一致。
     */
    public List<float[]> embedBatch(List<String> texts) {
        return embedBatch(texts, null);
    }

    /**
     * 使用指定用户 API Key 进行批量向量化。
     */
    public List<float[]> embedBatch(List<String> texts, String apiKey) {

        String effectiveKey = (apiKey != null && !apiKey.isBlank())
                ? apiKey.trim()
                : properties.apiKey();

        if (effectiveKey == null || effectiveKey.isBlank()) {
            throw new IllegalStateException(
                    "未配置向量模型 API Key，请先在右上角「API 设置」中配置");
        }

        if (texts == null || texts.isEmpty()) {
            throw new IllegalArgumentException(
                    "Embedding 输入不能为空");
        }

        if (texts.size() > properties.batchSize()) {
            throw new IllegalArgumentException(
                    "单批文本数量不能超过 "
                            + properties.batchSize());
        }

        for (String text : texts) {
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException(
                        "Embedding 文本不能为 null 或空白");
            }
        }

        Map<String, Object> request = Map.of(
                "model", properties.model(),
                "input", texts,
                "dimensions", properties.dimensions(),
                "encoding_format", "float"
        );

        try {
            JsonNode response = webClient.post()
                    .uri("/embeddings")
                    .headers(headers -> headers.setBearerAuth(effectiveKey))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(request)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .timeout(Duration.ofSeconds(
                            properties.timeoutSeconds()))
                    .block();

            return parseResponse(response, texts.size());

        } catch (WebClientResponseException e) {
            // 不输出响应体，避免意外记录敏感数据
            throw new IllegalStateException(
                    "Embedding API 调用失败，HTTP "
                            + e.getStatusCode().value(), e);

        } catch (RuntimeException e) {
            if (e instanceof IllegalStateException) {
                throw e;
            }

            throw new IllegalStateException(
                    "Embedding API 请求异常", e);
        }
    }

    private List<float[]> parseResponse(
            JsonNode response,
            int expectedCount
    ) {
        if (response == null) {
            throw new IllegalStateException(
                    "Embedding API 返回空响应");
        }

        JsonNode data = response.path("data");

        if (!data.isArray()
                || data.size() != expectedCount) {
            throw new IllegalStateException(
                    "Embedding 返回数量与输入不一致");
        }

        float[][] ordered = new float[expectedCount][];

        for (JsonNode item : data) {

            JsonNode indexNode = item.path("index");

            if (!indexNode.isIntegralNumber()) {
                throw new IllegalStateException(
                        "Embedding 返回非法 index");
            }

            int index = indexNode.asInt();

            if (index < 0
                    || index >= expectedCount
                    || ordered[index] != null) {
                throw new IllegalStateException(
                        "Embedding 返回重复或越界 index");
            }

            JsonNode vectorNode = item.path("embedding");

            if (!vectorNode.isArray()
                    || vectorNode.size()
                       != properties.dimensions()) {
                throw new IllegalStateException(
                        "Embedding 向量维度不正确");
            }

            float[] vector =
                    new float[properties.dimensions()];

            double normSquared = 0;

            for (int i = 0; i < vector.length; i++) {

                JsonNode number = vectorNode.get(i);

                if (!number.isNumber()) {
                    throw new IllegalStateException(
                            "Embedding 包含非数字元素");
                }

                double value = number.asDouble();

                if (!Double.isFinite(value)
                        || Math.abs(value) > Float.MAX_VALUE) {
                    throw new IllegalStateException(
                            "Embedding 包含非法数值");
                }

                vector[i] = (float) value;
                normSquared += value * value;
            }

            if (!Double.isFinite(normSquared)
                    || normSquared <= 0) {
                throw new IllegalStateException(
                        "Embedding 返回零向量或非法向量");
            }

            ordered[index] = vector;
        }

        if (Arrays.stream(ordered)
                .anyMatch(v -> v == null)) {
            throw new IllegalStateException(
                    "Embedding 缺少部分向量");
        }

        return new ArrayList<>(Arrays.asList(ordered));
    }
}
