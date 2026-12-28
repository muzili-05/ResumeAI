<script setup lang="ts">
import { UploadFilled } from '@element-plus/icons-vue'
import { onMounted, ref } from 'vue'
import {
  deleteKnowledge,
  getErrorMessage,
  listKnowledge,
  uploadKnowledge,
  type KnowledgeDocument,
  type KnowledgeStatus,
} from '../api'
import { useResumePolling } from '../composables/useResumePolling'
import { formatDate } from '../utils/resume'
import { serverText, t, type Message } from '../i18n'

const MAX_FILE_SIZE = 10 * 1024 * 1024
const STATUS: Record<
  KnowledgeStatus,
  { label: Message; type: 'primary' | 'success' | 'danger' | 'info' }
> = {
  PROCESSING: { label: '处理中', type: 'primary' },
  READY: { label: '可用', type: 'success' },
  FAILED: { label: '失败', type: 'danger' },
  DELETING: { label: '删除中', type: 'info' },
  DELETE_FAILED: { label: '删除失败', type: 'danger' },
}

const items = ref<KnowledgeDocument[]>([])
const page = ref(1)
const size = 10
const total = ref(0)
const uploadingCount = ref(0)

const { loading, loadError, load } = useResumePolling({
  request: (signal) => listKnowledge({ page: page.value, size }, { signal }),
  apply: (result) => {
    items.value = result.items
    total.value = result.total
    // 删掉一页里的最后一条后，退回还有数据的那一页。
    if (!result.items.length && page.value > 1) {
      page.value = Math.max(1, result.totalPages)
      void load()
    }
  },
  shouldPoll: () =>
    items.value.some((item) => item.status === 'PROCESSING' || item.status === 'DELETING'),
  get errorMessage() {
    return t('加载知识库失败')
  },
})

/** 选中文件后直接上传；返回 false 阻止组件自带的上传请求。 */
function chooseFile(file: File): boolean {
  if (!/\.(md|pdf)$/i.test(file.name)) {
    ElMessage.warning(t('{name}：只支持 .md 和 .pdf 文件', { name: file.name }))
  } else if (file.size > MAX_FILE_SIZE) {
    ElMessage.warning(t('{name}：不能超过 10MB', { name: file.name }))
  } else {
    void upload(file)
  }
  return false
}

/** 上传一份文档并回到第一页。 */
async function upload(file: File): Promise<void> {
  uploadingCount.value++
  try {
    await uploadKnowledge(file)
    page.value = 1
    await load()
  } catch (reason: unknown) {
    ElMessage.error(
      t('{name}：{reason}', {
        name: file.name,
        reason: getErrorMessage(reason, t('上传失败，请稍后重试')),
      }),
    )
  } finally {
    uploadingCount.value--
  }
}

/** 确认后删除文档。 */
async function remove(item: KnowledgeDocument): Promise<void> {
  try {
    await ElMessageBox.confirm(
      t('删除“{name}”？删除后不能恢复。', { name: item.filename }),
      t('删除文档'),
      {
        confirmButtonText: t('删除'),
        cancelButtonText: t('取消'),
        type: 'warning',
      },
    )
  } catch {
    return
  }
  try {
    await deleteKnowledge(item.id)
  } catch (reason: unknown) {
    ElMessage.error(getErrorMessage(reason, t('删除失败，请稍后重试')))
  }
  await load()
}

/** 后台处理失败的原因；英文界面没有对应翻译时显示通用说明。 */
function failureText(item: KnowledgeDocument): string {
  return serverText(
    item.errorMessage ?? '',
    item.status === 'DELETE_FAILED' ? t('删除失败，请再删除一次') : t('处理失败，请删除后重新上传'),
  )
}

/** 文件大小的显示文字。 */
function formatSize(bytes: number): string {
  return bytes < 1024 * 1024
    ? `${Math.max(1, Math.round(bytes / 1024))} KB`
    : `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

onMounted(() => void load())
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading">
      <div>
        <span class="eyebrow">KNOWLEDGE BASE</span>
        <h1>{{ t('知识库') }}</h1>
        <p class="muted">
          {{
            t('上传面试笔记和八股资料，简历优化、模拟面试出题和评分时会参考。资料只有你自己能用。')
          }}
        </p>
      </div>
    </header>

    <section class="content-card compact-card resume-management-card">
      <el-upload
        drag
        multiple
        accept=".md,.pdf"
        :show-file-list="false"
        :before-upload="chooseFile"
      >
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">
          {{
            uploadingCount
              ? t('正在上传 {count} 份文档…', { count: uploadingCount })
              : t('把文件拖到这里，或')
          }}
          <em v-if="!uploadingCount">{{ t('点击选择') }}</em>
        </div>
        <template #tip>
          <div class="el-upload__tip upload-limit">
            {{
              t(
                '支持 .md 和 .pdf，单个不超过 10MB、10 万字，长文档要处理几分钟；扫描版 PDF 暂不支持',
              )
            }}
          </div>
        </template>
      </el-upload>
    </section>

    <section class="content-card wide-card">
      <div class="resume-list-heading">
        <div>
          <h2>{{ t('我的文档') }}</h2>
          <span>{{ t('{count} 份', { count: total }) }}</span>
        </div>
      </div>

      <div v-if="loadError" class="resume-list-error" role="alert">
        <el-alert :title="loadError" type="error" :closable="false" show-icon />
        <el-button type="primary" plain @click="load()">{{ t('重新加载') }}</el-button>
      </div>

      <el-table v-loading="loading" :data="items">
        <el-table-column
          prop="filename"
          :label="t('文件名')"
          min-width="220"
          show-overflow-tooltip
        />
        <el-table-column :label="t('大小')" width="100">
          <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column :label="t('状态')" min-width="180">
          <template #default="{ row }">
            <el-tag :type="STATUS[row.status as KnowledgeStatus].type" size="small">
              {{ t(STATUS[row.status as KnowledgeStatus].label) }}
            </el-tag>
            <span v-if="row.status === 'READY'" class="knowledge-note">
              {{ t('{count} 个片段', { count: row.chunkCount }) }}
            </span>
            <p v-if="row.errorMessage" class="knowledge-error">{{ failureText(row) }}</p>
          </template>
        </el-table-column>
        <el-table-column :label="t('上传时间')" width="160">
          <template #default="{ row }">{{ formatDate(row.createTime) }}</template>
        </el-table-column>
        <el-table-column :label="t('操作')" width="80">
          <template #default="{ row }">
            <el-button
              link
              type="danger"
              :disabled="row.status === 'PROCESSING' || row.status === 'DELETING'"
              @click="remove(row)"
            >
              {{ t('删除') }}
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty
            :description="loadError ? t('列表暂时不可用') : t('还没有文档，先在上面上传一份')"
            :image-size="72"
          />
        </template>
      </el-table>

      <div v-if="total > size" class="resume-pagination">
        <span>{{ t('共 {count} 份', { count: total }) }}</span>
        <el-pagination
          v-model:current-page="page"
          :page-size="size"
          :total="total"
          layout="prev, pager, next"
          background
          @current-change="load()"
        />
      </div>
    </section>
  </section>
</template>
