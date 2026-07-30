<script setup lang="ts">
import type { GapFindingStatus, ResumeEvidence } from '../api/types'
import type { AgentEvidenceTrace } from '../utils/agentEvidence'

defineProps<{
  trace: AgentEvidenceTrace | null
  loading: boolean
  error: string
}>()

defineEmits<{
  retry: []
}>()

function findingStatusLabel(status: GapFindingStatus) {
  const labels: Record<GapFindingStatus, string> = {
    MATCHED: '有证据支持',
    PARTIAL: '部分支持',
    UNKNOWN: 'UNKNOWN · 无法判断',
  }
  return labels[status]
}

function findingStatusType(status: GapFindingStatus) {
  if (status === 'MATCHED') return 'success'
  if (status === 'PARTIAL') return 'warning'
  return 'info'
}

function sourceLocation(evidence: ResumeEvidence) {
  const line =
    evidence.lineStart === evidence.lineEnd
      ? `第 ${evidence.lineStart} 行`
      : `第 ${evidence.lineStart}–${evidence.lineEnd} 行`
  const page = evidence.sourcePage === null ? '' : `第 ${evidence.sourcePage} 页 · `
  return `${evidence.sectionName} · ${page}${line} · 字符 ${evidence.sourceStart}–${evidence.sourceEnd}`
}
</script>

<template>
  <section class="content-card compact-card evidence-trace-panel" aria-label="JD 与简历证据追溯">
    <div class="evidence-trace-heading">
      <div>
        <span class="eyebrow">EVIDENCE TRACE</span>
        <h2>JD 要求与证据追溯</h2>
        <p class="muted">逐项查看岗位要求、简历原文证据和能力判断，结论不会替用户补造经历。</p>
      </div>
      <el-tag v-if="trace" type="primary">追溯 {{ trace.totalRequirements }} 项要求</el-tag>
    </div>

    <el-alert
      title="A3 已提供受约束规划，事实补充仍需人工确认"
      description="NEED_CONFIRMATION 表示当前简历证据不足；A3 不会让 Planner 补造经历，在线补充并恢复运行属于 A4。"
      type="info"
      :closable="false"
      show-icon
      class="evidence-boundary-alert"
    />

    <el-skeleton v-if="loading" :rows="5" animated data-testid="evidence-trace-loading" />

    <div v-else-if="error" class="evidence-trace-error" role="alert">
      <el-alert
        title="依据追溯暂不可用"
        :description="error"
        type="warning"
        :closable="false"
        show-icon
      />
      <el-button type="primary" plain @click="$emit('retry')">重新加载依据</el-button>
    </div>

    <template v-else-if="trace">
      <div class="evidence-trace-summary" aria-label="证据结论统计">
        <div>
          <strong>{{ trace.score }}</strong
          ><span>证据匹配分</span>
        </div>
        <div>
          <strong>{{ trace.matchedCount }}</strong
          ><span>有证据支持</span>
        </div>
        <div>
          <strong>{{ trace.partialCount }}</strong
          ><span>部分支持</span>
        </div>
        <div>
          <strong>{{ trace.unknownCount }}</strong
          ><span>无法判断</span>
        </div>
      </div>

      <div class="evidence-requirement-list">
        <article
          v-for="item in trace.items"
          :key="item.requirement.requirementId"
          class="evidence-requirement-card"
          :data-requirement-id="item.requirement.requirementId"
          :data-finding-status="item.finding.status"
        >
          <header>
            <div class="requirement-order">JD {{ item.requirement.order }}</div>
            <div class="requirement-copy">
              <div class="requirement-tags">
                <el-tag size="small" effect="plain">{{ item.requirement.category }}</el-tag>
                <el-tag size="small" effect="plain" type="info">{{
                  item.requirement.priority
                }}</el-tag>
              </div>
              <h3>{{ item.requirement.text }}</h3>
              <span class="source-position">
                JD 第 {{ item.requirement.lineStart }}–{{ item.requirement.lineEnd }} 行 · 字符
                {{ item.requirement.sourceStart }}–{{ item.requirement.sourceEnd }}
              </span>
            </div>
          </header>

          <div class="trace-arrow" aria-hidden="true">↓</div>

          <section class="evidence-block">
            <h4>简历证据</h4>
            <div v-if="item.evidence.length" class="evidence-card-list">
              <article
                v-for="evidence in item.evidence"
                :key="evidence.evidenceId"
                class="evidence-source-card"
                :data-evidence-id="evidence.evidenceId"
              >
                <div class="evidence-source-meta">
                  <code>{{ evidence.evidenceId }}</code>
                  <el-tag size="small" type="success" effect="plain">{{
                    evidence.evidenceType
                  }}</el-tag>
                </div>
                <blockquote>{{ evidence.sourceText }}</blockquote>
                <p>{{ sourceLocation(evidence) }}</p>
              </article>
            </div>
            <div v-else class="evidence-empty">
              <strong>当前简历中未找到可引用证据</strong>
              <span>这表示信息未知，不代表用户一定不具备该能力。</span>
            </div>
          </section>

          <div class="trace-arrow" aria-hidden="true">↓</div>

          <footer class="finding-result">
            <div>
              <span class="finding-caption">能力判断</span>
              <el-tag :type="findingStatusType(item.finding.status)">
                {{ findingStatusLabel(item.finding.status) }}
              </el-tag>
              <el-tag
                v-if="item.finding.action === 'NEED_CONFIRMATION'"
                type="warning"
                effect="dark"
              >
                NEED_CONFIRMATION
              </el-tag>
            </div>
            <p>{{ item.finding.reason }}</p>
            <p v-if="item.finding.confirmationQuestion" class="confirmation-question">
              待确认问题：{{ item.finding.confirmationQuestion }}
            </p>
            <p v-if="item.finding.missingTerms.length" class="missing-terms">
              尚未确认：{{ item.finding.missingTerms.join('、') }}
            </p>
          </footer>
        </article>
      </div>

      <footer class="evidence-tool-versions">
        <span>结构化工具：</span>
        <code v-for="tool in trace.tools" :key="tool.stepType">
          {{ tool.toolName }}@{{ tool.toolVersion }}
        </code>
      </footer>
    </template>
  </section>
</template>

<style scoped>
.evidence-trace-panel {
  margin-bottom: 22px !important;
}

.evidence-trace-heading,
.evidence-requirement-card > header,
.evidence-source-meta,
.finding-result > div,
.evidence-tool-versions {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.evidence-trace-heading {
  justify-content: space-between;
}

.evidence-trace-heading h2 {
  margin: 5px 0 7px;
}

.evidence-trace-heading p {
  margin: 0;
}

.evidence-boundary-alert {
  margin: 18px 0;
}

.evidence-trace-error {
  display: grid;
  justify-items: start;
  gap: 12px;
}

.evidence-trace-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin: 20px 0;
}

.evidence-trace-summary > div {
  display: flex;
  flex-direction: column;
  padding: 14px;
  border: 1px solid #dbeafe;
  border-radius: 10px;
  background: #f8fbff;
}

.evidence-trace-summary strong {
  color: #1d4ed8;
  font-size: 24px;
}

.evidence-trace-summary span,
.source-position,
.finding-caption,
.evidence-source-card p,
.evidence-empty span {
  color: #64748b;
  font-size: 12px;
}

.evidence-requirement-list {
  display: grid;
  gap: 18px;
}

.evidence-requirement-card {
  padding: 18px;
  border: 1px solid #dbe3ee;
  border-radius: 12px;
  background: #fff;
}

.requirement-order {
  flex: 0 0 auto;
  padding: 7px 9px;
  border-radius: 8px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
}

.requirement-copy {
  min-width: 0;
}

.requirement-copy h3 {
  margin: 8px 0 5px;
  line-height: 1.55;
}

.requirement-tags,
.finding-result > div,
.evidence-source-meta,
.evidence-tool-versions {
  flex-wrap: wrap;
}

.trace-arrow {
  margin: 8px 0 8px 16px;
  color: #94a3b8;
  font-weight: 700;
}

.evidence-block h4 {
  margin: 0 0 10px;
}

.evidence-card-list {
  display: grid;
  gap: 10px;
}

.evidence-source-card {
  padding: 13px 14px;
  border-left: 3px solid #22c55e;
  border-radius: 8px;
  background: #f8fafc;
}

.evidence-source-card code,
.evidence-tool-versions code {
  overflow-wrap: anywhere;
  color: #334155;
  font-size: 12px;
}

.evidence-source-card blockquote {
  margin: 10px 0 8px;
  color: #1e293b;
  line-height: 1.65;
}

.evidence-source-card p,
.finding-result p {
  margin: 0;
}

.evidence-empty {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 13px 14px;
  border: 1px dashed #f59e0b;
  border-radius: 8px;
  background: #fffbeb;
}

.finding-result {
  padding: 14px;
  border-radius: 9px;
  background: #f8fafc;
}

.finding-result > div {
  align-items: center;
}

.finding-result p {
  margin-top: 9px;
  line-height: 1.6;
}

.missing-terms {
  color: #92400e;
}

.confirmation-question {
  color: #475569;
  font-weight: 600;
}

.evidence-tool-versions {
  margin-top: 18px;
  color: #64748b;
  font-size: 12px;
}

@media (max-width: 720px) {
  .evidence-trace-heading {
    align-items: flex-start;
    flex-direction: column;
  }

  .evidence-trace-summary {
    grid-template-columns: 1fr 1fr;
  }
}
</style>
