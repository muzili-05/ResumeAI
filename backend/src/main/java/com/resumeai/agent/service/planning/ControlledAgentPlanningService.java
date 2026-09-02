package com.resumeai.agent.service.planning;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.planning.AgentPlanValidator;
import com.resumeai.agent.planning.ExecutionPlan;
import com.resumeai.agent.planning.FixedSixNodePlanner;
import com.resumeai.agent.planning.PlanningInput;
import com.resumeai.agent.planning.RunBudgetSnapshot;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.model.AiJobType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 从冻结输入与 Run Policy 生成 A3 受控计划。
 *
 * <p>Planner 只看到目标枚举和内容版本；原始 JD、简历正文以及用户指令不会进入
 * 节点/工具选择上下文。</p>
 */
@Component
@RequiredArgsConstructor
public class ControlledAgentPlanningService {
    private final AgentRunInputService runInputService;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final FixedSixNodePlanner planner;
    private final AgentPlanValidator validator;

    public ExecutionPlan plan(AiJobEntity job, AgentRunEntity run) {
        if (job == null
                || run == null
                || !AgentRuntimeProperties.isControlledWorkflowVersion(
                run.getWorkflowVersion()
        )
                || !Objects.equals(job.getId(), run.getAiJobId())
                || !Objects.equals(job.getResumeId(), run.getResumeId())) {
            throw new IllegalStateException("受控 Planner 的 Run 上下文不一致");
        }
        var inputSnapshot = runInputService.require(run.getId());
        var policy = runPolicyMapper.findByRunId(run.getId());
        if (policy == null) {
            throw new IllegalStateException("A3 Run 缺少冻结执行策略");
        }
        PlanningInput input = new PlanningInput(
                AiJobType.valueOf(job.getJobType()),
                run.getWorkflowVersion(),
                inputSnapshot.getResumeContentVersion(),
                inputSnapshot.getJdContentVersion()
        );
        RunBudgetSnapshot budget = new RunBudgetSnapshot(
                policy.getMaxSteps(),
                policy.getMaxToolCalls(),
                policy.getMaxModelCalls(),
                policy.getRunTimeoutMs(),
                policy.getStepTimeoutMs(),
                policy.getStepMaxAttempts()
        );
        return validator.validate(
                input,
                planner.create(input),
                budget,
                policy.getPlannerVersion(),
                policy.getPolicyVersion()
        );
    }
}
