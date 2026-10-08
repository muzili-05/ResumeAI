package com.resumeai.interview.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.interview.client.AnalysisClient;
import com.resumeai.interview.client.RemoteModels;
import com.resumeai.interview.client.ResumeClient;
import com.resumeai.interview.dto.InterviewSessionResponse;
import com.resumeai.interview.entity.InterviewSessionEntity;
import com.resumeai.interview.entity.InterviewTurnEntity;
import com.resumeai.interview.mapper.InterviewSessionMapper;
import com.resumeai.interview.mapper.InterviewTurnMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MockInterviewServiceImplTest {
    private InterviewSessionMapper sessionMapper;
    private InterviewTurnMapper turnMapper;
    private ResumeClient resumeClient;
    private AnalysisClient analysisClient;
    private PlatformTransactionManager transactionManager;
    private MockInterviewServiceImpl service;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(InterviewSessionMapper.class);
        turnMapper = mock(InterviewTurnMapper.class);
        resumeClient = mock(ResumeClient.class);
        analysisClient = mock(AnalysisClient.class);
        transactionManager = mock(PlatformTransactionManager.class);
        service = new MockInterviewServiceImpl(
                sessionMapper,
                turnMapper,
                resumeClient,
                analysisClient,
                new ObjectMapper(),
                transactionManager,
                5
        );
    }

    @Test
    void shouldListSessionSummariesWithoutLoadingTurns() {
        InterviewSessionEntity session = activeSession();
        when(sessionMapper.selectList(any())).thenReturn(List.of(session));

        List<InterviewSessionResponse> responses = service.list("alice");

        assertThat(responses).singleElement().satisfies(response -> {
            assertThat(response.id()).isEqualTo(session.getId());
            assertThat(response.turns()).isEmpty();
        });
        verifyNoInteractions(turnMapper);
    }

    @Test
    void shouldRunAiCallsBeforeTransactionAndReportDuplicateAnswer() {
        InterviewSessionEntity session = activeSession();
        TransactionStatus transactionStatus = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenReturn(transactionStatus);
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(turnMapper.selectList(any())).thenReturn(List.of());
        when(resumeClient.detail(session.getResumeId(), "alice")).thenReturn(ApiResponse.ok(
                new RemoteModels.ResumeDetail(
                        session.getResumeId(),
                        "resume.pdf",
                        "stored.pdf",
                        "Java Spring Boot project",
                        "{}",
                        "PARSED",
                        null,
                        "2026-07-15T00:00:00",
                        "2026-07-15T00:00:00"
                )
        ));
        when(analysisClient.evaluate(any())).thenReturn(ApiResponse.ok(
                new RemoteModels.EvaluationResponse(
                        80,
                        "回答清晰",
                        List.of("结构完整"),
                        List.of("补充数据"),
                        "继续追问",
                        "DEEPSEEK"
                )
        ));
        when(analysisClient.question(any())).thenReturn(ApiResponse.ok(
                new RemoteModels.QuestionResponse("下一题", "项目", "继续深入", "DEEPSEEK")
        ));
        when(turnMapper.insert(any(InterviewTurnEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate turn"));

        assertThatThrownBy(() -> service.answer(1L, "这是一个包含足够有效内容的项目回答", "alice"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("本题已提交，请刷新后继续");

        InOrder order = inOrder(analysisClient, transactionManager);
        order.verify(analysisClient).evaluate(any());
        order.verify(analysisClient).question(any());
        order.verify(transactionManager).getTransaction(any(TransactionDefinition.class));
        ArgumentCaptor<InterviewTurnEntity> turnCaptor = ArgumentCaptor.forClass(InterviewTurnEntity.class);
        verify(turnMapper).insert(turnCaptor.capture());
        assertThat(turnCaptor.getValue().getEvaluationSource()).isEqualTo("DEEPSEEK");
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void shouldBuildFinalReportFromPersistedTurnEvaluationsWithoutAnotherModelCall() {
        InterviewSessionEntity session = activeSession();
        InterviewTurnEntity first = completedTurn(1, 82, "[\"技术说明清晰\"]", "[\"补充量化结果\"]");
        InterviewTurnEntity second = completedTurn(
                2,
                68,
                "[\"技术说明清晰\",\"能够说明方案取舍\"]",
                "[\"补充压测数据\"]"
        );
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(turnMapper.selectList(any())).thenReturn(List.of(first, second));

        InterviewSessionResponse response = service.finish(session.getId(), "alice");

        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.overallScore()).isEqualByComparingTo("75.0");
        assertThat(response.summary())
                .contains("共完成 2 轮", "技术说明清晰", "能够说明方案取舍", "补充量化结果", "补充压测数据");
        verifyNoInteractions(analysisClient);
        verify(sessionMapper).updateById(session);
    }

    private InterviewSessionEntity activeSession() {
        InterviewSessionEntity session = new InterviewSessionEntity();
        session.setId(1L);
        session.setOwnerUsername("alice");
        session.setResumeId(10L);
        session.setJobDescription("Java backend engineer");
        session.setStatus("ACTIVE");
        session.setCurrentQuestion("请介绍项目");
        session.setStartedAt(LocalDateTime.now());
        return session;
    }

    private InterviewTurnEntity completedTurn(
            int turnNo,
            int score,
            String strengths,
            String improvements
    ) {
        InterviewTurnEntity turn = new InterviewTurnEntity();
        turn.setId((long) turnNo);
        turn.setSessionId(1L);
        turn.setTurnNo(turnNo);
        turn.setQuestion("问题 " + turnNo);
        turn.setAnswer("回答 " + turnNo);
        turn.setScore(score);
        turn.setFeedback("反馈 " + turnNo);
        turn.setStrengths(strengths);
        turn.setImprovements(improvements);
        turn.setEvaluationSource("DEEPSEEK");
        turn.setCreateTime(LocalDateTime.now());
        return turn;
    }
}
