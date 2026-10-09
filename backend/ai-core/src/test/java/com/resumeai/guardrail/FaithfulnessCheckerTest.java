package com.resumeai.guardrail;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FaithfulnessCheckerTest {
    private static final String RESUME = "使用 Spring Boot 与 MySQL 开发订单服务，把接口 P95 从 800ms 降到 200ms，峰值 QPS 约 1,200。";
    private static final List<String> TERMS = List.of("Spring Boot", "MySQL", "Kafka", "Go", "微服务");

    @Test
    void acceptsParaphrasedClaimsWhoseNumbersAndTermsComeFromSource() {
        var report = FaithfulnessChecker.check(RESUME,
                List.of("基于 Spring Boot 和 MySQL 开发订单服务，P95 由 800ms 优化至 200ms", "峰值 QPS 约为 1200"), TERMS);

        assertThat(report.supported()).isTrue();
        assertThat(report.claims()).isEqualTo(2);
    }

    @Test
    void flagsInflatedNumbersAndTechnologiesMissingFromSource() {
        var report = FaithfulnessChecker.check(RESUME,
                List.of("P95 从 800ms 降到 50ms", "使用 Kafka 实现微服务异步通信", "使用 MySQL"), TERMS);

        assertThat(report.findings()).hasSize(2);
        assertThat(report.findings().get(0).claimIndex()).isZero();
        assertThat(report.findings().get(0).unsupportedNumbers()).containsExactly("50");
        assertThat(report.findings().get(1).unsupportedTerms()).containsExactly("Kafka", "微服务");
        assertThat(report.unsupportedNumbers()).isEqualTo(1);
        assertThat(report.unsupportedTerms()).isEqualTo(2);
    }

    @Test
    void matchesEnglishTermsOnWordBoundariesOnly() {
        assertThat(FaithfulnessChecker.containsTerm("熟悉 google 云服务", "Go")).isFalse();
        assertThat(FaithfulnessChecker.containsTerm("使用 go 编写工具", "Go")).isTrue();
        assertThat(FaithfulnessChecker.containsTerm("参与微服务拆分", "微服务")).isTrue();
    }
}
