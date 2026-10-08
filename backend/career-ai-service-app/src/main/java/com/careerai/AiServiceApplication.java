package com.careerai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 独立 AI 运行单元。
 *
 * <p>类路径只有 ai-core、platform-common 和 ai-contract，没有数据库、Redis、RabbitMQ 依赖，
 * 因此不需要排除对应自动配置；{@code AiServiceApplicationTest} 守护这一边界。</p>
 */
@SpringBootApplication(
        scanBasePackages = "com.resumeai",
        exclude = UserDetailsServiceAutoConfiguration.class
)
@ConfigurationPropertiesScan(basePackages = "com.resumeai")
public class AiServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AiServiceApplication.class, args);
    }
}
