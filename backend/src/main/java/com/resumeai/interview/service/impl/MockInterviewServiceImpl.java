package com.resumeai.interview.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.interview.client.AnalysisClient;
import com.resumeai.interview.client.RemoteModels;
import com.resumeai.interview.client.ResumeClient;
import com.resumeai.interview.dto.InterviewSessionResponse;
import com.resumeai.interview.dto.InterviewTurnResponse;
import com.resumeai.interview.dto.StartInterviewRequest;
import com.resumeai.interview.entity.InterviewSessionEntity;
import com.resumeai.interview.entity.InterviewTurnEntity;
import com.resumeai.interview.mapper.InterviewSessionMapper;
import com.resumeai.interview.mapper.InterviewTurnMapper;
import com.resumeai.interview.service.MockInterviewService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * MockInterviewServiceImpl 实现对应领域的核心业务流程。
 */
@Service
@Slf4j
public class MockInterviewServiceImpl implements MockInterviewService {
    private static final int MAX_SESSION_HISTORY_SIZE = 100;
    private final InterviewSessionMapper sessionMapper;
    private final InterviewTurnMapper turnMapper;
    private final ResumeClient resumeClient;
    private final AnalysisClient analysisClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final int maxTurns;

    /**
     * @param sessionMapper 面试会话数据访问器
     * @param turnMapper 面试轮次数据访问器
     * @param resumeClient 简历模块适配器
     * @param analysisClient AI 分析模块适配器
     * @param objectMapper JSON 序列化器
     * @param transactionManager 事务管理器
     * @param maxTurns 单场面试最大轮数
     */
    public MockInterviewServiceImpl(
            InterviewSessionMapper sessionMapper,
            InterviewTurnMapper turnMapper,
            ResumeClient resumeClient,
            AnalysisClient analysisClient,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            @Value("${interview.max-turns:5}") int maxTurns
    ) {
        this.sessionMapper = sessionMapper;
        this.turnMapper = turnMapper;
        this.resumeClient = resumeClient;
        this.analysisClient = analysisClient;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        if (maxTurns < 1) {
            throw new IllegalArgumentException("interview.max-turns 必须大于 0");
        }
        this.maxTurns = maxTurns;
    }

    /**
     * 创建并启动一场模拟面试。
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public InterviewSessionResponse start(StartInterviewRequest request, String username) {
        String jobDescription = request.jobDescription().trim();
        RemoteModels.ResumeDetail resume = loadResume(request.resumeId(), username);
        RemoteModels.QuestionResponse question = unwrap(
                analysisClient.question(
                        new RemoteModels.QuestionRequest(
                                resume.extractedText(),
                                jobDescription,
                                List.of()
                        )
                ),
                "生成面试题失败"
        );

        InterviewSessionEntity session = new InterviewSessionEntity();
        session.setOwnerUsername(username);
        session.setResumeId(request.resumeId());
        session.setJobDescription(jobDescription);
        session.setStatus("ACTIVE");
        session.setCurrentQuestion(question.question());
        session.setStartedAt(LocalDateTime.now());
        sessionMapper.insert(session);
        log.info(
                "event=interview_started sessionId={} resumeId={} username={} maxTurns={}",
                session.getId(), session.getResumeId(), username, maxTurns
        );
        return toResponse(session, List.of());
    }

    /**
     * 提交当前问题的回答并推进面试流程。
     *
     * @param sessionId 方法调用所需的 sessionId 参数
     *
     * @param answer 方法调用所需的 answer 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public InterviewSessionResponse answer(Long sessionId, String answer, String username) {
        String normalizedAnswer = answer.trim();
        InterviewSessionEntity sessionSnapshot = ownedSession(sessionId, username);
        if (!"ACTIVE".equals(sessionSnapshot.getStatus())) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "该面试已结束");
        }
        List<InterviewTurnEntity> previousTurns = turns(sessionId);
        RemoteModels.ResumeDetail resume = loadResume(sessionSnapshot.getResumeId(), username);
        List<RemoteModels.TurnContext> history = previousTurns.stream()
                .map(this::toContext)
                .toList();
        RemoteModels.EvaluationResponse evaluation = unwrap(
                analysisClient.evaluate(
                        new RemoteModels.EvaluationRequest(
                                resume.extractedText(),
                                sessionSnapshot.getJobDescription(),
                                sessionSnapshot.getCurrentQuestion(),
                                normalizedAnswer,
                                history
                        )
                ),
                "面试评分失败"
        );

        InterviewTurnEntity pendingTurn = createTurn(
                sessionId,
                previousTurns.size() + 1,
                sessionSnapshot.getCurrentQuestion(),
                normalizedAnswer,
                evaluation
        );
        List<InterviewTurnEntity> allTurns = new ArrayList<>(previousTurns);
        allTurns.add(pendingTurn);

        String nextQuestion = null;
        if (allTurns.size() < maxTurns) {
            List<RemoteModels.TurnContext> nextHistory = allTurns.stream()
                    .map(this::toContext)
                    .toList();
            RemoteModels.QuestionResponse questionResponse = unwrap(
                    analysisClient.question(
                            new RemoteModels.QuestionRequest(
                                    resume.extractedText(),
                                    sessionSnapshot.getJobDescription(),
                                    nextHistory
                            )
                    ),
                    "生成追问失败"
            );
            nextQuestion = questionResponse.question();
        }

        String preparedNextQuestion = nextQuestion;
        InterviewSessionResponse response = transactionTemplate.execute(status -> persistAnswer(
                sessionSnapshot,
                pendingTurn,
                allTurns,
                preparedNextQuestion,
                username
        ));
        if (response == null) {
            throw new IllegalStateException("保存面试回答失败");
        }
        return response;
    }

    /**
     * 提前结束模拟面试并汇总得分。
     *
     * @param sessionId 方法调用所需的 sessionId 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Transactional
    @Override
    public InterviewSessionResponse finish(Long sessionId, String username) {
        InterviewSessionEntity session = ownedSessionForUpdate(sessionId, username);
        List<InterviewTurnEntity> interviewTurns = turns(sessionId);
        if (interviewTurns.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "至少回答一道题后才能结束面试"
            );
        }
        if (!"COMPLETED".equals(session.getStatus())) {
            complete(session, interviewTurns);
        }
        log.info(
                "event=interview_finished sessionId={} username={} turns={} score={}",
                sessionId, username, interviewTurns.size(), session.getOverallScore()
        );
        return toResponse(session, interviewTurns);
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public List<InterviewSessionResponse> list(String username) {
        return sessionMapper.selectList(new LambdaQueryWrapper<InterviewSessionEntity>()
                .eq(InterviewSessionEntity::getOwnerUsername, username)
                .orderByDesc(InterviewSessionEntity::getStartedAt)
                .orderByDesc(InterviewSessionEntity::getId)
                .last("LIMIT " + MAX_SESSION_HISTORY_SIZE))
                .stream()
                .map(session -> toResponse(session, List.of()))
                .toList();
    }

    /**
     * 查询当前用户拥有的指定资源详情。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    @Transactional(readOnly = true)
    public InterviewSessionResponse detail(Long id, String username) {
        InterviewSessionEntity session = ownedSession(id, username);
        return toResponse(session, turns(id));
    }

    private void complete(InterviewSessionEntity session, List<InterviewTurnEntity> turns) {
        BigDecimal average = BigDecimal.valueOf(
                        turns.stream()
                                .mapToInt(InterviewTurnEntity::getScore)
                                .average()
                                .orElse(0)
                )
                .setScale(1, RoundingMode.HALF_UP);
        session.setStatus("COMPLETED");
        session.setCurrentQuestion(null);
        session.setOverallScore(average);
        session.setSummary(buildSummary(average, turns));
        session.setFinishedAt(LocalDateTime.now());
        sessionMapper.updateById(session);
    }

    /**
     * 使用已经持久化的逐轮评价生成确定性报告，不额外依赖模型服务。
     * 这样即使模型在面试结束时不可用，用户仍能拿到包含得分、优势和改进项的总结。
     */
    private String buildSummary(BigDecimal average, List<InterviewTurnEntity> turns) {
        List<String> strengths = turns.stream()
                .flatMap(turn -> fromJson(turn.getStrengths()).stream())
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .limit(3)
                .toList();
        List<String> improvements = turns.stream()
                .flatMap(turn -> fromJson(turn.getImprovements()).stream())
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .limit(3)
                .toList();

        String level = average.doubleValue() >= 80
                ? "整体表现良好"
                : average.doubleValue() >= 60 ? "基础能力已体现" : "当前回答仍需系统补强";
        String strengthText = strengths.isEmpty() ? "暂未识别出稳定优势" : String.join("；", strengths);
        String improvementText = improvements.isEmpty()
                ? "建议补充 STAR 结构、项目细节和量化结果"
                : String.join("；", improvements);
        return "共完成 " + turns.size() + " 轮，综合评分 " + average.toPlainString() + " 分。"
                + level + "。优势：" + strengthText + "。待提升：" + improvementText + "。";
    }

    private InterviewSessionResponse persistAnswer(
            InterviewSessionEntity sessionSnapshot,
            InterviewTurnEntity pendingTurn,
            List<InterviewTurnEntity> allTurns,
            String nextQuestion,
            String username
    ) {
        InterviewSessionEntity session = ownedSessionForUpdate(sessionSnapshot.getId(), username);
        if (!"ACTIVE".equals(session.getStatus())
                || !Objects.equals(session.getCurrentQuestion(), sessionSnapshot.getCurrentQuestion())) {
            log.info("Rejected stale interview answer: sessionId={}", sessionSnapshot.getId());
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "面试状态已更新，请刷新后重试"
            );
        }

        try {
            turnMapper.insert(pendingTurn);
        } catch (DuplicateKeyException exception) {
            log.info(
                    "Rejected duplicate interview answer: sessionId={}, turnNo={}",
                    pendingTurn.getSessionId(),
                    pendingTurn.getTurnNo()
            );
            throw new BusinessException(
                    ErrorCode.DUPLICATE_SUBMISSION,
                    "本题已提交，请刷新后继续"
            );
        }

        if (allTurns.size() >= maxTurns) {
            complete(session, allTurns);
        } else {
            session.setCurrentQuestion(nextQuestion);
            sessionMapper.updateById(session);
        }
        log.info(
                "event=interview_answer_saved sessionId={} turnNo={} username={} score={} status={}",
                session.getId(), pendingTurn.getTurnNo(), username, pendingTurn.getScore(), session.getStatus()
        );
        return toResponse(session, allTurns);
    }

    private InterviewTurnEntity createTurn(
            Long sessionId,
            int turnNo,
            String question,
            String answer,
            RemoteModels.EvaluationResponse evaluation
    ) {
        InterviewTurnEntity turn = new InterviewTurnEntity();
        turn.setSessionId(sessionId);
        turn.setTurnNo(turnNo);
        turn.setQuestion(question);
        turn.setAnswer(answer);
        turn.setScore(Math.max(0, Math.min(100, evaluation.score())));
        turn.setFeedback(evaluation.feedback());
        turn.setStrengths(toJson(evaluation.strengths()));
        turn.setImprovements(toJson(evaluation.improvements()));
        turn.setEvaluationSource(evaluation.source());
        turn.setCreateTime(LocalDateTime.now());
        return turn;
    }

    private RemoteModels.ResumeDetail loadResume(Long id, String username) {
        RemoteModels.ResumeDetail resume = unwrap(resumeClient.detail(id, username), "读取简历失败");
        if (!"PARSED".equals(resume.status()) || resume.extractedText() == null || resume.extractedText().isBlank()) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "简历尚未解析完成");
        }
        return resume;
    }

    private InterviewSessionEntity ownedSession(Long id, String username) {
        return requireOwnedSession(new LambdaQueryWrapper<InterviewSessionEntity>()
                .eq(InterviewSessionEntity::getId, id)
                .eq(InterviewSessionEntity::getOwnerUsername, username)
                .last("LIMIT 1"));
    }

    private InterviewSessionEntity ownedSessionForUpdate(Long id, String username) {
        return requireOwnedSession(new LambdaQueryWrapper<InterviewSessionEntity>()
                .eq(InterviewSessionEntity::getId, id)
                .eq(InterviewSessionEntity::getOwnerUsername, username)
                .last("LIMIT 1 FOR UPDATE"));
    }

    private InterviewSessionEntity requireOwnedSession(
            LambdaQueryWrapper<InterviewSessionEntity> query
    ) {
        InterviewSessionEntity session = sessionMapper.selectOne(query);
        if (session == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "面试会话不存在");
        }
        return session;
    }

    private List<InterviewTurnEntity> turns(Long sessionId) {
        return turnMapper.selectList(new LambdaQueryWrapper<InterviewTurnEntity>()
                .eq(InterviewTurnEntity::getSessionId, sessionId)
                .orderByAsc(InterviewTurnEntity::getTurnNo));
    }

    private RemoteModels.TurnContext toContext(InterviewTurnEntity turn) {
        return new RemoteModels.TurnContext(
                turn.getQuestion(),
                turn.getAnswer(),
                turn.getScore(),
                turn.getFeedback()
        );
    }

    private <T> T unwrap(ApiResponse<T> response, String fallbackMessage) {
        if (response == null || !response.success() || response.data() == null) {
            String message = response == null || response.message() == null
                    ? fallbackMessage
                    : response.message();
            throw new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR, message);
        }
        return response.data();
    }

    private InterviewSessionResponse toResponse(
            InterviewSessionEntity session,
            List<InterviewTurnEntity> turns
    ) {
        return new InterviewSessionResponse(
                session.getId(),
                session.getResumeId(),
                session.getJobDescription(),
                session.getStatus(),
                session.getCurrentQuestion(),
                session.getOverallScore(),
                session.getSummary(),
                session.getStartedAt(),
                session.getFinishedAt(),
                turns.stream().map(this::toTurnResponse).toList()
        );
    }

    private InterviewTurnResponse toTurnResponse(InterviewTurnEntity turn) {
        return new InterviewTurnResponse(
                turn.getId(),
                turn.getTurnNo(),
                turn.getQuestion(),
                turn.getAnswer(),
                turn.getScore(),
                turn.getFeedback(),
                fromJson(turn.getStrengths()),
                fromJson(turn.getImprovements()),
                turn.getEvaluationSource(),
                turn.getCreateTime()
        );
    }

    private String toJson(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception exception) {
            log.warn("Failed to serialize interview feedback; using an empty JSON array", exception);
            return "[]";
        }
    }

    private List<String> fromJson(String value) {
        try {
            return value == null
                    ? List.of()
                    : objectMapper.readValue(value, new TypeReference<>() {
                    });
        } catch (Exception exception) {
            log.warn("Failed to deserialize stored interview feedback; using an empty list", exception);
            return List.of();
        }
    }
}
