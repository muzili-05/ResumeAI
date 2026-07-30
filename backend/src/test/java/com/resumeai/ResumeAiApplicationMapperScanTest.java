package com.resumeai;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 防止新增 Mapper 放在非传统 {@code *.mapper} 包后，单元测试通过但应用启动失败。
 */
class ResumeAiApplicationMapperScanTest {

    @Test
    void shouldScanEveryMapperPackageRequiredByTheApplication() {
        MapperScan mapperScan = ResumeAiApplication.class
                .getAnnotation(MapperScan.class);

        assertThat(mapperScan).isNotNull();
        assertThat(mapperScan.basePackages())
                .contains(
                        "com.resumeai.agent.evidence",
                        "com.resumeai.agent.mapper",
                        "com.resumeai.aijob.mapper",
                        "com.resumeai.auth.mapper",
                        "com.resumeai.outbox.mapper",
                        "com.resumeai.resume.mapper",
                        "com.resumeai.interview.mapper"
                );
    }
}
