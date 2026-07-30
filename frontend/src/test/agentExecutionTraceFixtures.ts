import type { AgentExecutionTrace, AgentPlanNode, AgentToolCallTrace } from '../api/types'
import {
  A3_TOOL_TRACE_CONTRACTS,
  A3_TRACE_CONTRACT,
  A4_TOOL_TRACE_CONTRACTS,
  A4_TRACE_CONTRACT,
} from '../utils/agentExecutionTrace'

const STARTED_AT = '2026-07-28T12:00:00'
const FINISHED_AT = '2026-07-28T12:00:01'
const CALL_DEADLINE = '2026-07-28T12:01:00'
const RUN_DEADLINE = '2026-07-28T12:05:00'

export function buildValidAgentExecutionTrace(runId = 201, traceRevision = 6): AgentExecutionTrace {
  return buildTrace(
    A3_TRACE_CONTRACT.workflowVersion,
    A3_TOOL_TRACE_CONTRACTS,
    runId,
    traceRevision,
  )
}

export function buildValidA4AgentExecutionTrace(
  runId = 401,
  traceRevision = 8,
): AgentExecutionTrace {
  return buildTrace(
    A4_TRACE_CONTRACT.workflowVersion,
    A4_TOOL_TRACE_CONTRACTS,
    runId,
    traceRevision,
  )
}

function buildTrace(
  workflowVersion: string,
  contracts: readonly (typeof A3_TOOL_TRACE_CONTRACTS)[number][] | typeof A4_TOOL_TRACE_CONTRACTS,
  runId: number,
  traceRevision: number,
): AgentExecutionTrace {
  const nodes = buildPlanNodes(contracts)
  const calls = nodes.map((node, index) => buildSucceededCall(node, index + 1))
  return {
    runId,
    workflowVersion,
    traceRevision,
    plan: {
      artifactId: 3_001,
      planHash: 'a'.repeat(64),
      plannerVersion: A3_TRACE_CONTRACT.plannerVersion,
      policyVersion: A3_TRACE_CONTRACT.policyVersion,
      status: 'ACCEPTED',
      rejectionCode: null,
      nodes,
    },
    budget: {
      maxSteps: 8,
      maxToolCalls: 12,
      usedToolCalls: calls.length,
      maxModelCalls: 2,
      usedModelCalls: calls.reduce((total, call) => total + call.modelCallCost, 0),
      runTimeoutMs: 600_000,
      stepTimeoutMs: 45_000,
      stepMaxAttempts: 2,
      deadlineAt: RUN_DEADLINE,
    },
    calls,
  }
}

export function buildPendingAgentExecutionTrace(
  runId = 201,
  traceRevision = 0,
): AgentExecutionTrace {
  return {
    runId,
    workflowVersion: A3_TRACE_CONTRACT.workflowVersion,
    traceRevision,
    plan: {
      artifactId: null,
      planHash: null,
      plannerVersion: A3_TRACE_CONTRACT.plannerVersion,
      policyVersion: A3_TRACE_CONTRACT.policyVersion,
      status: 'PENDING',
      rejectionCode: null,
      nodes: [],
    },
    budget: {
      maxSteps: 8,
      maxToolCalls: 12,
      usedToolCalls: 0,
      maxModelCalls: 2,
      usedModelCalls: 0,
      runTimeoutMs: 600_000,
      stepTimeoutMs: 45_000,
      stepMaxAttempts: 2,
      deadlineAt: RUN_DEADLINE,
    },
    calls: [],
  }
}

export function buildRejectedAgentExecutionTrace(
  rejectionCode = 'PLAN_UNKNOWN_TOOL',
): AgentExecutionTrace {
  const trace = buildPendingAgentExecutionTrace(201, 1)
  trace.plan.status = 'REJECTED'
  trace.plan.rejectionCode = rejectionCode
  return trace
}

function buildPlanNodes(
  contracts: readonly {
    nodeId: string
    stepType: string
    artifactType: string
    toolName: string
    toolVersion: string
    inputSchema: string
    outputSchema: string
    schemaVersion: string
    dependsOn: readonly string[]
    timeoutMs: number
    maxAttempts: number
    modelCallCost: number
  }[],
): AgentPlanNode[] {
  return contracts.map((contract, index) => {
    return {
      nodeId: contract.nodeId,
      stepId: 1_002 + index,
      stepNo: 3 + index,
      stepType: contract.stepType,
      artifactType: contract.artifactType,
      toolName: contract.toolName,
      toolVersion: contract.toolVersion,
      inputSchema: contract.inputSchema,
      outputSchema: contract.outputSchema,
      schemaVersion: contract.schemaVersion,
      dependsOn: [...contract.dependsOn],
      timeoutMs: contract.timeoutMs,
      maxAttempts: contract.maxAttempts,
      modelCallCost: contract.modelCallCost,
      failurePolicy: 'RETRY_THEN_FAIL',
    }
  })
}

function buildSucceededCall(node: AgentPlanNode, index: number): AgentToolCallTrace {
  return {
    id: 4_000 + index,
    stepId: node.stepId!,
    stepNo: node.stepNo,
    stepType: node.stepType,
    planNodeId: node.nodeId,
    attemptNo: 1,
    callNo: 1,
    toolName: node.toolName,
    toolVersion: node.toolVersion,
    inputSchema: node.inputSchema,
    outputSchema: node.outputSchema,
    schemaVersion: node.schemaVersion,
    status: 'SUCCEEDED',
    inputHash: index.toString(16).padStart(64, '0'),
    outputHash: (index + 10).toString(16).padStart(64, '0'),
    inputArtifactIds: index === 1 ? [] : [2_000 + index - 1],
    resultArtifactId: 2_000 + index,
    modelCallCost: node.modelCallCost,
    resultSource: node.modelCallCost === 1 ? 'MODEL' : 'RULE',
    latencyMs: 20 + index,
    errorCode: null,
    retryable: false,
    startedAt: STARTED_AT,
    deadlineAt: CALL_DEADLINE,
    finishedAt: FINISHED_AT,
  }
}
