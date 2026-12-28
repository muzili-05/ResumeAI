<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ArrowLeft, Loading } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import { getResume , reparseResume } from '../api/resume'
import { getErrorMessage } from '../api/errors'
import type { ResumeDetail } from '../api/types'
import { formatDate, parseResumeProfile, statusLabel, statusType } from '../utils/resume'
import { ROUTE_NAMES } from '../router'
import { useResumePolling } from '../composables/useResumePolling'
import { serverText, t } from '../i18n'

const route = useRoute()
const router = useRouter()
const resume = ref<ResumeDetail | null>(null)
const reparsing = ref(false)

const resumeId = computed(() => Number(route.params.id))
const validResumeId = computed(() => Number.isSafeInteger(resumeId.value) && resumeId.value > 0)
const profile = computed(() => parseResumeProfile(resume.value?.parsedProfile))

const { loading, loadError, load, cancel } = useResumePolling({
  request: (signal) => getResume(resumeId.value, { signal }),
  apply: (result) => {
    resume.value = result
  },
  shouldPoll: () => resume.value?.status === 'PROCESSING',
  get errorMessage() {
    return t('简历详情加载失败，请稍后重试')
  },
})

async function reparse() : Promise<void> {
  if(reparsing.value) return
  
  reparsing.value = true
  try {
    await reparseResume(resumeId.value)
    await loadResume()
  } catch (error : unknown) {
    const message = getErrorMessage(error)
    ElMessage.error(t('重新解析失败：{reason}', { reason: message }))
  } finally {
    reparsing.value = false
  }
 
}

async function loadResume(showLoading = true) {
  if (!validResumeId.value) {
    cancel()
    loadError.value = t('简历编号无效，请从简历列表重新进入。')
    resume.value = null
    return
  }

  await load(showLoading)
}

function goBack() {
  void router.push({ name: ROUTE_NAMES.RESUMES })
}

function goToOptimize() {
  if (!resume.value || resume.value.status !== 'PARSED') return
  void router.push({ name: ROUTE_NAMES.RESUME_OPTIMIZE, params: { id: resume.value.id } })
}

watch(
  () => route.params.id,
  () => void loadResume(),
)

onMounted(() => void loadResume())
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading detail-heading">
      <div>
        <el-button :icon="ArrowLeft" text @click="goBack">{{ t('返回简历列表') }}</el-button>
        <span class="eyebrow">RESUME DETAIL</span>
        <h1>{{ t('解析详情') }}</h1>
        <p class="muted">{{ t('解析结果单独展示，确认无误后再进入 JD 优化。') }}</p>
      </div>
      <el-button :loading="loading" @click="loadResume()">{{ t('刷新状态') }}</el-button>
    </header>

    <el-alert
      v-if="loadError"
      :title="loadError"
      type="error"
      show-icon
      :closable="false"
      class="detail-alert"
    >
      <template #default>
        <el-button type="primary" plain size="small" @click="loadResume()">{{ t('重新加载') }}</el-button>
      </template>
    </el-alert>

    <el-skeleton v-if="loading && !resume" :rows="8" animated />

    <template v-else-if="resume">
      <section class="content-card compact-card resume-meta-card">
        <div>
          <span class="muted">{{ t('原始文件') }}</span>
          <h2>{{ resume.originalFilename }}</h2>
          <p class="muted">
            {{
              t('上传于 {time} · 已提取 {count} 个字符', {
                time: formatDate(resume.createdAt),
                count: resume.extractedText?.length || 0,
              })
            }}
          </p>
        </div>
        <el-tag :type="statusType(resume.status)" size="large">{{
          statusLabel(resume.status)
        }}</el-tag>
      </section>

      <section v-if="resume.status === 'PROCESSING'" class="content-card state-box processing">
        <el-icon class="is-loading"><Loading /></el-icon>
        <b>{{ t('正在后台解析简历') }}</b>
        <span>{{ t('页面会在本次请求完成后间隔刷新，不会发起重叠请求。') }}</span>
      </section>

      <section v-else-if="resume.status === 'FAILED'" class="content-card compact-card">
        <el-result
          icon="error"
          :title="t('解析失败')"
          :sub-title="
            resume.errorMessage
              ? serverText(resume.errorMessage, t('请检查 PDF 内容后重新上传'))
              : t('请检查 PDF 内容后重新上传')
          "
        >
          <template #extra>
            <el-button type="primary" :loading="reparsing" @click="reparse">{{ t('重新解析简历') }}</el-button>
            <el-button @click="goBack">{{ t('返回列表') }}</el-button>
          </template>
        </el-result>
      </section>

      <template v-else-if="profile">
        <section class="content-card compact-card profile-detail-card">
          <div class="card-title-row">
            <div>
              <span class="eyebrow">STRUCTURED PROFILE</span>
              <h2>{{ t('AI 结构化简历') }}</h2>
            </div>
            <el-tag effect="plain">{{ profile.source }}</el-tag>
          </div>
          <div class="profile-section">
            <h3>{{ t('职业概览') }}</h3>
            <p>{{ profile.professionalSummary }}</p>
          </div>
          <div class="profile-section">
            <h3>{{ t('技能') }}</h3>
            <div class="tag-cloud">
              <el-tag v-for="skill in profile.skills" :key="skill">{{ skill }}</el-tag>
            </div>
          </div>
          <div class="profile-section">
            <h3>{{ t('项目与经历亮点') }}</h3>
            <ul>
              <li v-for="item in profile.highlights" :key="item">{{ item }}</li>
            </ul>
          </div>
          <div class="detail-columns">
            <div>
              <h3>{{ t('经历') }}</h3>
              <ul>
                <li v-for="item in profile.experiences" :key="item">{{ item }}</li>
              </ul>
            </div>
            <div>
              <h3>{{ t('教育背景') }}</h3>
              <ul>
                <li v-for="item in profile.education" :key="item">{{ item }}</li>
              </ul>
            </div>
          </div>
        </section>

        <section class="content-card compact-card detail-next-step">
          <div>
            <h2>{{ t('下一步：按岗位优化') }}</h2>
            <p class="muted">{{ t('粘贴目标岗位 JD，生成匹配度、可补强技能和可执行修改建议。') }}</p>
          </div>
          <el-button type="primary" @click="goToOptimize">{{ t('进入 JD 优化') }}</el-button>
        </section>

      

      </template>
      

      <el-alert
        v-else
        :title="t('结构化结果格式异常')"
        :description="t('服务器返回的 JSON 不符合页面约定，请重新解析或联系管理员。')"
        type="warning"
        :closable="false"
        show-icon
      />
    </template>
  </section>
</template>
