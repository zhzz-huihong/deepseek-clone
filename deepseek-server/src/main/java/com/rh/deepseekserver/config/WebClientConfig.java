package com.rh.deepseekserver.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfig {

    @Bean
    public WebClient deepSeekWebClient(
            WebClient.Builder builder,
            @Value("${deepseek.base-url}") String baseUrl,
            @Value("${deepseek.api-key}") String apiKey) {

        return builder
                .baseUrl(baseUrl)
                .defaultHeader(
                        "Authorization", "Bearer " + apiKey)
                .build();
    }
}