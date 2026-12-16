package com.rh.deepseekserver;

import com.rh.deepseekserver.config.EmbeddingProperties;
import com.rh.deepseekserver.config.KnowledgeDeleteProperties;
import com.rh.deepseekserver.config.QdrantProperties;
import com.rh.deepseekserver.config.RagProperties;
import com.rh.deepseekserver.config.WebSearchProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

// 与 @ConfigurationPropertiesScan 注解等效
// 自动扫描并注册指定包路径下所有被 @ConfigurationProperties 注解标记的类
// 这种方式在配置类较多时非常繁琐，且难以维护
@EnableConfigurationProperties({
        EmbeddingProperties.class,
        QdrantProperties.class,
        KnowledgeDeleteProperties.class,
        RagProperties.class,
        WebSearchProperties.class
})
@SpringBootApplication
@EnableScheduling
public class DeepseekServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DeepseekServerApplication.class, args);
    }

}
