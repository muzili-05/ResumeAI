<script setup lang="ts">
import type { AgentExecutionTrace, AgentToolCallStatus, AgentToolCallTrace } from '../api/types'

const props = defineProps<{
  trace: AgentExecutionTrace | null
  loading: boolean
  error: string
}>()

defineEmits<{
  retry: []
}>()

const STEP_LABELS: Record<string, string> = {
  ANALYZE_JD: '分析岗位 JD',
  EXTRACT_EVIDENCE: '提取简历证据',
  ANALYZE_GAP: '分析能力差距',
  REWRITE_RESUME: '生成候选改写',
  FACT_CHECK: '检查结果结构',
  GENERATE_REPORT: '组装最终报告',
}

const PLAN_REJECTION_MESSAGES: Record<string, string> = {
  PLAN_INPUT_SCHEMA_INVALID: '规划输入未通过结构契约校验。',
  PLAN_SCHEMA_INVALID: '候选计划未通过结构契约校验。',
  PLAN_DUPLICATE_NODE_ID: '候选计划包含重复节点。',
  PLAN_DUPLICATE_STEP_TYPE: '候选计划包含重复步骤。',
  PLAN_UNKNOWN_STEP_TYPE: '候选计划包含未知步骤。',
  PLAN_REQUIRED_STEP_MISSING: '候选计划缺少必选步骤。',
  PLAN_NODE_ID_MISMATCH: '候选计划节点与服务端策略不一致。',
  PLAN_UNKNOWN_TOOL: '候选计划包含未授权工具。',
  PLAN_DEPENDENCY_INVALID: '候选计划的依赖关系不合法。',
  PLAN_CYCLE_DETECTED: '候选计划包含循环依赖。',
  PLAN_STEP_LIMIT_EXCEEDED: '候选计划超过步骤预算。',
  PLAN_TOOL_BUDGET_EXCEEDED: '候选计划超过工具调用预算。',
  PLAN_MODEL_BUDGET_EXCEEDED: '候选计划超过模型调用预算。',
  PLAN_DEADLINE_INFEASIBLE: '候选计划无法在运行截止时间内完成。',
  AGENT_PLAN_SCHEMA_INVALID: '候选计划未通过结构契约校验。',
  AGENT_PLAN_UNKNOWN_TOOL: '候选计划包含未授权工具。',
  AGENT_PLAN_DEPENDENCY_INVALID: '候选计划的依赖关系不合法。',
  AGENT_PLAN_CYCLE_DETECTED: '候选计划包含循环依赖。',
  AGENT_PLAN_REQUIRED_STEP_MISSING: '候选计划缺少必选步骤。',
  AGENT_PLAN_STEP_LIMIT_EXCEEDED: '候选计划超过步骤预算。',
  AGENT_PLAN_TOOL_BUDGET_EXCEEDED: '候选计划超过工具调用预算。',
  AGENT_PLAN_MODEL_BUDGET_EXCEEDED: '候选计划超过模型调用预算。',
  AGENT_PLAN_DEADLINE_EXCEEDED: '候选计划无法在运行截止时间内完成。',
}

const CALL_ERROR_MESSAGES: Record<string, string> = {
  TOOL_TIMEOUT: '工具调用超过单次截止时间。',
  TOOL_SCHEMA_INVALID: '工具输出未通过结构契约校验。',
  TOOL_UPSTREAM_UNAVAILABLE: '上游服务暂不可用，可在预算内重试。',
  TOOL_EXECUTION_FAILED: '工具未能安全完成。',
  TOOL_WAIT_INTERRUPTED: '等待工具结果时执行线程被中断。',
  TOOL_CANCELLED_DURING_WAIT: '等待期间工具调用已取消。',
  STALE_RECOVERED: '本次调用已由恢复执行器取代。',
  AGENT_TOOL_TIMEOUT: '工具调用超过单次截止时间。',
  AGENT_TOOL_SCHEMA_INVALID: '工具输出未通过结构契约校验。',
  AGENT_TOOL_NOT_ALLOWED: '工具不在当前工作流白名单中。',
  AGENT_TOOL_BUDGET_EXCEEDED: '调用被预算策略拒绝。',
  AGENT_EXECUTION_SUPERSEDED: '本次执行已被更新的执行令牌取代。',
  AGENT_RUN_CANCELLED: '运行已取消，调用结果不会写入。',
}

function stepLabel(stepType: string) {
  return STEP_LABELS[stepType] ?? '受控步骤'
}

function callsFor(nodeId: string) {
  return (props.trace?.calls ?? [])
    .filter((call) => call.planNodeId === nodeId)
    .sort((left, right) => left.attemptNo - right.attemptNo || left.callNo - right.callNo)
}

function callStatusLabel(status: AgentToolCallStatus) {
  const labels: Record<AgentToolCallStatus, string> = {
    RUNNING: '执行中',
    SUCCEEDED: '成功',
    FAILED: '失败',
    TIMED_OUT: '超时',
    SUPERSEDED: '已被取代',
    CANCELLED: '已取消',
    REJECTED: '已拒绝',
  }
  return labels[status]
}

function callStatusType(status: AgentToolCallStatus) {
  if (status === 'SUCCEEDED') return 'success'
  if (status === 'RUNNING') return 'primary'
  if (status === 'FAILED' || status === 'TIMED_OUT' || status === 'REJECTED') return 'danger'
  return 'warning'
}

function nodeStatus(nodeId: string) {
  const calls = callsFor(nodeId)
  return calls.length ? callStatusLabel(calls[calls.length - 1].status) : '等待调用'
}

function nodeStatusType(nodeId: string) {
  const calls = callsFor(nodeId)
  return calls.length ? callStatusType(calls[calls.length - 1].status) : 'info'
}

function rejectionMessage(code: string | null) {
  if (!code) return '计划仍在等待受控策略校验。'
  return PLAN_REJECTION_MESSAGES[code] ?? '候选计划未通过安全策略，未执行任何业务工具。'
}

function callErrorMessage(call: AgentToolCallTrace) {
  if (!call.errorCode) return ''
  return CALL_ERROR_MESSAGES[call.errorCode] ?? '工具调用未安全完成，详细输入输出已隐藏。'
}

function shortHash(value: string | null) {
  return value ? `${value.slice(0, 12)}…` : '尚未生成'
}

function deadlineLabel(value: string) {
  return value.replace('T', ' ').replace(/(?:Z|[+-]\d{2}:\d{2})$/, '')
}
</script>

<template>
  <section
    class="content-card compact-card execution-trace-panel"
    aria-label="Agent 受约束计划与工具调用轨迹"
  >
    <div class="execution-trace-heading">
      <div>
        <span class="eyebrow">CONTROLLED EXECUTION</span>
        <h2>受约束计划与工具调用</h2>
        <p class="muted">
          Planner 只能选择已注册工具；此处仅展示脱敏审计字段，不展示简历、JD 或模型原始报文。
        </p>
      </div>
      <el-tag v-if="trace" type="primary">revision {{ trace.traceRevision }}</el-tag>
    </div>

    <el-skeleton v-if="loading" :rows="5" animated data-testid="execution-trace-loading" />

    <div v-else-if="error" class="execution-trace-error" role="alert">
      <el-alert
        title="执行轨迹暂不可用"
        :description="error"
        type="warning"
        :closable="false"
        show-icon
      />
      <el-button type="primary" plain @click="$emit('retry')">重新加载执行轨迹</el-button>
    </div>

    <template v-else-if="trace">
      <div class="execution-budget" aria-label="Agent 执行预算">
        <div>
          <strong>{{ trace.plan.nodes.length }} / {{ trace.budget.maxSteps }}</strong>
          <span>计划步骤</span>
        </div>
        <div>
          <strong>{{ trace.budget.usedToolCalls }} / {{ trace.budget.maxToolCalls }}</strong>
          <span>工具调用</span>
        </div>
        <div>
          <strong>{{ trace.budget.usedModelCalls }} / {{ trace.budget.maxModelCalls }}</strong>
          <span>模型调用</span>
        </div>
        <div>
          <strong>{{ deadlineLabel(trace.budget.deadlineAt) }}</strong>
          <span>运行截止时间</span>
        </div>
      </div>

      <el-alert
        v-if="trace.plan.status === 'PENDING'"
        title="Planner 正在生成候选计划"
        description="计划通过结构、依赖、白名单和预算校验前，不会执行任何业务工具。"
        type="info"
        :closable="false"
        show-icon
      />

      <el-alert
        v-else-if="trace.plan.status === 'REJECTED'"
        title="候选计划已被拒绝"
        :description="rejectionMessage(trace.plan.rejectionCode)"
        type="error"
        :closable="false"
        show-icon
        data-testid="plan-rejected"
      />

      <template v-else>
        <div class="plan-contract-row">
          <div>
            <span>计划哈希</span>
            <code>{{ shortHash(trace.plan.planHash) }}</code>
          </div>
          <div>
            <span>Planner</span>
            <code>{{ trace.plan.plannerVersion }}</code>
          </div>
          <div>
            <span>策略</span>
            <code>{{ trace.plan.policyVersion }}</code>
          </div>
          <el-tag type="success">计划已通过</el-tag>
        </div>

        <ol class="execution-node-list">
          <li
            v-for="node in trace.plan.nodes"
            :key="node.nodeId"
            class="execution-node"
            :data-plan-node-id="node.nodeId"
          >
            <header>
              <div class="execution-node-order">{{ node.stepNo }}</div>
              <div class="execution-node-title">
                <span class="muted">{{ node.stepType }}</span>
                <h3>{{ stepLabel(node.stepType) }}</h3>
              </div>
              <el-tag :type="nodeStatusType(node.nodeId)" size="small">
                {{ nodeStatus(node.nodeId) }}
              </el-tag>
            </header>

            <div class="execution-node-contract">
              <code>{{ node.toolName }}@{{ node.toolVersion }}</code>
              <span>{{ node.inputSchema }} → {{ node.outputSchema }}</span>
              <span>
                超时 {{ node.timeoutMs }} ms · 最多 {{ node.maxAttempts }} 次 ·
                {{ node.failurePolicy }}
              </span>
              <span v-if="node.dependsOn.length"> 依赖：{{ node.dependsOn.join('、') }} </span>
              <span v-else>无业务节点依赖</span>
            </div>

            <div v-if="callsFor(node.nodeId).length" class="tool-call-list">
              <article
                v-for="call in callsFor(node.nodeId)"
                :key="call.id"
                class="tool-call-card"
                :data-tool-call-id="call.id"
              >
                <div class="tool-call-heading">
                  <b>调用 #{{ call.callNo }} · 尝试 {{ call.attemptNo }}</b>
                  <el-tag :type="callStatusType(call.status)" size="small">
                    {{ callStatusLabel(call.status) }}
                  </el-tag>
                </div>
                <div class="tool-call-meta">
                  <span
                    >输入哈希 <code>{{ shortHash(call.inputHash) }}</code></span
                  >
                  <span v-if="call.outputHash">
                    输出哈希 <code>{{ shortHash(call.outputHash) }}</code>
                  </span>
                  <span v-if="call.resultSource">来源 {{ call.resultSource }}</span>
                  <span v-if="call.latencyMs !== null">耗时 {{ call.latencyMs }} ms</span>
                  <span>模型预算 {{ call.modelCallCost }}</span>
                </div>
                <p v-if="callErrorMessage(call)" class="tool-call-error">
                  {{ callErrorMessage(call) }}
                </p>
              </article>
            </div>
            <p v-else class="tool-call-empty">尚未产生工具调用审计记录。</p>
          </li>
        </ol>
      </template>
    </template>
  </section>
</template>

<style scoped>
.execution-trace-panel {
  margin-bottom: 22px !important;
}

.execution-trace-heading,
.execution-node > header,
.tool-call-heading,
.plan-contract-row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.execution-trace-heading,
.tool-call-heading {
  justify-content: space-between;
}

.execution-trace-heading h2 {
  margin: 5px 0 7px;
}

.execution-trace-heading p {
  margin: 0;
}

.execution-trace-error {
  display: grid;
  justify-items: start;
  gap: 12px;
  margin-top: 18px;
}

.execution-budget {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin: 20px 0;
}

.execution-budget > div {
  display: flex;
  flex-direction: column;
  padding: 14px;
  border: 1px solid #dbeafe;
  border-radius: 10px;
  background: #f8fbff;
}

.execution-budget strong {
  overflow-wrap: anywhere;
  color: #1d4ed8;
  font-size: 18px;
}

.execution-budget span,
.plan-contract-row span,
.execution-node-contract,
.tool-call-meta,
.tool-call-empty {
  color: #64748b;
  font-size: 12px;
}

.plan-contract-row {
  align-items: center;
  flex-wrap: wrap;
  margin: 18px 0;
  padding: 12px 14px;
  border-radius: 9px;
  background: #f8fafc;
}

.plan-contract-row > div {
  display: flex;
  align-items: center;
  gap: 7px;
}

.plan-contract-row code,
.execution-node-contract code,
.tool-call-meta code {
  overflow-wrap: anywhere;
  color: #334155;
}

.execution-node-list {
  display: grid;
  gap: 14px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.execution-node {
  padding: 16px;
  border: 1px solid #dbe3ee;
  border-radius: 12px;
  background: #fff;
}

.execution-node > header {
  align-items: center;
}

.execution-node-order {
  display: grid;
  flex: 0 0 30px;
  width: 30px;
  height: 30px;
  place-items: center;
  border-radius: 50%;
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 700;
}

.execution-node-title {
  flex: 1;
  min-width: 0;
}

.execution-node-title h3 {
  margin: 2px 0 0;
}

.execution-node-contract {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin: 12px 0;
}

.tool-call-list {
  display: grid;
  gap: 8px;
}

.tool-call-card {
  padding: 12px;
  border-left: 3px solid #60a5fa;
  border-radius: 8px;
  background: #f8fafc;
}

.tool-call-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin-top: 8px;
}

.tool-call-error {
  margin: 8px 0 0;
  color: #b91c1c;
  font-size: 13px;
}

.tool-call-empty {
  margin: 9px 0 0;
}

@media (max-width: 720px) {
  .execution-trace-heading {
    align-items: flex-start;
    flex-direction: column;
  }

  .execution-budget {
    grid-template-columns: 1fr 1fr;
  }
}
</style>
