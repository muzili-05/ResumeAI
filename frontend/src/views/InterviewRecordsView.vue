<script setup lang="ts">
import { RefreshRight } from '@element-plus/icons-vue'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  getErrorMessage,
  getInterviewSession,
  listInterviewSessions,
  type InterviewSession,
} from '../api'
import { averageScoreOf, roleSummary, statusLabel, statusType } from '../utils/interview'
import { dateLocale, t } from '../i18n'

const lifecycleController = new AbortController()
const sessions = ref<InterviewSession[]>([])
const active = ref<InterviewSession | null>(null)
const loading = ref(false)
const detailLoading = ref(false)
const error = ref('')

const completedCount = computed(
  () => sessions.value.filter((session) => session.status === 'COMPLETED').length,
)
const averageScore = computed(() => averageScoreOf(sessions.value))

function formatDate(value: string | null): string {
  if (!value) return '--'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString(dateLocale(), { hour12: false })
}

async function openSession(id: number): Promise<void> {
  if (detailLoading.value || lifecycleController.signal.aborted) return
  detailLoading.value = true
  error.value = ''
  try {
    active.value = await getInterviewSession(id, { signal: lifecycleController.signal })
  } catch (reason: unknown) {
    if (!lifecycleController.signal.aborted) {
      error.value = getErrorMessage(reason, t('加载面试详情失败'))
    }
  } finally {
    detailLoading.value = false
  }
}

async function loadRecords(): Promise<void> {
  if (loading.value || lifecycleController.signal.aborted) return
  loading.value = true
  error.value = ''
  let nextId: number | null = null
  try {
    sessions.value = await listInterviewSessions({ signal: lifecycleController.signal })
    const currentStillExists = sessions.value.some((session) => session.id === active.value?.id)
    nextId = currentStillExists ? (active.value?.id ?? null) : (sessions.value[0]?.id ?? null)
    if (!nextId) active.value = null
  } catch (reason: unknown) {
    if (!lifecycleController.signal.aborted) {
      error.value = getErrorMessage(reason, t('加载面试记录失败'))
    }
  } finally {
    loading.value = false
  }
  if (nextId && !lifecycleController.signal.aborted) await openSession(nextId)
}

onMounted(() => void loadRecords())
onBeforeUnmount(() => lifecycleController.abort())
</script>

<template>
  <section class="page-wrap interview-records-page">
    <header class="page-heading">
      <div>
        <span class="eyebrow">INTERVIEW HISTORY</span>
        <h1>{{ t('面试记录') }}</h1>
        <p class="muted">
          {{ t('这里只展示模拟面试自动保存的问答、AI 评分和反馈，记录不可手工填写。') }}
        </p>
      </div>
      <el-button :icon="RefreshRight" :loading="loading" @click="loadRecords">{{
        t('刷新记录')
      }}</el-button>
    </header>

    <div class="interview-record-metrics">
      <article>
        <span>{{ t('面试场次') }}</span
        ><strong>{{ sessions.length }}</strong>
      </article>
      <article>
        <span>{{ t('已完成') }}</span
        ><strong>{{ completedCount }}</strong>
      </article>
      <article>
        <span>{{ t('平均得分') }}</span
        ><strong>{{ averageScore ?? '--' }}</strong>
      </article>
    </div>

    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="detail-alert"
    >
      <template #default
        ><el-button size="small" @click="loadRecords">{{ t('重新加载') }}</el-button></template
      >
    </el-alert>

    <div class="interview-records-layout">
      <aside v-loading="loading" class="content-card compact-card interview-record-list">
        <div class="card-title-row">
          <div>
            <h2>{{ t('历史会话') }}</h2>
            <p class="muted">{{ t('按最近开始时间排序') }}</p>
          </div>
        </div>
        <el-empty v-if="!loading && sessions.length === 0" :description="t('暂无模拟面试记录')" />
        <template v-else>
          <button
            v-for="session in sessions"
            :key="session.id"
            type="button"
            :class="['interview-record-item', { 'is-active': active?.id === session.id }]"
            :disabled="detailLoading"
            @click="openSession(session.id)"
          >
            <span class="interview-record-item__top">
              <b>{{ t('面试 #{id}', { id: session.id }) }}</b>
              <el-tag :type="statusType(session.status)" size="small">
                {{ statusLabel(session.status) }}
              </el-tag>
            </span>
            <span class="interview-record-item__role">{{
              roleSummary(session.jobDescription)
            }}</span>
            <span class="interview-record-item__meta">
              {{ formatDate(session.startedAt) }}
              <strong>{{ t('{score} 分', { score: session.overallScore ?? '--' }) }}</strong>
            </span>
          </button>
        </template>
      </aside>

      <main v-loading="detailLoading" class="content-card compact-card interview-record-detail">
        <el-empty v-if="!active" :description="t('选择一场历史面试查看完整记录')" />
        <template v-else>
          <div class="stage-top">
            <div>
              <span class="eyebrow">SESSION #{{ active.id }}</span>
              <h2>{{ roleSummary(active.jobDescription) }}</h2>
              <p class="muted">
                {{
                  t('简历 #{id} · 开始于 {time} · {count} 轮问答', {
                    id: active.resumeId,
                    time: formatDate(active.startedAt),
                    count: active.turns.length,
                  })
                }}
              </p>
            </div>
            <div class="interview-record-score">
              <strong>{{ active.overallScore ?? '--' }}</strong
              ><span>{{ t('综合评分') }}</span>
            </div>
          </div>

          <section v-if="active.summary" class="interview-record-summary">
            <h3>{{ t('面试总结') }}</h3>
            <p>{{ active.summary }}</p>
          </section>

          <el-alert
            v-if="active.status !== 'COMPLETED'"
            :title="t('这场面试尚未完成；已提交的问答记录仍会保留。')"
            type="info"
            :closable="false"
            show-icon
          />

          <div class="turn-list interview-record-turns">
            <article v-for="turn in active.turns" :key="turn.id">
              <div class="turn-head">
                <b>{{ t('第 {no} 轮', { no: turn.turnNo }) }}</b>
                <div>
                  <el-tag
                    :type="turn.score >= 80 ? 'success' : turn.score >= 60 ? 'warning' : 'danger'"
                  >
                    {{ t('{score} 分', { score: turn.score }) }}
                  </el-tag>
                  <el-tag effect="plain" type="info">
                    {{ turn.evaluationSource === 'DEEPSEEK' ? t('AI 评分') : t('规则估分') }}
                  </el-tag>
                </div>
              </div>
              <h4>{{ turn.question }}</h4>
              <p class="answer-text">
                <b>{{ t('我的回答：') }}</b
                >{{ turn.answer }}
              </p>
              <p class="feedback">
                <b>{{ t('评价：') }}</b
                >{{ turn.feedback }}
              </p>
              <div class="feedback-cols">
                <div>
                  <b>{{ t('做得好') }}</b>
                  <ul>
                    <li v-for="item in turn.strengths" :key="item">{{ item }}</li>
                  </ul>
                </div>
                <div>
                  <b>{{ t('可改进') }}</b>
                  <ul>
                    <li v-for="item in turn.improvements" :key="item">{{ item }}</li>
                  </ul>
                </div>
              </div>
            </article>
          </div>
        </template>
      </main>
    </div>
  </section>
</template>
