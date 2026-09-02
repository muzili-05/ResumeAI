package com.resumeai.agent.service.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.artifact.AgentArtifactReader;
import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.workflow.AgentStepDefinition;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunInputEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.input.ContentVersionFactory;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.service.planning.ControlledAgentPlanningService;
import com.resumeai.agent.tool.AgentJsonSchemaValidator;
import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolRunner;
import com.resumeai.agent.tool.AuditedAgentToolRunner;
import com.resumeai.agent.tool.EvidenceTraceabilityValidator;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.agent.tool.impl.GapAnalyzerTool;
import com.resumeai.agent.tool.impl.JdAnalyzerTool;
import com.resumeai.agent.tool.impl.EvidenceFactCheckerTool;
import com.resumeai.agent.tool.impl.FactGatedReportAssemblerTool;
import com.resumeai.agent.tool.impl.ReportAssemblerTool;
import com.resumeai.agent.tool.impl.ResumeDraftGeneratorTool;
import com.resumeai.agent.tool.impl.ResumeEvidenceExtractorTool;
import com.resumeai.agent.tool.impl.StructureFactCheckerTool;
import com.resumeai.agent.tool.model.GapAnalysisModels;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.tool.model.FactGatedReportModels;
import com.resumeai.agent.tool.model.JdAnalysisModels;
import com.resumeai.agent.tool.model.ReportAssemblyModels;
import com.resumeai.agent.tool.model.ResumeDraftModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.model.StructureFactCheckModels;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeAnalysisService;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A2 固定七步执行器。
 *
 * <p>步骤 2～4 直接调用三个强类型工具并保存自描述 Artifact。它仍没有 Planner 或
 * 动态工具选择；第 5 步才复用旧分析能力生成候选文案，A4 再实现改写事实门禁。</p>
 */
@Component
@RequiredArgsConstructor
public class FixedAgentStepExecutor {
    private final FixedAgentWorkflowDefinition workflow;
    private final AgentArtifactReader artifactReader;
    private final AgentRunInputService runInputService;
    private final ContentVersionFactory contentVersionFactory;
    private final ResumeService resumeService;
    private final ResumeAnalysisService analysisService;
    private final AgentToolRunner toolRunner;
    private final AgentJsonSchemaValidator schemaValidator;
    private final EvidenceTraceabilityValidator traceabilityValidator;
    private final JdAnalyzerTool jdAnalyzerTool;
    private final ResumeEvidenceExtractorTool evidenceExtractorTool;
    private final GapAnalyzerTool gapAnalyzerTool;
    private final ResumeDraftGeneratorTool draftGeneratorTool;
    private final StructureFactCheckerTool structureFactCheckerTool;
    private final ReportAssemblerTool reportAssemblerTool;
    private final EvidenceFactCheckerTool evidenceFactCheckerTool;
    private final FactGatedReportAssemblerTool factGatedReportAssemblerTool;
    private final ControlledAgentPlanningService planningService;
    private final AuditedAgentToolRunner auditedToolRunner;
    private final HumanConfirmationPersistenceService
            humanConfirmationPersistence;
    private final ObjectMapper objectMapper;

    public AgentStepOutput execute(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        AgentStepDefinition expected = workflow.require(
                run.getWorkflowVersion(),
                step.getStepNo()
        );
        if (!expected.stepType().name().equals(step.getStepType())) {
            throw new IllegalStateException(
                    "步骤协议不一致，stepId=" + step.getId()
            );
        }
        AgentStepType type = expected.stepType();
        if (workflow.isControlled(run.getWorkflowVersion())
                && type != AgentStepType.VALIDATE_GOAL
                && type != AgentStepType.PLAN) {
            throw new IllegalStateException(
                    "A3 业务节点必须通过带执行令牌的审计入口"
            );
        }
        return switch (type) {
            case VALIDATE_GOAL -> validateGoal(job, run);
            case PLAN -> plan(job, run);
            case ANALYZE_JD -> analyzeJobDescription(job, run, step);
            case EXTRACT_EVIDENCE -> extractEvidence(job, run, step);
            case ANALYZE_GAP -> analyzeGap(job, run, step);
            case REWRITE_RESUME -> rewriteResume(job, run);
            case FACT_CHECK -> factCheck(run);
            case GENERATE_REPORT -> generateReport(run);
        };
    }

    /**
     * Processor 使用的受控入口；历史 A2 Run 自动回到原七步实现。
     */
    public AgentStepOutput execute(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity claimedStep,
            String executionToken
    ) {
        if (!workflow.isControlled(run.getWorkflowVersion())) {
            return execute(job, run, claimedStep);
        }
        AgentStepDefinition expected = workflow.require(
                run.getWorkflowVersion(),
                claimedStep.getStepNo()
        );
        if (!expected.stepType().name().equals(claimedStep.getStepType())) {
            throw new IllegalStateException(
                    "步骤协议不一致，stepId=" + claimedStep.getId()
            );
        }
        return switch (expected.stepType()) {
            case VALIDATE_GOAL -> validateGoal(job, run);
            case PLAN -> plan(job, run);
            case ANALYZE_JD -> analyzeJobDescriptionControlled(
                    job, run, claimedStep, executionToken
            );
            case EXTRACT_EVIDENCE -> extractEvidenceControlled(
                    job, run, claimedStep, executionToken
            );
            case ANALYZE_GAP -> analyzeGapControlled(
                    job, run, claimedStep, executionToken
            );
            case REWRITE_RESUME -> rewriteResumeControlled(
                    job, run, claimedStep, executionToken
            );
            case FACT_CHECK -> workflow.isFactHuman(run.getWorkflowVersion())
                    ? factCheckV4(job, run, claimedStep, executionToken)
                    : factCheckControlled(
                    job, run, claimedStep, executionToken
            );
            case GENERATE_REPORT ->
                    workflow.isFactHuman(run.getWorkflowVersion())
                            ? generateReportV4(
                            job,
                            run,
                            claimedStep,
                            executionToken
                    )
                            : generateReportControlled(
                            job,
                            run,
                            claimedStep,
                            executionToken
                    );
        };
    }

    private AgentStepOutput plan(AiJobEntity job, AgentRunEntity run) {
        var plan = planningService.plan(job, run);
        return AgentStepOutput.checkpoint(
                AgentArtifactType.EXECUTION_PLAN,
                plan,
                "受控计划已通过白名单、DAG 与冻结预算校验"
        );
    }

    private AgentStepOutput validateGoal(AiJobEntity job, AgentRunEntity run) {
        if (job.getJobDescription() == null || job.getJobDescription().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "目标岗位描述为空");
        }
        if (!Objects.equals(job.getResumeId(), run.getResumeId())) {
            throw new IllegalStateException("Run 与 AI Job 的简历编号不一致");
        }
        AgentRunInputEntity input = runInputService.require(run.getId());
        var jdVersion = contentVersionFactory.jobDescription(job.getJobDescription());
        if (!jdVersion.value().equals(input.getJdContentVersion())
                || !jdVersion.textSha256().equals(input.getJdTextSha256())) {
            throw new IllegalStateException("Run 的 JD 内容版本与任务输入不一致");
        }
        var artifact = new GoalValidationArtifact(
                true,
                run.getGoalType(),
                run.getResumeId(),
                input.getResumeContentVersion(),
                input.getJdContentVersion(),
                input.getExtractionVersion(),
                input.getResumeTextSha256(),
                input.getJdTextSha256()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.GOAL_VALIDATION,
                artifact,
                "目标与不可变内容版本校验通过"
        );
    }

    private AgentStepOutput analyzeJobDescription(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        AgentRunInputEntity runInput = runInputService.require(run.getId());
        JdAnalysisModels.Input input = new JdAnalysisModels.Input(
                job.getJobDescription(),
                runInput.getJdContentVersion()
        );
        ToolArtifactEnvelope<JdAnalysisModels.Profile> envelope = toolRunner.run(
                jdAnalyzerTool,
                context(job, run, step),
                input,
                List.of(),
                null,
                runInput.getJdContentVersion()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.JD_PROFILE,
                envelope,
                "已提取 " + envelope.data().requirements().size()
                        + " 条可追溯岗位要求"
        );
    }

    private AgentStepOutput extractEvidence(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        ResumeDetail resume = requireParsedResume(
                job.getResumeId(),
                job.getOwnerUsername()
        );
        AgentRunInputEntity runInput = runInputService.require(run.getId());
        var currentVersion = contentVersionFactory.resume(resume.extractedText());
        if (!currentVersion.value().equals(runInput.getResumeContentVersion())
                || !currentVersion.textSha256().equals(runInput.getResumeTextSha256())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历正文已更新，请重新创建优化任务"
            );
        }
        AgentArtifactReader.VerifiedArtifact goal = artifactReader.read(
                run.getId(),
                AgentStepType.VALIDATE_GOAL,
                AgentArtifactType.GOAL_VALIDATION
        );
        ResumeEvidenceModels.Input input = new ResumeEvidenceModels.Input(
                resume.id(),
                runInput.getResumeContentVersion(),
                runInput.getResumeTextSha256(),
                resume.extractedText()
        );
        ToolArtifactEnvelope<ResumeEvidenceModels.EvidenceSet> envelope =
                toolRunner.run(
                        evidenceExtractorTool,
                        context(job, run, step),
                        input,
                        List.of(goal.artifact().getId()),
                        runInput.getResumeContentVersion(),
                        null
                );
        return AgentStepOutput.checkpointWithEvidence(
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                envelope,
                "已提取 " + envelope.data().evidence().size()
                        + " 条带原文位置的证据",
                envelope.data().evidence()
        );
    }

    private AgentStepOutput analyzeGap(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        ToolArtifactData<JdAnalysisModels.Profile> jd = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_JD,
                AgentArtifactType.JD_PROFILE,
                jdAnalyzerTool,
                JdAnalysisModels.Profile.class
        );
        ToolArtifactData<ResumeEvidenceModels.EvidenceSet> evidence = readToolOutput(
                run.getId(),
                AgentStepType.EXTRACT_EVIDENCE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                evidenceExtractorTool,
                ResumeEvidenceModels.EvidenceSet.class
        );
        AgentRunInputEntity runInput = runInputService.require(run.getId());
        requireVersion(jd.content().jdContentVersion(), runInput.getJdContentVersion(), "JD");
        requireVersion(
                evidence.content().resumeContentVersion(),
                runInput.getResumeContentVersion(),
                "简历"
        );
        GapAnalysisModels.Input input = new GapAnalysisModels.Input(
                jd.artifactId(),
                evidence.artifactId(),
                jd.content(),
                evidence.content()
        );
        ToolArtifactEnvelope<GapAnalysisModels.GapReport> envelope = toolRunner.run(
                gapAnalyzerTool,
                context(job, run, step),
                input,
                List.of(jd.artifactId(), evidence.artifactId()),
                runInput.getResumeContentVersion(),
                runInput.getJdContentVersion()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.GAP_ANALYSIS,
                envelope,
                "证据判断：匹配 " + envelope.data().matchedCount()
                        + "，部分 " + envelope.data().partialCount()
                        + "，未知 " + envelope.data().unknownCount()
        );
    }

    private AgentStepOutput rewriteResume(AiJobEntity job, AgentRunEntity run) {
        GapAnalysisModels.GapReport gap = readGap(run.getId());
        AnalysisModels.ResumeOptimization candidate = analysisService.optimize(
                job.getResumeId(),
                job.getJobDescription(),
                job.getOwnerUsername()
        );
        if (candidate == null) {
            throw new BusinessException(
                    ErrorCode.UPSTREAM_SERVICE_ERROR,
                    "分析能力返回空结果"
            );
        }
        RewriteDraft draft = new RewriteDraft(
                candidate.optimizedSummary(),
                safeList(candidate.rewrittenHighlights()),
                safeList(candidate.suggestions()),
                candidate.source(),
                gap.score()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.REWRITE_DRAFT,
                draft,
                "已生成候选改写；事实引用门禁将在 A4 完成"
        );
    }

    private AgentStepOutput factCheck(AgentRunEntity run) {
        var jd = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_JD,
                AgentArtifactType.JD_PROFILE,
                jdAnalyzerTool,
                JdAnalysisModels.Profile.class
        );
        var evidence = readToolOutput(
                run.getId(),
                AgentStepType.EXTRACT_EVIDENCE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                evidenceExtractorTool,
                ResumeEvidenceModels.EvidenceSet.class
        );
        GapAnalysisModels.GapReport gap = readGap(run.getId());
        RewriteDraft draft = readPlain(
                run.getId(),
                AgentStepType.REWRITE_RESUME,
                AgentArtifactType.REWRITE_DRAFT,
                RewriteDraft.class
        );
        traceabilityValidator.validateGapReport(jd.content(), evidence.content(), gap);

        List<String> failedChecks = new ArrayList<>();
        if (gap.score() < 0 || gap.score() > 100) {
            failedChecks.add("scoreRange");
        }
        if (isBlank(draft.optimizedSummary())) {
            failedChecks.add("optimizedSummary");
        }
        if (draft.rewrittenHighlights() == null || draft.suggestions() == null) {
            failedChecks.add("requiredLists");
        }
        if (isBlank(draft.source())) {
            failedChecks.add("resultSource");
        }
        if (!failedChecks.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.UPSTREAM_SERVICE_ERROR,
                    "优化结果结构不完整: " + String.join(",", failedChecks)
            );
        }
        FactCheckReport report = new FactCheckReport(
                true,
                List.of(
                        "scoreRange",
                        "optimizedSummary",
                        "requiredLists",
                        "resultSource",
                        "gapEvidenceTraceability"
                ),
                "A2 已校验 JD 能力判断的证据引用；尚未校验候选改写中的每项事实，"
                        + "完整事实门禁属于 A4"
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.FACT_CHECK_REPORT,
                report,
                "结构与能力判断证据链检查通过（改写事实门禁属于 A4）"
        );
    }

    private AgentStepOutput generateReport(AgentRunEntity run) {
        GapAnalysisModels.GapReport gap = readGap(run.getId());
        RewriteDraft draft = readPlain(
                run.getId(),
                AgentStepType.REWRITE_RESUME,
                AgentArtifactType.REWRITE_DRAFT,
                RewriteDraft.class
        );
        FactCheckReport check = readPlain(
                run.getId(),
                AgentStepType.FACT_CHECK,
                AgentArtifactType.FACT_CHECK_REPORT,
                FactCheckReport.class
        );
        if (!check.passed()) {
            throw new IllegalStateException("结构与证据链检查未通过，不能生成最终报告");
        }
        List<String> matched = gap.findings().stream()
                .filter(item -> item.status() == GapAnalysisModels.EvidenceStatus.MATCHED)
                .map(GapAnalysisModels.Finding::requirementText)
                .toList();
        List<String> unconfirmed = gap.findings().stream()
                .filter(item -> item.status() != GapAnalysisModels.EvidenceStatus.MATCHED)
                .map(GapAnalysisModels.Finding::requirementText)
                .toList();
        AnalysisModels.ResumeOptimization result =
                new AnalysisModels.ResumeOptimization(
                        gap.score(),
                        matched,
                        unconfirmed,
                        draft.optimizedSummary(),
                        draft.rewrittenHighlights(),
                        draft.suggestions(),
                        draft.source()
                );
        return AgentStepOutput.finalReport(
                AgentArtifactType.FINAL_REPORT,
                result,
                "最终报告已生成；未确认项保持保守标记"
        );
    }

    private AgentStepOutput analyzeJobDescriptionControlled(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        AgentRunInputEntity runInput = runInputService.require(run.getId());
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                jdAnalyzerTool,
                context(job, run, step),
                new JdAnalysisModels.Input(
                        job.getJobDescription(),
                        runInput.getJdContentVersion()
                ),
                List.of(),
                null,
                runInput.getJdContentVersion()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.JD_PROFILE,
                result.envelope(),
                "已提取 " + result.envelope().data().requirements().size()
                        + " 条可追溯岗位要求"
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput extractEvidenceControlled(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        ResumeDetail resume = requireParsedResume(
                job.getResumeId(),
                job.getOwnerUsername()
        );
        AgentRunInputEntity runInput = runInputService.require(run.getId());
        var currentVersion = contentVersionFactory.resume(resume.extractedText());
        if (!currentVersion.value().equals(runInput.getResumeContentVersion())
                || !currentVersion.textSha256().equals(
                runInput.getResumeTextSha256()
        )) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历正文已更新，请重新创建优化任务"
            );
        }
        var goal = artifactReader.read(
                run.getId(),
                AgentStepType.VALIDATE_GOAL,
                AgentArtifactType.GOAL_VALIDATION
        );
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                evidenceExtractorTool,
                context(job, run, step),
                new ResumeEvidenceModels.Input(
                        resume.id(),
                        runInput.getResumeContentVersion(),
                        runInput.getResumeTextSha256(),
                        resume.extractedText()
                ),
                List.of(goal.artifact().getId()),
                runInput.getResumeContentVersion(),
                null
        );
        return AgentStepOutput.checkpointWithEvidence(
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                result.envelope(),
                "已提取 " + result.envelope().data().evidence().size()
                        + " 条带原文位置的证据",
                result.envelope().data().evidence()
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput analyzeGapControlled(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        var jd = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_JD,
                AgentArtifactType.JD_PROFILE,
                jdAnalyzerTool,
                JdAnalysisModels.Profile.class
        );
        var evidence = readToolOutput(
                run.getId(),
                AgentStepType.EXTRACT_EVIDENCE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                evidenceExtractorTool,
                ResumeEvidenceModels.EvidenceSet.class
        );
        AgentRunInputEntity runInput = runInputService.require(run.getId());
        requireVersion(
                jd.content().jdContentVersion(),
                runInput.getJdContentVersion(),
                "JD"
        );
        requireVersion(
                evidence.content().resumeContentVersion(),
                runInput.getResumeContentVersion(),
                "简历"
        );
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                gapAnalyzerTool,
                context(job, run, step),
                new GapAnalysisModels.Input(
                        jd.artifactId(),
                        evidence.artifactId(),
                        jd.content(),
                        evidence.content()
                ),
                List.of(jd.artifactId(), evidence.artifactId()),
                runInput.getResumeContentVersion(),
                runInput.getJdContentVersion()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.GAP_ANALYSIS,
                result.envelope(),
                "证据判断：匹配 " + result.envelope().data().matchedCount()
                        + "，部分 " + result.envelope().data().partialCount()
                        + "，未知 " + result.envelope().data().unknownCount()
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput rewriteResumeControlled(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        GapAnalysisModels.GapReport gap = readGap(run.getId());
        var gapArtifact = artifactReader.read(
                run.getId(),
                AgentStepType.ANALYZE_GAP,
                AgentArtifactType.GAP_ANALYSIS
        );
        AgentRunInputEntity input = runInputService.require(run.getId());
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                draftGeneratorTool,
                context(job, run, step),
                new ResumeDraftModels.Input(
                        run.getResumeId(),
                        job.getJobDescription(),
                        gapArtifact.artifact().getId(),
                        input.getResumeContentVersion(),
                        input.getJdContentVersion(),
                        gap.score()
                ),
                List.of(gapArtifact.artifact().getId()),
                input.getResumeContentVersion(),
                input.getJdContentVersion()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.REWRITE_DRAFT,
                result.envelope(),
                "已生成候选改写；逐事实证据门禁将在 A4 完成"
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput factCheckControlled(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        var jd = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_JD,
                AgentArtifactType.JD_PROFILE,
                jdAnalyzerTool,
                JdAnalysisModels.Profile.class
        );
        var evidence = readToolOutput(
                run.getId(),
                AgentStepType.EXTRACT_EVIDENCE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                evidenceExtractorTool,
                ResumeEvidenceModels.EvidenceSet.class
        );
        var gap = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_GAP,
                AgentArtifactType.GAP_ANALYSIS,
                gapAnalyzerTool,
                GapAnalysisModels.GapReport.class
        );
        var draft = readToolOutput(
                run.getId(),
                AgentStepType.REWRITE_RESUME,
                AgentArtifactType.REWRITE_DRAFT,
                draftGeneratorTool,
                ResumeDraftModels.Draft.class
        );
        traceabilityValidator.validateGapReport(
                jd.content(),
                evidence.content(),
                gap.content()
        );
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                structureFactCheckerTool,
                context(job, run, step),
                new StructureFactCheckModels.Input(
                        gap.artifactId(),
                        draft.artifactId(),
                        gap.content().score(),
                        draft.content()
                ),
                List.of(gap.artifactId(), draft.artifactId()),
                draft.content().resumeContentVersion(),
                draft.content().jdContentVersion()
        );
        return AgentStepOutput.checkpoint(
                AgentArtifactType.FACT_CHECK_REPORT,
                result.envelope(),
                "结构与能力判断证据链检查通过（逐事实门禁属于 A4）"
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput generateReportControlled(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        var gap = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_GAP,
                AgentArtifactType.GAP_ANALYSIS,
                gapAnalyzerTool,
                GapAnalysisModels.GapReport.class
        );
        var draft = readToolOutput(
                run.getId(),
                AgentStepType.REWRITE_RESUME,
                AgentArtifactType.REWRITE_DRAFT,
                draftGeneratorTool,
                ResumeDraftModels.Draft.class
        );
        var factCheck = readToolOutput(
                run.getId(),
                AgentStepType.FACT_CHECK,
                AgentArtifactType.FACT_CHECK_REPORT,
                structureFactCheckerTool,
                StructureFactCheckModels.Report.class
        );
        List<String> matched = gap.content().findings().stream()
                .filter(item ->
                        item.status() == GapAnalysisModels.EvidenceStatus.MATCHED)
                .map(GapAnalysisModels.Finding::requirementText)
                .toList();
        List<String> unconfirmed = gap.content().findings().stream()
                .filter(item ->
                        item.status() != GapAnalysisModels.EvidenceStatus.MATCHED)
                .map(GapAnalysisModels.Finding::requirementText)
                .toList();
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                reportAssemblerTool,
                context(job, run, step),
                new ReportAssemblyModels.Input(
                        gap.artifactId(),
                        draft.artifactId(),
                        factCheck.artifactId(),
                        gap.content().score(),
                        matched,
                        unconfirmed,
                        draft.content(),
                        factCheck.content()
                ),
                List.of(
                        gap.artifactId(),
                        draft.artifactId(),
                        factCheck.artifactId()
                ),
                draft.content().resumeContentVersion(),
                draft.content().jdContentVersion()
        );
        ReportAssemblyModels.Report report = result.envelope().data();
        AnalysisModels.ResumeOptimization finalResult =
                new AnalysisModels.ResumeOptimization(
                        report.score(),
                        report.matchedSkills(),
                        report.missingSkills(),
                        report.optimizedSummary(),
                        report.rewrittenHighlights(),
                        report.suggestions(),
                        report.source()
                );
        return AgentStepOutput.finalReport(
                AgentArtifactType.FINAL_REPORT,
                result.envelope(),
                finalResult,
                "最终报告已生成；未确认项保持保守标记"
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput factCheckV4(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        var jd = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_JD,
                AgentArtifactType.JD_PROFILE,
                jdAnalyzerTool,
                JdAnalysisModels.Profile.class
        );
        var evidence = readToolOutput(
                run.getId(),
                AgentStepType.EXTRACT_EVIDENCE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                evidenceExtractorTool,
                ResumeEvidenceModels.EvidenceSet.class
        );
        var gap = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_GAP,
                AgentArtifactType.GAP_ANALYSIS,
                gapAnalyzerTool,
                GapAnalysisModels.GapReport.class
        );
        var draft = readToolOutput(
                run.getId(),
                AgentStepType.REWRITE_RESUME,
                AgentArtifactType.REWRITE_DRAFT,
                draftGeneratorTool,
                ResumeDraftModels.Draft.class
        );
        traceabilityValidator.validateGapReport(
                jd.content(),
                evidence.content(),
                gap.content()
        );
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                evidenceFactCheckerTool,
                context(job, run, step),
                new EvidenceFactCheckModels.Input(
                        evidence.artifactId(),
                        gap.artifactId(),
                        draft.artifactId(),
                        gap.content().score(),
                        evidence.content(),
                        draft.content(),
                        humanConfirmationPersistence.answeredConfirmations(
                                run,
                                step
                        )
                ),
                List.of(
                        evidence.artifactId(),
                        gap.artifactId(),
                        draft.artifactId()
                ),
                draft.content().resumeContentVersion(),
                draft.content().jdContentVersion()
        );
        AgentStepOutput output = Boolean.TRUE.equals(
                result.envelope().data().passed()
        )
                ? AgentStepOutput.checkpoint(
                AgentArtifactType.FACT_CHECK_REPORT,
                result.envelope(),
                "逐事实证据门禁通过"
        )
                : AgentStepOutput.waitingForHuman(
                AgentArtifactType.FACT_CHECK_REPORT,
                result.envelope(),
                "存在缺少证据的候选事实，等待用户逐项确认"
        );
        return output.withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private AgentStepOutput generateReportV4(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        var gap = readToolOutput(
                run.getId(),
                AgentStepType.ANALYZE_GAP,
                AgentArtifactType.GAP_ANALYSIS,
                gapAnalyzerTool,
                GapAnalysisModels.GapReport.class
        );
        var factCheck = readToolOutput(
                run.getId(),
                AgentStepType.FACT_CHECK,
                AgentArtifactType.FACT_CHECK_REPORT,
                evidenceFactCheckerTool,
                EvidenceFactCheckModels.Report.class
        );
        List<String> matched = gap.content().findings().stream()
                .filter(item ->
                        item.status() == GapAnalysisModels.EvidenceStatus.MATCHED)
                .map(GapAnalysisModels.Finding::requirementText)
                .toList();
        List<String> unconfirmed = gap.content().findings().stream()
                .filter(item ->
                        item.status() != GapAnalysisModels.EvidenceStatus.MATCHED)
                .map(GapAnalysisModels.Finding::requirementText)
                .toList();
        var result = auditedToolRunner.run(
                run,
                step,
                executionToken,
                factGatedReportAssemblerTool,
                context(job, run, step),
                new FactGatedReportModels.Input(
                        gap.artifactId(),
                        factCheck.artifactId(),
                        matched,
                        unconfirmed,
                        factCheck.content()
                ),
                List.of(gap.artifactId(), factCheck.artifactId()),
                factCheck.content().safeDraft().resumeContentVersion(),
                factCheck.content().safeDraft().jdContentVersion()
        );
        var report = result.envelope().data();
        AnalysisModels.ResumeOptimization finalResult =
                new AnalysisModels.ResumeOptimization(
                        report.score(),
                        report.matchedSkills(),
                        report.missingSkills(),
                        report.optimizedSummary(),
                        report.rewrittenHighlights(),
                        report.suggestions(),
                        report.source()
                );
        return AgentStepOutput.finalReport(
                AgentArtifactType.FINAL_REPORT,
                result.envelope(),
                finalResult,
                "最终报告仅包含事实门禁允许发布的内容"
        ).withToolCall(
                result.toolCallId(),
                result.latencyMs(),
                result.resultSource()
        );
    }

    private GapAnalysisModels.GapReport readGap(Long runId) {
        var gap = readToolOutput(
                runId,
                AgentStepType.ANALYZE_GAP,
                AgentArtifactType.GAP_ANALYSIS,
                gapAnalyzerTool,
                GapAnalysisModels.GapReport.class
        );
        var jd = artifactReader.read(
                runId,
                AgentStepType.ANALYZE_JD,
                AgentArtifactType.JD_PROFILE
        );
        var evidence = artifactReader.read(
                runId,
                AgentStepType.EXTRACT_EVIDENCE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT
        );
        if (!Objects.equals(
                gap.content().jdProfileArtifactId(),
                jd.artifact().getId()
        ) || !Objects.equals(
                gap.content().evidenceArtifactId(),
                evidence.artifact().getId()
        ) || !sameIdSet(
                gap.inputArtifactIds(),
                List.of(jd.artifact().getId(), evidence.artifact().getId())
        ) || !Objects.equals(
                gap.resumeContentVersion(),
                gap.content().resumeContentVersion()
        ) || !Objects.equals(
                gap.jdContentVersion(),
                gap.content().jdContentVersion()
        )) {
            throw new IllegalStateException("差距报告没有引用当前检查点的输入产物");
        }
        return gap.content();
    }

    private <O> ToolArtifactData<O> readToolOutput(
            Long runId,
            AgentStepType stepType,
            AgentArtifactType artifactType,
            AgentTool<?, O> tool,
            Class<O> outputType
    ) {
        AgentArtifactReader.VerifiedArtifact verified = artifactReader.read(
                runId,
                stepType,
                artifactType
        );
        JsonNode envelope = verified.content();
        AgentToolContract expected = tool.contract();
        requireText(envelope, "toolName", expected.toolName());
        requireText(envelope, "toolVersion", expected.toolVersion());
        requireText(envelope, "inputSchema", expected.inputSchema());
        requireText(envelope, "outputSchema", expected.outputSchema());
        requireText(envelope, "schemaVersion", expected.schemaVersion());
        String inputHash = envelope.path("inputHash").asText("");
        if (!inputHash.matches("[0-9a-f]{64}")) {
            throw new IllegalStateException("工具 Artifact inputHash 格式不正确");
        }
        List<Long> inputArtifactIds = new ArrayList<>();
        JsonNode inputIds = envelope.get("inputArtifactIds");
        if (inputIds == null || !inputIds.isArray()) {
            throw new IllegalStateException("工具 Artifact 缺少 inputArtifactIds");
        }
        for (JsonNode inputId : inputIds) {
            if (!inputId.canConvertToLong() || inputId.asLong() <= 0) {
                throw new IllegalStateException("工具 Artifact 输入产物编号不正确");
            }
            inputArtifactIds.add(inputId.asLong());
        }
        if (inputArtifactIds.stream().distinct().count() != inputArtifactIds.size()) {
            throw new IllegalStateException("工具 Artifact 重复引用输入产物");
        }
        String resumeContentVersion = nullableText(
                envelope,
                "resumeContentVersion"
        );
        String jdContentVersion = nullableText(envelope, "jdContentVersion");
        JsonNode data = envelope.get("data");
        if (data == null || data.isNull()) {
            throw new IllegalStateException("工具 Artifact 缺少 data");
        }
        schemaValidator.validate(
                data,
                expected.outputSchemaResource(),
                expected.outputSchema()
        );
        try {
            O content = objectMapper.treeToValue(data, outputType);
            if (content instanceof JdAnalysisModels.Profile profile
                    && (resumeContentVersion != null
                    || !Objects.equals(
                    jdContentVersion,
                    profile.jdContentVersion()
            ))) {
                throw new IllegalStateException("JD 工具 envelope 内容版本不一致");
            }
            if (content instanceof ResumeEvidenceModels.EvidenceSet set
                    && (jdContentVersion != null
                    || !Objects.equals(
                    resumeContentVersion,
                    set.resumeContentVersion()
            ))) {
                throw new IllegalStateException("证据工具 envelope 内容版本不一致");
            }
            return new ToolArtifactData<>(
                    verified.artifact().getId(),
                    content,
                    List.copyOf(inputArtifactIds),
                    resumeContentVersion,
                    jdContentVersion
            );
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "工具 Artifact 类型不兼容: " + expected.outputSchema(),
                    exception
            );
        }
    }

    private <T> T readPlain(
            Long runId,
            AgentStepType stepType,
            AgentArtifactType type,
            Class<T> targetType
    ) {
        try {
            return objectMapper.treeToValue(
                    artifactReader.read(runId, stepType, type).content(),
                    targetType
            );
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Agent 产物类型不兼容: " + type.name(),
                    exception
            );
        }
    }

    private AgentToolContext context(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        return new AgentToolContext(
                run.getId(),
                step.getId(),
                job.getOwnerUsername(),
                run.getResumeId()
        );
    }

    private ResumeDetail requireParsedResume(Long resumeId, String username) {
        ResumeDetail resume = resumeService.findById(resumeId, username)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "简历不存在"
                ));
        if (resume.status() != ResumeStatus.PARSED
                || resume.extractedText() == null
                || resume.extractedText().isBlank()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历尚未解析完成"
            );
        }
        return resume;
    }

    private void requireText(JsonNode node, String field, String expected) {
        if (!expected.equals(node.path(field).asText(null))) {
            throw new IllegalStateException(
                    "工具 Artifact 契约不一致，字段=" + field
            );
        }
    }

    private void requireVersion(String actual, String expected, String label) {
        if (!Objects.equals(actual, expected)) {
            throw new IllegalStateException(label + "内容版本不一致");
        }
    }

    private String nullableText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalStateException(
                    "工具 Artifact 内容版本格式不正确，字段=" + field
            );
        }
        return value.asText();
    }

    private boolean sameIdSet(List<Long> first, List<Long> second) {
        return first.size() == second.size()
                && first.containsAll(second)
                && second.containsAll(first);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private List<String> safeList(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    private record GoalValidationArtifact(
            boolean valid,
            String goalType,
            Long resumeId,
            String resumeContentVersion,
            String jdContentVersion,
            String extractionVersion,
            String resumeTextSha256,
            String jdTextSha256
    ) {
    }

    private record RewriteDraft(
            String optimizedSummary,
            List<String> rewrittenHighlights,
            List<String> suggestions,
            String source,
            int evidenceScore
    ) {
    }

    private record FactCheckReport(
            boolean passed,
            List<String> checks,
            String scopeNote
    ) {
    }

    private record ToolArtifactData<T>(
            Long artifactId,
            T content,
            List<Long> inputArtifactIds,
            String resumeContentVersion,
            String jdContentVersion
    ) {
    }
}
