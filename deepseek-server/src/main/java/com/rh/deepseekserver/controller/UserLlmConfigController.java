package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.dto.LlmConfigRequest;
import com.rh.deepseekserver.dto.LlmConfigResponse;
import com.rh.deepseekserver.security.CurrentUser;
import com.rh.deepseekserver.service.UserLlmConfigService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/settings/llm")
public class UserLlmConfigController {

    private final UserLlmConfigService userLlmConfigService;

    public UserLlmConfigController(UserLlmConfigService userLlmConfigService) {
        this.userLlmConfigService = userLlmConfigService;
    }

    @GetMapping
    public LlmConfigResponse getConfig(
            @RequestParam(defaultValue = UserLlmConfigService.DEFAULT_PROVIDER) String provider
    ) {
        return userLlmConfigService.getConfig(CurrentUser.id(), provider);
    }

    @GetMapping("/all")
    public Map<String, LlmConfigResponse> getAllConfigs() {
        return userLlmConfigService.getAllConfigs(CurrentUser.id());
    }

    @PutMapping
    public LlmConfigResponse saveApiKey(
            @RequestParam(defaultValue = UserLlmConfigService.DEFAULT_PROVIDER) String provider,
            @Valid @RequestBody LlmConfigRequest request
    ) {
        return userLlmConfigService.saveApiKey(CurrentUser.id(), provider, request.apiKey());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteApiKey(
            @RequestParam(defaultValue = UserLlmConfigService.DEFAULT_PROVIDER) String provider
    ) {
        userLlmConfigService.deleteApiKey(CurrentUser.id(), provider);
    }

    @PostMapping("/test")
    public Map<String, Object> testApiKey(
            @RequestParam(defaultValue = UserLlmConfigService.DEFAULT_PROVIDER) String provider,
            @RequestBody(required = false) Map<String, String> body
    ) {
        String candidate = body == null ? null : body.get("apiKey");
        userLlmConfigService.testApiKey(CurrentUser.id(), provider, candidate);
        return Map.of("valid", true, "message", "API Key 验证通过");
    }
}
