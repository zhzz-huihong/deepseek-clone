package com.rh.deepseekserver;

import com.rh.deepseekserver.config.EmbeddingProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@EnableConfigurationProperties(EmbeddingProperties.class)
@SpringBootApplication
public class DeepseekServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DeepseekServerApplication.class, args);
    }

}
