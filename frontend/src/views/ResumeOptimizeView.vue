<script setup lang="ts">
import {
  ArrowLeft,
  CircleCheckFilled,
  Clock,
  Document,
  HomeFilled,
  RefreshRight,
  Setting,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getErrorMessage } from '../api/errors'
import {
  createResumeOptimizationJob,
  getAiJob,
  getResume,
  listAiJobs,
  retryAiJob,
} from '../api/resume'
import type {
  AiJob,
  AiJobStatus,
  AiJobSummary,
  ResumeDetail,
  ResumeOptimization,
} from '../api/types'
import EvidenceMappingTable from '../components/analysis/EvidenceMappingTable.vue'
import RequirementSidebar from '../components/analysis/RequirementSidebar.vue'
import RequirementStatusTag from '../components/analysis/RequirementStatusTag.vue'
import LanguageSwitch from '../components/LanguageSwitch.vue'
import { ROUTE_NAMES } from '../router'
import { buildAnalysisWorkspace } from '../utils/analysis-view-model'
import { AI_JOB_STATUS_LABELS, formatDate, parseResumeProfile } from '../utils/resume'
import { serverText, t } from '../i18n'

const MAX_JOB_DESCRIPTION_LENGTH = 20_000
const TERMINAL = new Set<AiJobStatus>(['SUCCEEDED', 'FAILED', 'CANCELLED'])
const route = useRoute()
const router = useRouter()
const resume = ref<ResumeDetail | null>(null)
const result = ref<ResumeOptimization | null>(null)
const job = ref<AiJob | null>(null)
const loading = ref(false)
const running = ref(false)
const error = ref('')
const jd = ref('')
const selectedId = ref('')
const expandedCriterionId = ref<string | null>(null)
const historyOpen = ref(false)
const historyLoading = ref(false)
const history = ref<AiJobSummary[]>([])
let aborter: AbortController | undefined
let loadAborter: AbortController | undefined
let timer: ReturnType<typeof setTimeout> | undefined
let attempts = 0
let disposed = false

const id = computed(() => Number(route.params.id))
const validId = computed(() => Number.isSafeInteger(id.value) && id.value > 0)
const canOptimize = computed(
  () =>
    resume.value?.status === 'PARSED' && Boolean(parseResumeProfile(resume.value.parsedProfile)),
)
const workspace = computed(() => (result.value ? buildAnalysisWorkspace(result.value) : null))
const selectedRequirement = computed(() => {
  const items = workspace.value?.requirements ?? []
  return items.find((item) => item.requirementId === selectedId.value) ?? items[0] ?? null
})
const alertTitle = computed(() => {
  if (!job.value) return t('正在创建分析任务')
  if (job.value.status === 'FAILED') {
    const failed = t('分析任务执行失败')
    return serverText(job.value.errorMessage || failed, failed)
  }
  if (job.value.status === 'PENDING') return t('任务已进入队列，正在等待执行')
  return t('正在拆解 JD 并核对简历证据')
})
const targetRole = computed(() => {
  const firstLine = jd.value
    .split(/\r?\n/)
    .map((line) => line.trim())
    .find(Boolean)
  if (!firstLine) return result.value ? t('岗位匹配分析') : t('待输入目标岗位')
  return firstLine.length > 32 ? `${firstLine.slice(0, 32)}…` : firstLine
})
const analysisState = computed(() => {
  if (result.value) return t('分析完成')
  if (running.value) return job.value?.status === 'PENDING' ? t('排队中') : t('分析中')
  return t('等待分析')
})

function stop() {
  if (timer) clearTimeout(timer)
  timer = undefined
  aborter?.abort()
  aborter = undefined
}

async function load() {
  stop()
  result.value = null
  job.value = null
  if (!validId.value) {
    error.value = t('简历编号无效，请从简历列表重新进入。')
    resume.value = null
    return
  }
  loadAborter?.abort()
  const controller = new AbortController()
  loadAborter = controller
  loading.value = true
  error.value = ''
  try {
    resume.value = await getResume(id.value, { signal: controller.signal })
  } catch (reason) {
    if (!controller.signal.aborted)
      error.value = getErrorMessage(reason, t('简历详情加载失败，请稍后重试'))
  } finally {
    if (loadAborter === controller) {
      loadAborter = undefined
      loading.value = false
    }
  }
}

function back() {
  void router.push(
    validId.value
      ? { name: ROUTE_NAMES.RESUME_DETAIL, params: { id: id.value } }
      : { name: ROUTE_NAMES.RESUMES },
  )
}

function goHome() {
  void router.push({ name: ROUTE_NAMES.HOME })
}

function resetAnalysis() {
  stop()
  result.value = null
  job.value = null
  running.value = false
  expandedCriterionId.value = null
  void router.replace({ name: ROUTE_NAMES.RESUME_OPTIMIZE, params: { id: id.value } })
}

/** 打开分析记录抽屉，每次打开都重新拉取，保证能看到刚完成的分析。 */
async function openHistory() {
  historyOpen.value = true
  historyLoading.value = true
  try {
    history.value = await listAiJobs(id.value)
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason, t('分析记录加载失败，请稍后重试')))
  } finally {
    historyLoading.value = false
  }
}

/** 切换到某条历史分析：把编号写进地址栏，刷新页面后仍停在这一条。 */
async function openRecord(record: AiJobSummary) {
  historyOpen.value = false
  if (record.id === job.value?.id) return
  stop()
  result.value = null
  job.value = null
  attempts = 0
  await router.replace({
    name: ROUTE_NAMES.RESUME_OPTIMIZE,
    params: { id: id.value },
    query: { ...route.query, aiJobId: String(record.id) },
  })
  await restore()
}

function confirmChanges() {
  ElMessage.success(t('本轮分析结果已确认'))
}

async function handle(next: AiJob, controller: AbortController) {
  job.value = next
  if (controller.signal.aborted || disposed) return
  if (next.status === 'SUCCEEDED' && next.result) {
    result.value = next.result
    running.value = false
    aborter = undefined
    ElMessage.success(t('岗位匹配分析完成'))
    return
  }
  if (TERMINAL.has(next.status)) {
    running.value = false
    aborter = undefined
    if (next.status === 'SUCCEEDED') ElMessage.error(t('任务已完成，但结果内容无效'))
    return
  }
  if (attempts >= 100) {
    running.value = false
    ElMessage.warning(t('任务仍在处理中，可稍后重新打开该页面查看结果'))
    return
  }
  timer = setTimeout(() => void poll(next.id, controller), 1_200)
}

async function poll(jobId: number, controller: AbortController) {
  timer = undefined
  attempts += 1
  try {
    await handle(await getAiJob(jobId, { signal: controller.signal }), controller)
  } catch (reason) {
    if (!controller.signal.aborted) {
      running.value = false
      ElMessage.error(getErrorMessage(reason, t('任务状态查询失败')))
    }
  }
}

async function optimize() {
  if (!canOptimize.value || !resume.value)
    return ElMessage.warning(t('请等待简历解析完成后再进行 JD 优化'))
  const text = jd.value.trim()
  if (!text) return ElMessage.warning(t('请输入岗位 JD'))
  if (text.length > MAX_JOB_DESCRIPTION_LENGTH)
    return ElMessage.warning(t('岗位 JD 不能超过 20000 个字符'))
  stop()
  const controller = new AbortController()
  aborter = controller
  running.value = true
  result.value = null
  attempts = 0
  try {
    const next = await createResumeOptimizationJob(
      resume.value.id,
      { jobDescription: text },
      { signal: controller.signal },
    )
    await router.replace({
      name: ROUTE_NAMES.RESUME_OPTIMIZE,
      params: { id: resume.value.id },
      query: { ...route.query, aiJobId: String(next.id) },
    })
    await handle(next, controller)
  } catch (reason) {
    if (!controller.signal.aborted) {
      running.value = false
      ElMessage.error(getErrorMessage(reason, t('优化失败，请稍后重试')))
    }
  }
}

async function retry() {
  if (!job.value || job.value.status !== 'FAILED') return
  const controller = new AbortController()
  aborter = controller
  running.value = true
  attempts = 0
  try {
    await handle(await retryAiJob(job.value.id, { signal: controller.signal }), controller)
  } catch (reason) {
    running.value = false
    ElMessage.error(getErrorMessage(reason, t('任务重试失败')))
  }
}

async function restore() {
  const jobId = Number(route.query.aiJobId)
  if (!validId.value || !Number.isSafeInteger(jobId) || jobId <= 0) return
  const controller = new AbortController()
  aborter = controller
  running.value = true
  try {
    const next = await getAiJob(jobId, { signal: controller.signal })
    if (next.resumeId !== id.value) throw new Error(t('AI Job 与当前简历不一致'))
    await handle(next, controller)
  } catch (reason) {
    if (!controller.signal.aborted) {
      running.value = false
      ElMessage.warning(getErrorMessage(reason, t('历史优化任务恢复失败，请重新发起')))
    }
  }
}

function selectRequirement(requirementId: string) {
  selectedId.value = requirementId
  expandedCriterionId.value = null
}

function toggleSource(criterionId: string) {
  expandedCriterionId.value = expandedCriterionId.value === criterionId ? null : criterionId
}

watch(
  workspace,
  (value) => {
    const preferred =
      value?.requirements.find((item) => item.status !== 'MATCHED') ?? value?.requirements[0]
    selectedId.value = preferred?.requirementId ?? ''
    expandedCriterionId.value = null
  },
  { immediate: true },
)
watch(
  () => route.params.id,
  () => void load(),
)
onMounted(() => {
  void load()
  void restore()
})
onBeforeUnmount(() => {
  disposed = true
  loadAborter?.abort()
  stop()
})
</script>

<template>
  <section class="analysis-shell">
    <aside class="analysis-rail" :aria-label="t('岗位分析导航')">
      <button class="analysis-rail__brand" :aria-label="t('返回简历列表')" @click="back">CP</button>
      <nav>
        <button type="button" @click="goHome">
          <el-icon><HomeFilled /></el-icon><span>{{ t('总览') }}</span>
        </button>
        <button type="button" class="is-active">
          <el-icon><Document /></el-icon><span>{{ t('职位要求') }}</span>
        </button>
        <button type="button" :disabled="!validId" @click="openHistory">
          <el-icon><Clock /></el-icon><span>{{ t('分析记录') }}</span>
        </button>
      </nav>
      <button type="button" class="analysis-rail__settings" disabled>
        <el-icon><Setting /></el-icon><span>{{ t('设置') }}</span>
      </button>
      <LanguageSwitch />
    </aside>

    <div class="analysis-stage">
      <header class="analysis-topbar">
        <div class="analysis-topbar__file">
          <b>CareerPilot</b>
          <span>{{ resume?.originalFilename || t('正在读取简历…') }}</span>
          <span>{{ t('目标岗位：{name}', { name: targetRole }) }}</span>
          <span :class="['analysis-state', { 'is-complete': result }]">
            <el-icon v-if="result"><CircleCheckFilled /></el-icon>{{ analysisState }}
          </span>
        </div>
        <div class="analysis-topbar__actions">
          <span v-if="result" class="analysis-score">{{
            t('匹配分 {score}', { score: result.score })
          }}</span>
          <el-button v-if="result" :icon="RefreshRight" plain @click="resetAnalysis">{{
            t('重新分析')
          }}</el-button>
          <el-button
            v-if="!result && canOptimize"
            type="primary"
            :loading="running"
            @click="optimize"
            >{{ t('开始匹配分析') }}</el-button
          >
          <el-button v-else-if="result" type="primary" @click="confirmChanges">{{
            t('确认本轮修改')
          }}</el-button>
        </div>
      </header>

      <div v-if="error" class="analysis-state-panel">
        <el-alert :title="error" type="error" show-icon :closable="false" />
        <el-button :icon="ArrowLeft" @click="back">{{ t('返回解析详情') }}</el-button>
      </div>
      <div v-else-if="loading" class="analysis-state-panel">
        <el-skeleton :rows="8" animated />
      </div>

      <template v-else-if="resume">
        <div v-if="!canOptimize" class="analysis-state-panel">
          <el-alert
            :title="t('当前简历尚不能进行 JD 分析')"
            type="warning"
            :closable="false"
            show-icon
          />
          <el-button :icon="ArrowLeft" @click="back">{{ t('返回解析详情') }}</el-button>
        </div>

        <main v-else-if="!result" class="analysis-input-view">
          <section class="analysis-input-intro">
            <span class="eyebrow">JOB EVIDENCE REVIEW</span>
            <h1>{{ t('录入目标职位要求') }}</h1>
            <p>
              {{ t('粘贴完整 JD。系统会拆解要求、检索技术知识，并逐项核对简历中的真实证据。') }}
            </p>
            <dl>
              <div>
                <dt>{{ t('当前简历') }}</dt>
                <dd>{{ resume.originalFilename }}</dd>
              </div>
              <div>
                <dt>{{ t('分析方式') }}</dt>
                <dd>{{ t('要求拆解 · RAG 辅助 · 原文校验') }}</dd>
              </div>
              <div>
                <dt>{{ t('证据原则') }}</dt>
                <dd>{{ t('知识库只解释技术，候选人能力只认简历原文') }}</dd>
              </div>
            </dl>
            <el-button :icon="ArrowLeft" text @click="back">{{ t('返回解析详情') }}</el-button>
          </section>
          <section class="analysis-input-card">
            <div class="analysis-input-card__heading">
              <div>
                <span>{{ t('职位要求') }}</span>
                <h2>{{ t('目标岗位 JD') }}</h2>
              </div>
              <span>{{ jd.trim().length }} / {{ MAX_JOB_DESCRIPTION_LENGTH }}</span>
            </div>
            <el-input
              v-model="jd"
              type="textarea"
              :rows="18"
              :maxlength="MAX_JOB_DESCRIPTION_LENGTH"
              resize="none"
              :placeholder="t('请粘贴岗位职责、技术要求、加分项等完整内容…')"
            />
            <div class="analysis-input-card__footer">
              <p>{{ t('输入内容只用于本次岗位匹配分析；完成后将在同一工作台展示证据差异。') }}</p>
            </div>
            <el-alert
              v-if="job && !result"
              :title="alertTitle"
              :type="job.status === 'FAILED' ? 'error' : 'info'"
              :closable="false"
              show-icon
            >
              <template #default>
                <el-button
                  v-if="job.status === 'FAILED'"
                  type="primary"
                  plain
                  size="small"
                  @click="retry"
                  >{{ t('重新执行') }}</el-button
                >
              </template>
            </el-alert>
          </section>
        </main>

        <template v-else-if="workspace && selectedRequirement">
          <el-alert
            v-if="result.source === 'LOCAL_DEMO'"
            :title="t('模型服务暂时不可用：当前仅展示基础规则分析，不代表完整证据判断')"
            type="warning"
            :closable="false"
            show-icon
            class="workspace-alert"
          />

          <div class="analysis-workspace">
            <RequirementSidebar
              :requirements="workspace.requirements"
              :selected-id="selectedRequirement.requirementId"
              @select="selectRequirement"
            />
            <main class="requirement-workspace">
              <header class="requirement-header">
                <div>
                  <div class="requirement-header__title">
                    <h1>{{ selectedRequirement.requirementText }}</h1>
                    <RequirementStatusTag :status="selectedRequirement.status" />
                  </div>
                  <p>{{ selectedRequirement.reason }}</p>
                </div>
                <dl>
                  <div>
                    <dt>{{ t('声明程度') }}</dt>
                    <dd>{{ selectedRequirement.declaredLevel }}</dd>
                  </div>
                  <div>
                    <dt>{{ t('证据数量') }}</dt>
                    <dd>
                      {{ selectedRequirement.criteria.flatMap((item) => item.evidenceIds).length }}
                    </dd>
                  </div>
                </dl>
              </header>
              <EvidenceMappingTable
                :requirement="selectedRequirement"
                :evidence-by-id="workspace.evidenceById"
                :expanded-criterion-id="expandedCriterionId"
                @toggle-source="toggleSource"
              />
            </main>
          </div>
        </template>
      </template>
    </div>

    <el-drawer v-model="historyOpen" :title="t('分析记录')" size="380px">
      <div v-loading="historyLoading" class="analysis-history">
        <el-empty
          v-if="!historyLoading && history.length === 0"
          :image-size="64"
          :description="t('暂无分析记录')"
        />
        <button
          v-for="record in history"
          :key="record.id"
          type="button"
          :class="['analysis-history__item', { 'is-current': record.id === job?.id }]"
          @click="openRecord(record)"
        >
          <span class="analysis-history__title">{{ record.jobTitle || t('未命名岗位') }}</span>
          <span class="analysis-history__meta">
            <span>{{ formatDate(record.createdAt) }}</span>
            <b v-if="record.score !== null">{{ t('{score} 分', { score: record.score }) }}</b>
            <em v-else>{{ t(AI_JOB_STATUS_LABELS[record.status]) }}</em>
          </span>
        </button>
      </div>
    </el-drawer>
  </section>
</template>
