package com.resumeai;

import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * ResumeAI 单体后端应用启动入口。
 *
 * <p>负责启用配置属性扫描和 MyBatis Mapper 扫描。</p>
 */
@SpringBootApplication(
        scanBasePackages = "com.resumeai",
        exclude = UserDetailsServiceAutoConfiguration.class
)
@ConfigurationPropertiesScan(basePackages = "com.resumeai")
@MapperScan(basePackages = {
        "com.resumeai.aijob.mapper",
        "com.resumeai.auth.mapper",
        "com.resumeai.outbox.mapper",
        "com.resumeai.resume.mapper",
        "com.resumeai.interview.mapper",
        "com.resumeai.jobapplication.mapper",
        "com.resumeai.knowledge.mapper"
        ,"com.resumeai.ops.dlq.mapper"
})
@Slf4j
public class ResumeAiApplication {
    /**
     * 启动 ResumeAI Spring Boot 应用。
     *
     * @param args 方法调用所需的 args 参数
     */
    public static void main(String[] args) {
        log.info("服务启动中：event=service_starting application=career-service architecture=staged-two-service");
        SpringApplication.run(ResumeAiApplication.class, args);
    }
}
