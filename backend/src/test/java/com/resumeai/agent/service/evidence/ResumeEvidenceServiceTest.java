package com.resumeai.agent.service.evidence;

import com.resumeai.agent.evidence.ResumeEvidenceEntity;
import com.resumeai.agent.evidence.ResumeEvidenceMapper;
import com.resumeai.agent.input.ContentVersionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResumeEvidenceServiceTest {
    private ResumeEvidenceMapper mapper;
    private ResumeEvidenceService service;
    private String resumeVersion;

    @BeforeEach
    void setUp() {
        mapper = mock(ResumeEvidenceMapper.class);
        ContentVersionFactory versions = new ContentVersionFactory();
        service = new ResumeEvidenceService(mapper, versions);
        resumeVersion = versions.resume("第一行\n负责订单模块").value();
    }

    @Test
    void shouldCreateStableLocationBasedEvidenceId() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 28, 13, 0);

        ResumeEvidenceEntity first = anchor(4, 8, "负责订单", now);
        ResumeEvidenceEntity second = anchor(4, 8, "负责订单", now.plusSeconds(5));
        ResumeEvidenceEntity moved = anchor(5, 9, "负责订单", now);

        assertThat(first.getEvidenceId())
                .isEqualTo(second.getEvidenceId())
                .startsWith("ev_")
                .hasSize(67);
        assertThat(moved.getEvidenceId()).isNotEqualTo(first.getEvidenceId());
        assertThat(first.getSourceTextSha256()).hasSize(64);
    }

    @Test
    void shouldUseJavaUtf16OffsetsForNonBmpText() {
        String source = "优化🚀";

        ResumeEvidenceEntity evidence = service.createAnchor(
                "alice",
                7L,
                resumeVersion,
                source,
                20,
                20 + source.length(),
                2,
                2,
                null,
                LocalDateTime.now()
        );

        assertThat(evidence.getSourceEndOffset() - evidence.getSourceStartOffset())
                .isEqualTo(4);
    }

    @Test
    void shouldInsertNewAnchorOrReuseOnlyAnIdenticalExistingAnchor() {
        ResumeEvidenceEntity evidence = anchor(
                4,
                8,
                "负责订单",
                LocalDateTime.now()
        );
        when(mapper.insertIgnore(evidence)).thenReturn(1);

        assertThat(service.persist(evidence)).isSameAs(evidence);
        verify(mapper).insertIgnore(evidence);

        ResumeEvidenceEntity duplicate = anchor(
                4,
                8,
                "负责订单",
                evidence.getCreateTime().plusSeconds(1)
        );
        when(mapper.insertIgnore(duplicate)).thenReturn(0);
        when(mapper.findById(duplicate.getEvidenceId())).thenReturn(evidence);

        assertThat(service.persist(duplicate)).isSameAs(evidence);
    }

    @Test
    void shouldRejectCollisionWithDifferentImmutableOwner() {
        ResumeEvidenceEntity evidence = anchor(
                4,
                8,
                "负责订单",
                LocalDateTime.now()
        );
        ResumeEvidenceEntity conflict = anchor(
                4,
                8,
                "负责订单",
                evidence.getCreateTime()
        );
        conflict.setOwnerUsername("mallory");
        when(mapper.insertIgnore(conflict)).thenReturn(0);
        when(mapper.findById(conflict.getEvidenceId())).thenReturn(evidence);

        assertThatIllegalStateException()
                .isThrownBy(() -> service.persist(conflict))
                .withMessageContaining("原文锚点不一致");
    }

    @Test
    void shouldRejectOversizedOrInconsistentSourceRange() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                anchor(4, 9, "负责订单", LocalDateTime.now()));
        assertThatIllegalArgumentException().isThrownBy(() ->
                service.createAnchor(
                        "alice",
                        7L,
                        resumeVersion,
                        "x".repeat(1_001),
                        0,
                        1_001,
                        1,
                        1,
                        1,
                        LocalDateTime.now()
                ));
    }

    private ResumeEvidenceEntity anchor(
            int start,
            int end,
            String text,
            LocalDateTime now
    ) {
        return service.createAnchor(
                "alice",
                7L,
                resumeVersion,
                text,
                start,
                end,
                2,
                2,
                null,
                now
        );
    }
}
