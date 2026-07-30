package com.resumeai.aijob.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AiJobFingerprintTest {
    private final AiJobFingerprint fingerprint = new AiJobFingerprint();

    @Test
    void shouldNormalizeEquivalentJobDescriptions() {
        LocalDateTime version = LocalDateTime.of(2026, 7, 28, 10, 0);

        String first = fingerprint.resumeOptimization(
                7L,
                version,
                " Java   后端\n工程师 ",
                "prompt-v1",
                "deepseek"
        );
        String second = fingerprint.resumeOptimization(
                7L,
                version,
                "Java 后端 工程师",
                "prompt-v1",
                "deepseek"
        );

        assertThat(first).isEqualTo(second).hasSize(64);
    }

    @Test
    void shouldChangeWhenPromptVersionChanges() {
        LocalDateTime version = LocalDateTime.of(2026, 7, 28, 10, 0);

        assertThat(fingerprint.resumeOptimization(7L, version, "Java", "v1", "deepseek"))
                .isNotEqualTo(fingerprint.resumeOptimization(7L, version, "Java", "v2", "deepseek"));
    }

    @Test
    void shouldCreateANewRequestWhenAgentWorkflowProtocolChanges() {
        LocalDateTime version = LocalDateTime.of(2026, 7, 28, 10, 0);

        String a1 = fingerprint.resumeOptimization(
                7L,
                version,
                "Java 后端",
                "prompt-v1",
                "deepseek",
                "career-fixed-v1"
        );
        String a2 = fingerprint.resumeOptimization(
                7L,
                version,
                "Java 后端",
                "prompt-v1",
                "deepseek",
                "career-fixed-v2"
        );

        assertThat(a1).isNotEqualTo(a2);
    }

    @Test
    void shouldUseStableResumeContentVersionInsteadOfMutableUpdateTime() {
        String resumeVersion = "rv_" + "a".repeat(64);

        String first = fingerprint.resumeOptimization(
                7L,
                resumeVersion,
                " Java   后端 ",
                "prompt-v1",
                "deepseek",
                "career-fixed-v2"
        );
        String second = fingerprint.resumeOptimization(
                7L,
                resumeVersion,
                "Java 后端",
                "prompt-v1",
                "deepseek",
                "career-fixed-v2"
        );

        assertThat(first).isEqualTo(second).hasSize(64);
        assertThat(first).isNotEqualTo(fingerprint.resumeOptimization(
                7L,
                "rv_" + "b".repeat(64),
                "Java 后端",
                "prompt-v1",
                "deepseek",
                "career-fixed-v2"
        ));
    }

    @Test
    void shouldRejectMalformedResumeContentVersion() {
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> fingerprint.resumeOptimization(
                        7L,
                        "2026-07-28T10:00",
                        "Java",
                        "prompt-v1",
                        "deepseek",
                        "career-fixed-v2"
                ));
    }
}
