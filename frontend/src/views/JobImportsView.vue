<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getErrorMessage } from '../api/errors'
import { createBrowserImportToken, listImportedJobs } from '../api/job'
import { listResumes } from '../api/resume'
import type { BrowserImportToken, ImportedJob, ResumeDetail } from '../api/types'
import { formatDate } from '../utils/resume'
import { ROUTE_NAMES } from '../router'

const router = useRouter()
const jobs = ref<ImportedJob[]>([])
const resumes = ref<ResumeDetail[]>([])
const selectedResumeId = ref<number>()
const importToken = ref<BrowserImportToken | null>(null)
const loading = ref(false)
const creatingToken = ref(false)
const errorMessage = ref('')

const tokenText = computed(() => importToken.value?.token ?? '')

async function loadData() {
  loading.value = true
  errorMessage.value = ''
  try {
    const [jobList, resumePage] = await Promise.all([
      listImportedJobs(),
      listResumes({ page: 1, size: 50, status: 'PARSED' }),
    ])
    jobs.value = jobList
    resumes.value = resumePage.items
    if (!selectedResumeId.value && resumes.value[0]) selectedResumeId.value = resumes.value[0].id
  } catch (error: unknown) {
    errorMessage.value = getErrorMessage(error, '岗位导入数据加载失败')
  } finally {
    loading.value = false
  }
}

async function generateToken() {
  creatingToken.value = true
  try {
    importToken.value = await createBrowserImportToken()
    ElMessage.success('导入令牌已生成，有效期 8 小时')
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, '导入令牌生成失败'))
  } finally {
    creatingToken.value = false
  }
}

async function copyToken() {
  if (!tokenText.value) return
  try {
    await navigator.clipboard.writeText(tokenText.value)
    ElMessage.success('导入令牌已复制')
  } catch {
    ElMessage.warning('复制失败，请手动复制令牌')
  }
}

function matchJob(job: ImportedJob) {
  if (!selectedResumeId.value) {
    ElMessage.warning('请先上传并解析一份简历')
    return
  }
  void router.push({
    name: ROUTE_NAMES.RESUME_OPTIMIZE,
    params: { id: selectedResumeId.value },
    query: { jobId: job.id },
  })
}

onMounted(() => void loadData())
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading detail-heading">
      <div>
        <span class="eyebrow">JOB IMPORT</span>
        <h1>岗位 JD 导入</h1>
        <p class="muted">在当前职位详情页手动点击油猴按钮，即可将已展示的 JD 导入 ResumeAI。</p>
      </div>
      <el-button :loading="loading" @click="loadData">刷新列表</el-button>
    </header>

    <section class="content-card compact-card">
      <div class="card-title-row">
        <div>
          <h2>浏览器脚本连接</h2>
          <p class="muted">生成短时令牌后，将它粘贴到油猴脚本的 ResumeAI 设置中。</p>
        </div>
        <el-button type="primary" :loading="creatingToken" @click="generateToken"
          >生成导入令牌</el-button
        >
      </div>
      <template v-if="importToken">
        <el-input :model-value="tokenText" readonly>
          <template #append><el-button @click="copyToken">复制</el-button></template>
        </el-input>
        <p class="muted">
          令牌有效至 {{ new Date(importToken.expiresAt).toLocaleString() }}，请勿分享给他人。
        </p>
      </template>
      <el-alert
        v-else
        title="脚本文件位于 tools/tampermonkey/resumeai-import-jd.user.js"
        type="info"
        show-icon
        :closable="false"
      />
    </section>

    <section class="content-card compact-card">
      <div class="card-title-row">
        <div>
          <h2>已导入岗位</h2>
          <p class="muted">选择已解析的简历后，可直接带入对应 JD 进行匹配。</p>
        </div>
        <el-select v-model="selectedResumeId" placeholder="选择已解析简历" style="width: 260px">
          <el-option
            v-for="resume in resumes"
            :key="resume.id"
            :label="resume.originalFilename"
            :value="resume.id"
          />
        </el-select>
      </div>
      <el-alert
        v-if="errorMessage"
        :title="errorMessage"
        type="error"
        show-icon
        :closable="false"
        class="detail-alert"
      />
      <el-empty
        v-else-if="!loading && jobs.length === 0"
        description="暂无导入岗位，请在职位详情页点击“导入 ResumeAI”"
      />
      <el-table v-else v-loading="loading" :data="jobs">
        <el-table-column prop="jobTitle" label="岗位" min-width="180" />
        <el-table-column prop="companyName" label="公司" min-width="160">
          <template #default="scope">{{ scope.row.companyName || '未识别' }}</template>
        </el-table-column>
        <el-table-column label="导入时间" width="180">
          <template #default="scope">{{ formatDate(scope.row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="scope"
            ><el-button type="primary" link @click="matchJob(scope.row)"
              >匹配简历</el-button
            ></template
          >
        </el-table-column>
      </el-table>
    </section>
  </section>
</template>
