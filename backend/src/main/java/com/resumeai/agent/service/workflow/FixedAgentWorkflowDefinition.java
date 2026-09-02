package com.resumeai.agent.service.workflow;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.workflow.AgentStepDefinition;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Career Agent 的版本化步骤目录。
 *
 * <p>A2 的七步定义必须永久保留，才能恢复升级前尚未结束的 Run。A3 增加独立
 * PLAN 检查点；计划通过前只物化前两步，通过后才原子物化六个白名单业务节点。</p>
 */
@Component
public class FixedAgentWorkflowDefinition {

    private static final List<AgentStepDefinition> V2_STEPS = List.of(
            step(1, AgentStepType.VALIDATE_GOAL, AgentArtifactType.GOAL_VALIDATION,
                    "校验目标岗位描述与简历版本"),
            toolStep(2, AgentStepType.ANALYZE_JD, AgentArtifactType.JD_PROFILE,
                    "将岗位原文拆成带位置的强类型要求",
                    AgentToolContracts.JD_ANALYZER),
            toolStep(3, AgentStepType.EXTRACT_EVIDENCE,
                    AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                    "提取带稳定 ID 与原文位置的简历证据",
                    AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR),
            toolStep(4, AgentStepType.ANALYZE_GAP, AgentArtifactType.GAP_ANALYSIS,
                    "按 JD 要求与证据引用生成保守判断",
                    AgentToolContracts.GAP_ANALYZER),
            step(5, AgentStepType.REWRITE_RESUME, AgentArtifactType.REWRITE_DRAFT,
                    "基于差距分析生成简历改写草稿"),
            step(6, AgentStepType.FACT_CHECK, AgentArtifactType.FACT_CHECK_REPORT,
                    "执行结构完整性检查，不宣称事实真实性保证"),
            step(7, AgentStepType.GENERATE_REPORT, AgentArtifactType.FINAL_REPORT,
                    "汇总最终简历优化报告")
    );

    private static final List<AgentStepDefinition> V3_STEPS = List.of(
            step(1, AgentStepType.VALIDATE_GOAL, AgentArtifactType.GOAL_VALIDATION,
                    "校验目标、所有权与不可变内容版本"),
            step(2, AgentStepType.PLAN, AgentArtifactType.EXECUTION_PLAN,
                    "生成并验证只包含白名单节点的受控计划"),
            toolStep(3, AgentStepType.ANALYZE_JD, AgentArtifactType.JD_PROFILE,
                    "将岗位原文拆成带位置的强类型要求",
                    AgentToolContracts.JD_ANALYZER),
            toolStep(4, AgentStepType.EXTRACT_EVIDENCE,
                    AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                    "提取带稳定 ID 与原文位置的简历证据",
                    AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR),
            toolStep(5, AgentStepType.ANALYZE_GAP, AgentArtifactType.GAP_ANALYSIS,
                    "按 JD 要求与证据引用生成保守判断",
                    AgentToolContracts.GAP_ANALYZER),
            toolStep(6, AgentStepType.REWRITE_RESUME,
                    AgentArtifactType.REWRITE_DRAFT,
                    "通过注册工具生成候选改写，不宣称事实已验证",
                    AgentToolContracts.RESUME_DRAFT_GENERATOR),
            toolStep(7, AgentStepType.FACT_CHECK,
                    AgentArtifactType.FACT_CHECK_REPORT,
                    "执行结构与证据链检查，完整事实门禁属于 A4",
                    AgentToolContracts.STRUCTURE_FACT_CHECKER),
            toolStep(8, AgentStepType.GENERATE_REPORT,
                    AgentArtifactType.FINAL_REPORT,
                    "汇总最终简历优化报告",
                    AgentToolContracts.REPORT_ASSEMBLER)
    );

    private static final List<AgentStepDefinition> V4_STEPS = List.of(
            step(1, AgentStepType.VALIDATE_GOAL, AgentArtifactType.GOAL_VALIDATION,
                    "校验目标、所有权与不可变内容版本"),
            step(2, AgentStepType.PLAN, AgentArtifactType.EXECUTION_PLAN,
                    "生成并验证只包含白名单节点的受控计划"),
            toolStep(3, AgentStepType.ANALYZE_JD, AgentArtifactType.JD_PROFILE,
                    "将岗位原文拆成带位置的强类型要求",
                    AgentToolContracts.JD_ANALYZER),
            toolStep(4, AgentStepType.EXTRACT_EVIDENCE,
                    AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                    "提取带稳定 ID 与原文位置的简历证据",
                    AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR),
            toolStep(5, AgentStepType.ANALYZE_GAP, AgentArtifactType.GAP_ANALYSIS,
                    "按 JD 要求与证据引用生成保守判断",
                    AgentToolContracts.GAP_ANALYZER),
            toolStep(6, AgentStepType.REWRITE_RESUME,
                    AgentArtifactType.REWRITE_DRAFT,
                    "生成候选改写，所有事实必须经过下一步门禁",
                    AgentToolContracts.RESUME_DRAFT_GENERATOR),
            toolStep(7, AgentStepType.FACT_CHECK,
                    AgentArtifactType.FACT_CHECK_REPORT,
                    "逐 Claim 绑定简历证据或进入版本化人工确认",
                    AgentToolContracts.EVIDENCE_FACT_CHECKER),
            toolStep(8, AgentStepType.GENERATE_REPORT,
                    AgentArtifactType.FINAL_REPORT,
                    "只从事实门禁安全草稿组装最终报告",
                    AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER)
    );

    private final String activeVersion;
    private final List<AgentStepDefinition> activeSteps;

    public FixedAgentWorkflowDefinition(AgentRuntimeProperties properties) {
        this.activeVersion = requireSupported(properties.getWorkflowVersion());
        this.activeSteps = steps(activeVersion);
    }

    /** 返回新建 Run 使用的不可修改步骤定义。 */
    public List<AgentStepDefinition> steps() {
        return activeSteps;
    }

    /** 按持久化版本解释历史 Run。 */
    public List<AgentStepDefinition> steps(String workflowVersion) {
        return switch (requireSupported(workflowVersion)) {
            case AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION -> V2_STEPS;
            case AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION -> V3_STEPS;
            case AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION -> V4_STEPS;
            default -> throw new IllegalStateException("已校验版本不可能进入该分支");
        };
    }

    /** 新 Run 初始物化的步骤；A3 的后六步必须等待计划检查点。 */
    public List<AgentStepDefinition> bootstrapSteps(String workflowVersion) {
        List<AgentStepDefinition> versioned = steps(workflowVersion);
        if (AgentRuntimeProperties.isControlledWorkflowVersion(workflowVersion)) {
            return versioned.subList(0, 2);
        }
        return versioned;
    }

    public AgentStepDefinition require(int stepNo) {
        return require(activeVersion, stepNo);
    }

    public AgentStepDefinition require(String workflowVersion, int stepNo) {
        List<AgentStepDefinition> versioned = steps(workflowVersion);
        if (stepNo < 1 || stepNo > versioned.size()) {
            throw new IllegalArgumentException("未知 Agent 步骤号: " + stepNo);
        }
        return versioned.get(stepNo - 1);
    }

    public int totalSteps() {
        return activeSteps.size();
    }

    public int totalSteps(String workflowVersion) {
        return steps(workflowVersion).size();
    }

    public boolean isControlled(String workflowVersion) {
        return AgentRuntimeProperties.isControlledWorkflowVersion(
                requireSupported(workflowVersion)
        );
    }

    public boolean isFactHuman(String workflowVersion) {
        return AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                requireSupported(workflowVersion)
        );
    }

    private String requireSupported(String workflowVersion) {
        if (!AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION.equals(workflowVersion)
                && !AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION.equals(
                workflowVersion
        )
                && !AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                workflowVersion
        )) {
            throw new IllegalArgumentException(
                    "不支持的 Agent 工作流版本: " + workflowVersion
            );
        }
        return workflowVersion;
    }

    private static AgentStepDefinition step(
            int stepNo,
            AgentStepType stepType,
            AgentArtifactType artifactType,
            String inputSummary
    ) {
        return new AgentStepDefinition(
                stepNo,
                stepType,
                artifactType,
                inputSummary,
                null
        );
    }

    private static AgentStepDefinition toolStep(
            int stepNo,
            AgentStepType stepType,
            AgentArtifactType artifactType,
            String inputSummary,
            AgentToolContract toolContract
    ) {
        return new AgentStepDefinition(
                stepNo,
                stepType,
                artifactType,
                inputSummary,
                toolContract
        );
    }
}
