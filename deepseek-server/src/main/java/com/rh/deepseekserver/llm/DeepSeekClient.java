package com.rh.deepseekserver.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
public class DeepSeekClient {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public record StreamChunk(String reasoning, String content) {
        public StreamChunk {
            reasoning = reasoning == null ? "" : reasoning;
            content = content == null ? "" : content;
        }

        public boolean hasReasoning() {
            return !reasoning.isEmpty();
        }

        public boolean hasContent() {
            return !content.isEmpty();
        }
    }

    private final WebClient webClient;
    private final String model;

    public DeepSeekClient(
            WebClient deepSeekWebClient,
            @Value("${deepseek.model}") String model) {
        this.webClient = deepSeekWebClient;
        this.model = model;
    }


    /**
     * 同步模式 一次性返回全部内容
     * @param message
     * @return
     */
    public String chat(String message) {
        /*  messages：发送给模型的消息数组，可以包含 system、user、assistant 等角色。
            thinking：控制是否启用思考模式。
            choices[0].message.content：从非流式响应中提取模型的最终回答。
            */
        Map<String, Object> request = Map.of(
                "model", model,
                "messages", List.of(
                        Map.of(
                                "role", "system",
                                "content", "你是一个专业的AI助手"
                        ),
                        Map.of(
                                "role", "user",
                                "content", message
                        )
                ),
                "thinking", Map.of("type", "disabled"),
                "stream", false
        );

        JsonNode response = webClient.post()
                .uri("/chat/completions")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block(Duration.ofSeconds(120)); // .block() 是为了让第一版同步接口简单易懂。后续开发流式接口时，我们会改用响应式数据流，而不是阻塞等待完整答案

        if (response == null) {
            throw new IllegalStateException(
                    "DeepSeek 返回空响应");
        }

        return response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();
    }

    /**
     * 轻量同步非流式调用（用于多轮 Query 改写等短任务），按请求注入用户 API Key。
     */
    public String chatOnce(
            List<Map<String, String>> messages,
            String apiKey,
            int maxTokens,
            Duration timeout
    ) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("API Key 不能为空");
        }

        Map<String, Object> request = Map.of(
                "model", model,
                "messages", messages,
                "thinking", Map.of("type", "disabled"),
                "temperature", 0.1,
                "max_tokens", Math.max(16, maxTokens),
                "stream", false
        );

        JsonNode response = webClient.post()
                .uri("/chat/completions")
                .headers(headers -> headers.setBearerAuth(apiKey.trim()))
                .bodyValue(request)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block(timeout != null ? timeout : Duration.ofSeconds(5));

        if (response == null) {
            return "";
        }

        return response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText("");
    }

    /**
     * 流式模式  消息进行增量显示
     * @param message
     * @return
     */
    public Flux<String> streamChat(String message) {

        Map<String, Object> request = Map.of(
                "model", model,
                "messages", List.of(
                        Map.of(
                                "role", "user",
                                "content", message
                        )
                ),
                "thinking", Map.of("type", "disabled"),
                "stream", true
        );

        return webClient.post()
                .uri("/chat/completions")
                .bodyValue(request)
                .retrieve()
                .bodyToFlux(String.class)
                .filter(data -> !data.equals("[DONE]"))
                .map(data -> {
                    try {
                        JsonNode json = new ObjectMapper()
                                .readTree(data);

                        return json.path("choices")
                                .path(0)
                                .path("delta")
                                .path("content")
                                .asText("");
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException(
                                "解析 DeepSeek 响应失败", e);
                    }
                })
                .filter(content -> !content.isEmpty());
    }


    /**
     * 实现多轮上下文管理（关闭深度思考）
     */
    public Flux<String> streamChat(List<Map<String, String>> messagese) {
        return streamChat(messagese, false)
                .filter(StreamChunk::hasContent)
                .map(StreamChunk::content);
    }

    /**
     * 校验用户提供的 DeepSeek API Key 是否有效
     */
    public void validateApiKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("API Key 不能为空");
        }
        webClient.get()
                .uri("/models")
                .headers(headers -> headers.setBearerAuth(apiKey.trim()))
                .retrieve()
                .onStatus(
                        status -> status.value() == 401 || status.value() == 403,
                        response -> response.bodyToMono(String.class)
                                .defaultIfEmpty("")
                                .map(body -> new IllegalArgumentException("API Key 无效或已过期"))
                )
                .onStatus(
                        status -> status.isError(),
                        response -> response.bodyToMono(String.class)
                                .defaultIfEmpty("")
                                .map(body -> new IllegalStateException(
                                        "DeepSeek 接口校验失败（HTTP " + response.statusCode().value() + "）"
                                ))
                )
                .bodyToMono(String.class)
                .block(Duration.ofSeconds(15));
    }

    /**
     * 实现多轮上下文管理，可选开启深度思考模式
     */
    public Flux<StreamChunk> streamChat(
            List<Map<String, String>> messagese,
            boolean thinkingEnabled
    ) {
        return streamChat(messagese, thinkingEnabled, null);
    }

    /**
     * 实现多轮上下文管理，可选开启深度思考模式，并使用指定用户 API Key
     */
    public Flux<StreamChunk> streamChat(
            List<Map<String, String>> messagese,
            boolean thinkingEnabled,
            String apiKey
    ) {

        Map<String, Object> request = Map.of(
                "model", model,
                "messages", messagese,
                "thinking", Map.of("type", thinkingEnabled ? "enabled" : "disabled"),
                "stream", true
        );

        WebClient.RequestBodySpec reqSpec = webClient.post()
                .uri("/chat/completions");
        if (apiKey != null && !apiKey.isBlank()) {
            reqSpec = reqSpec.headers(headers -> headers.setBearerAuth(apiKey.trim()));
        }

        return reqSpec
                .bodyValue(request)
                .retrieve()
                .onStatus(
                        status -> status.value() == 401,
                        response -> response.bodyToMono(String.class)
                                .defaultIfEmpty("")
                                .map(body -> new IllegalStateException(
                                        "DeepSeek API 认证失败，请在右上角「API 设置」中检查您的 API Key"
                                ))
                )
                .bodyToFlux(String.class)
                // 收到 [DONE] 后立即完成当前 Flux
                .takeUntil(data ->
                        "[DONE]".equals(data.trim())
                )
                // takeUntil 会包含终止元素，因此再将它过滤掉
                .filter(data ->
                        !"[DONE]".equals(data.trim())
                )
                .map(data -> {
                    try {
                        JsonNode json = OBJECT_MAPPER.readTree(data);
                        JsonNode delta = json.path("choices")
                                .path(0)
                                .path("delta");

                        String reasoning = delta.path("reasoning_content").asText("");
                        String content = delta.path("content").asText("");
                        return new StreamChunk(reasoning, content);
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException(
                                "解析 DeepSeek 响应失败", e);
                    }
                })
                .filter(chunk -> chunk.hasReasoning() || chunk.hasContent());
    }
}