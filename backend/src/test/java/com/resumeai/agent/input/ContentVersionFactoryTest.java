package com.resumeai.agent.input;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ContentVersionFactoryTest {
    private final ContentVersionFactory factory = new ContentVersionFactory();

    @Test
    void shouldHashResumeTextExactlyWithoutUsingDatabaseTime() {
        var version = factory.resume("abc");

        assertThat(version.textSha256())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223"
                        + "b00361a396177a9cb410ff61f20015ad");
        assertThat(version.value())
                .isEqualTo("rv_" + version.textSha256())
                .hasSize(67);
        assertThat(factory.resume("abc ").value()).isNotEqualTo(version.value());
    }

    @Test
    void shouldNormalizeUnicodeAndWhitespaceBeforeHashingJobDescription() {
        var first = factory.jobDescription(" Ｊａｖａ \n 后端 ");
        var second = factory.jobDescription("Java 后端");

        assertThat(first).isEqualTo(second);
        assertThat(first.value())
                .startsWith("jdv_")
                .hasSize(68);
    }

    @Test
    void shouldRejectMissingBusinessContent() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> factory.resume(" "));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> factory.jobDescription(null));
    }
}
