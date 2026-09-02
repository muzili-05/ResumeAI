<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import type { UploadRawFile } from 'element-plus'
import { Search, UploadFilled } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import { getErrorMessage } from '../api/errors'
import { deleteResume, listResumes, uploadResume } from '../api/resume'
import type { PageResponse, ResumeDetail, ResumeListQuery, ResumeStatus } from '../api/types'
import { formatDate, statusLabel, statusType } from '../utils/resume'
import { ROUTE_NAMES } from '../router'

const MAX_UPLOAD_SIZE = 10 * 1024 * 1024
const POLL_DELAY_MS = 1_600
const PDF_MIME_TYPES = new Set(['application/pdf', 'application/x-pdf'])

const router = useRouter()
const uploading = ref(false)
const loading = ref(false)
const deletingId = ref<number>()
const loadError = ref('')
const resumes = ref<ResumeDetail[]>([])
const keyword = ref('')
const status = ref<ResumeStatus | ''>('')
const page = ref(1)
const size = ref(10)
const total = ref(0)
const totalPages = ref(0)

let pollTimer: number | undefined
let keywordTimer: number | undefined
let paginationTimer: number | undefined
let listController: AbortController | undefined
let uploadController: AbortController | undefined
let latestListRequest = 0
let unmounted = false

function currentQuery(): ResumeListQuery {
  const normalizedKeyword = keyword.value.trim()
  return {
    page: page.value,
    size: size.value,
    ...(status.value ? { status: status.value } : {}),
    ...(normalizedKeyword ? { keyword: normalizedKeyword } : {}),
  }
}

function stopPolling() {
  if (pollTimer !== undefined) {
    window.clearTimeout(pollTimer)
    pollTimer = undefined
  }
}

function schedulePolling() {
  stopPolling()
  if (unmounted || !resumes.value.some((item) => item.status === 'PROCESSING')) return

  pollTimer = window.setTimeout(() => {
    pollTimer = undefined
    if (!unmounted) void loadResumes(false)
  }, POLL_DELAY_MS)
}

function applyPage(result: PageResponse<ResumeDetail>) {
  resumes.value = result.items
  total.value = result.total
  totalPages.value = result.totalPages
  page.value = result.page
  size.value = result.size
}

async function loadResumes(showLoading = true) {
  const requestId = ++latestListRequest
  listController?.abort()
  stopPolling()

  const controller = new AbortController()
  listController = controller
  if (showLoading) loading.value = true
  loadError.value = ''

  try {
    const result = await listResumes(currentQuery(), { signal: controller.signal })
    if (unmounted || requestId !== latestListRequest) return
    applyPage(result)
  } catch (error: unknown) {
    if (controller.signal.aborted || unmounted || requestId !== latestListRequest) return
    loadError.value = getErrorMessage(error, '简历列表加载失败，请稍后重试')
  } finally {
    if (requestId === latestListRequest) {
      if (listController === controller) listController = undefined
      loading.value = false
      schedulePolling()
    }
  }
}

function cancelKeywordTimer() {
  if (keywordTimer !== undefined) {
    window.clearTimeout(keywordTimer)
    keywordTimer = undefined
  }
}

function applyFilters() {
  cancelKeywordTimer()
  page.value = 1
  void loadResumes()
}

function handleKeywordInput() {
  cancelKeywordTimer()
  keywordTimer = window.setTimeout(() => {
    keywordTimer = undefined
    page.value = 1
    void loadResumes()
  }, 350)
}

function clearFilters() {
  keyword.value = ''
  status.value = ''
  applyFilters()
}

function queuePaginationLoad() {
  if (paginationTimer !== undefined) window.clearTimeout(paginationTimer)
  paginationTimer = window.setTimeout(() => {
    paginationTimer = undefined
    if (!unmounted) void loadResumes()
  }, 0)
}

function handlePageChange(nextPage: number) {
  page.value = nextPage
  queuePaginationLoad()
}

function handleSizeChange(nextSize: number) {
  size.value = nextSize
  page.value = 1
  queuePaginationLoad()
}

function validateUpload(file: File): string | null {
  if (!file.name.toLowerCase().endsWith('.pdf')) return '文件扩展名必须是 .pdf'
  if (!PDF_MIME_TYPES.has(file.type.toLowerCase())) return '文件类型必须是 PDF'
  if (file.size === 0) return '不能上传空文件'
  if (file.size > MAX_UPLOAD_SIZE) return 'PDF 文件不能超过 10MB'
  return null
}

function beforeUpload(file: UploadRawFile) {
  const validationMessage = validateUpload(file)
  if (validationMessage) {
    ElMessage.error(validationMessage)
    return false
  }

  void upload(file)
  return false
}

async function upload(file: File) {
  uploadController?.abort()
  const controller = new AbortController()
  uploadController = controller
  uploading.value = true

  try {
    const uploadedResume = await uploadResume(file, { signal: controller.signal })
    if (controller.signal.aborted || unmounted) return

    ElMessage.success('上传成功，AI 正在后台解析')
    await router.push({ name: ROUTE_NAMES.RESUME_DETAIL, params: { id: uploadedResume.id } })
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      ElMessage.error(getErrorMessage(error, '上传失败，请稍后重试'))
    }
  } finally {
    if (uploadController === controller) {
      uploadController = undefined
      uploading.value = false
    }
  }
}

function goToDetail(id: number) {
  void router.push({ name: ROUTE_NAMES.RESUME_DETAIL, params: { id } })
}

function goToOptimize(id: number) {
  void router.push({ name: ROUTE_NAMES.RESUME_OPTIMIZE, params: { id } })
}

async function removeResume(row: ResumeDetail) {
  try {
    await ElMessageBox.confirm(
      `确定删除“${row.originalFilename}”吗？此操作会同时删除原始 PDF。`,
      '删除简历',
      {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning',
      },
    )
  } catch {
    return
  }

  deletingId.value = row.id
  try {
    await deleteResume(row.id)
    if (resumes.value.length === 1 && page.value > 1) page.value -= 1
    await loadResumes()
    ElMessage.success('简历已删除')
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, '删除失败，请稍后重试'))
  } finally {
    deletingId.value = undefined
  }
}

onMounted(() => void loadResumes())
onBeforeUnmount(() => {
  unmounted = true
  stopPolling()
  cancelKeywordTimer()
  if (paginationTimer !== undefined) window.clearTimeout(paginationTimer)
  listController?.abort()
  uploadController?.abort()
})
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading">
      <div>
        <span class="eyebrow">RESUME CENTER</span>
        <h1>简历与 JD 分析</h1>
        <p class="muted">
          上传简历并完成解析后，可结合目标岗位 JD 生成匹配评分、技能差距和优化建议。
        </p>
      </div>
      <el-tag type="info">上传 → 异步解析 → 查看详情 → JD 优化</el-tag>
    </header>

    <section class="content-card compact-card resume-management-card">
      <div class="card-title-row">
        <div>
          <h2>上传 PDF 简历</h2>
          <p class="muted">上传后会自动跳转到详情页，可实时查看后台解析进度。</p>
        </div>
      </div>
      <el-upload
        drag
        action="#"
        accept=".pdf,application/pdf"
        :show-file-list="false"
        :before-upload="beforeUpload"
        :disabled="uploading"
      >
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">拖拽 PDF，或 <em>点击上传</em></div>
        <template #tip>
          <div class="el-upload__tip upload-limit">仅限 PDF，单个文件最大 10MB</div>
        </template>
      </el-upload>
    </section>

    <section class="content-card wide-card">
      <div class="resume-list-heading">
        <div>
          <h2>我的简历</h2>
          <span>{{ total }} 份</span>
        </div>
        <el-button text :loading="loading" @click="loadResumes()">刷新</el-button>
      </div>

      <el-form class="resume-list-toolbar" @submit.prevent="applyFilters">
        <el-input
          v-model="keyword"
          clearable
          :prefix-icon="Search"
          placeholder="按文件名搜索"
          aria-label="按文件名搜索简历"
          @input="handleKeywordInput"
          @clear="applyFilters"
        />
        <el-select
          v-model="status"
          clearable
          placeholder="全部状态"
          aria-label="按解析状态筛选简历"
          @change="applyFilters"
        >
          <el-option label="解析中" value="PROCESSING" />
          <el-option label="已完成" value="PARSED" />
          <el-option label="失败" value="FAILED" />
        </el-select>
        <el-button @click="clearFilters">重置</el-button>
      </el-form>

      <div v-if="loadError" class="resume-list-error" role="alert">
        <el-alert :title="loadError" type="error" :closable="false" show-icon />
        <el-button type="primary" plain @click="loadResumes()">重新加载</el-button>
      </div>

      <el-table v-loading="loading" :data="resumes" class="resume-table">
        <el-table-column
          prop="originalFilename"
          label="文件"
          min-width="220"
          show-overflow-tooltip
        />
        <el-table-column label="状态" width="110">
          <template #default="scope">
            <el-tag :type="statusType(scope.row.status)" size="small">
              {{ statusLabel(scope.row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="上传时间" min-width="160">
          <template #default="scope">{{ formatDate(scope.row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="270" fixed="right">
          <template #default="scope">
            <el-button link type="primary" @click="goToDetail(scope.row.id)">
              {{ scope.row.status === 'PROCESSING' ? '查看进度' : '查看详情' }}
            </el-button>
            <el-button
              v-if="scope.row.status === 'PARSED'"
              link
              type="success"
              @click="goToOptimize(scope.row.id)"
            >
              岗位匹配分析
            </el-button>
            <el-button
              link
              type="danger"
              :loading="deletingId === scope.row.id"
              @click="removeResume(scope.row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty
            :description="
              loadError
                ? '列表暂时不可用'
                : keyword || status
                  ? '没有符合筛选条件的简历'
                  : '还没有简历，先上传一份吧'
            "
            :image-size="72"
          />
        </template>
      </el-table>

      <div v-if="total > 0" class="resume-pagination">
        <span>第 {{ page }} / {{ totalPages }} 页</span>
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="sizes, prev, pager, next"
          background
          @current-change="handlePageChange"
          @size-change="handleSizeChange"
        />
      </div>
    </section>
  </section>
</template>
