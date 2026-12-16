package com.rh.deepseekserver.service;

import com.rh.deepseekserver.crypto.ApiKeyEncryptor;
import com.rh.deepseekserver.dto.LlmConfigResponse;
import com.rh.deepseekserver.entity.UserLlmConfig;
import com.rh.deepseekserver.llm.DeepSeekClient;
import com.rh.deepseekserver.llm.EmbeddingClient;
import com.rh.deepseekserver.mapper.UserLlmConfigMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Service
public class UserLlmConfigService {

    public static final String DEFAULT_PROVIDER = "deepseek";
    public static final String EMBEDDING_PROVIDER = "embedding";

    private final UserLlmConfigMapper mapper;
    private final ApiKeyEncryptor encryptor;
    private final DeepSeekClient deepSeekClient;
    private final EmbeddingClient embeddingClient;

    public UserLlmConfigService(
            UserLlmConfigMapper mapper,
            ApiKeyEncryptor encryptor,
            DeepSeekClient deepSeekClient
    ) {
        this(mapper, encryptor, deepSeekClient, null);
    }

    @Autowired
    public UserLlmConfigService(
            UserLlmConfigMapper mapper,
            ApiKeyEncryptor encryptor,
            DeepSeekClient deepSeekClient,
            EmbeddingClient embeddingClient
    ) {
        this.mapper = mapper;
        this.encryptor = encryptor;
        this.deepSeekClient = deepSeekClient;
        this.embeddingClient = embeddingClient;
    }

    public String normalizeProvider(String provider) {
        if (provider == null || provider.isBlank()) {
            return DEFAULT_PROVIDER;
        }
        String normalized = provider.trim().toLowerCase();
        if (DEFAULT_PROVIDER.equals(normalized) || EMBEDDING_PROVIDER.equals(normalized)) {
            return normalized;
        }
        throw new IllegalArgumentException("不支持的模型类型：" + provider);
    }

    public LlmConfigResponse getConfig(Long userId) {
        return getConfig(userId, DEFAULT_PROVIDER);
    }

    public LlmConfigResponse getConfig(Long userId, String provider) {
        String normalized = normalizeProvider(provider);
        UserLlmConfig config = mapper.findByUserIdAndProvider(userId, normalized);
        if (config == null) {
            return LlmConfigResponse.unconfigured(normalized);
        }
        return new LlmConfigResponse(
                true,
                config.getProvider(),
                config.getApiKeyMasked(),
                config.getUpdatedAt()
        );
    }

    public Map<String, LlmConfigResponse> getAllConfigs(Long userId) {
        return Map.of(
                DEFAULT_PROVIDER, getConfig(userId, DEFAULT_PROVIDER),
                EMBEDDING_PROVIDER, getConfig(userId, EMBEDDING_PROVIDER)
        );
    }

    @Transactional
    public LlmConfigResponse saveApiKey(Long userId, String rawApiKey) {
        return saveApiKey(userId, DEFAULT_PROVIDER, rawApiKey);
    }

    @Transactional
    public LlmConfigResponse saveApiKey(Long userId, String provider, String rawApiKey) {
        String normalized = normalizeProvider(provider);
        String trimmed = rawApiKey == null ? "" : rawApiKey.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("API Key 不能为空");
        }

        UserLlmConfig record = new UserLlmConfig();
        record.setUserId(userId);
        record.setProvider(normalized);
        record.setApiKeyEncrypted(encryptor.encrypt(trimmed));
        record.setApiKeyMasked(encryptor.mask(trimmed));
        mapper.upsert(record);

        return getConfig(userId, normalized);
    }

    @Transactional
    public void deleteApiKey(Long userId) {
        deleteApiKey(userId, DEFAULT_PROVIDER);
    }

    @Transactional
    public void deleteApiKey(Long userId, String provider) {
        String normalized = normalizeProvider(provider);
        mapper.deleteByUserIdAndProvider(userId, normalized);
    }

    public String requireApiKey(Long userId) {
        return requireApiKey(userId, DEFAULT_PROVIDER);
    }

    public String requireEmbeddingApiKey(Long userId) {
        return requireApiKey(userId, EMBEDDING_PROVIDER);
    }

    public String requireApiKey(Long userId, String provider) {
        String normalized = normalizeProvider(provider);
        UserLlmConfig config = mapper.findByUserIdAndProvider(userId, normalized);
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            String message = EMBEDDING_PROVIDER.equals(normalized)
                    ? "请先在右上角「API 设置」中配置您的向量模型（Embedding）API Key"
                    : "请先在右上角「API 设置」中配置您自己的 DeepSeek API Key";
            throw new ResponseStatusException(
                    HttpStatus.PRECONDITION_REQUIRED,
                    message
            );
        }
        return encryptor.decrypt(config.getApiKeyEncrypted());
    }

    public void testApiKey(Long userId, String candidateApiKey) {
        testApiKey(userId, DEFAULT_PROVIDER, candidateApiKey);
    }

    public void testApiKey(Long userId, String provider, String candidateApiKey) {
        String normalized = normalizeProvider(provider);
        String keyToTest = (candidateApiKey != null && !candidateApiKey.isBlank())
                ? candidateApiKey.trim()
                : requireApiKey(userId, normalized);
        if (EMBEDDING_PROVIDER.equals(normalized)) {
            if (embeddingClient == null) {
                throw new IllegalStateException("向量模型客户端未初始化");
            }
            embeddingClient.validateApiKey(keyToTest);
        } else {
            deepSeekClient.validateApiKey(keyToTest);
        }
    }
}
