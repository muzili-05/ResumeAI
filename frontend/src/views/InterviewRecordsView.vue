<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createInterviewRecord,
  getErrorMessage,
  listInterviewRecords,
  type CreateInterviewRecordRequest,
  type InterviewRecord,
} from '../api'

const MAX_TEXT_LENGTH = 20_000
const lifecycleController = new AbortController()
const formRef = ref<FormInstance>()
const recordsLoading = ref(false)
const saving = ref(false)
const recordsError = ref('')
const records = ref<InterviewRecord[]>([])
const form = reactive({
  resumeId: undefined as number | null | undefined,
  question: '',
  answer: '',
  score: undefined as number | null | undefined,
  feedback: '',
})

const rules: FormRules<typeof form> = {
  resumeId: [
    { type: 'integer', min: 1, message: '简历 ID 必须是大于 0 的整数', trigger: 'change' },
  ],
  question: [
    { required: true, whitespace: true, message: '请输入面试问题', trigger: 'blur' },
    {
      max: MAX_TEXT_LENGTH,
      message: `面试问题不能超过 ${MAX_TEXT_LENGTH} 个字符`,
      trigger: 'blur',
    },
  ],
  answer: [
    { max: MAX_TEXT_LENGTH, message: `回答不能超过 ${MAX_TEXT_LENGTH} 个字符`, trigger: 'blur' },
  ],
  score: [
    { type: 'number', min: 0, max: 100, message: '评分必须在 0-100 之间', trigger: 'change' },
  ],
  feedback: [
    { max: MAX_TEXT_LENGTH, message: `反馈不能超过 ${MAX_TEXT_LENGTH} 个字符`, trigger: 'blur' },
  ],
}

function optionalText(value: string): string | undefined {
  return value.trim() || undefined
}

function buildRequest(): CreateInterviewRecordRequest {
  const answer = optionalText(form.answer)
  const feedback = optionalText(form.feedback)
  return {
    ...(form.resumeId == null ? {} : { resumeId: form.resumeId }),
    question: form.question.trim(),
    ...(answer ? { answer } : {}),
    ...(form.score == null ? {} : { score: form.score }),
    ...(feedback ? { feedback } : {}),
  }
}

function formatDate(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}

async function loadRecords(): Promise<void> {
  if (recordsLoading.value || lifecycleController.signal.aborted) return

  recordsLoading.value = true
  recordsError.value = ''
  try {
    records.value = await listInterviewRecords({ signal: lifecycleController.signal })
  } catch (error: unknown) {
    if (!lifecycleController.signal.aborted) {
      recordsError.value = getErrorMessage(error, '加载面试记录失败')
    }
  } finally {
    recordsLoading.value = false
  }
}

async function saveRecord(): Promise<void> {
  if (saving.value || recordsLoading.value) return

  saving.value = true
  try {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return

    await createInterviewRecord(buildRequest(), { signal: lifecycleController.signal })
    ElMessage.success('面试记录已保存')
    formRef.value?.resetFields()
    await loadRecords()
  } catch (error: unknown) {
    if (!lifecycleController.signal.aborted) {
      ElMessage.error(getErrorMessage(error, '保存失败'))
    }
  } finally {
    saving.value = false
  }
}

onMounted(() => void loadRecords())
onBeforeUnmount(() => lifecycleController.abort())
</script>

<template>
  <section class="content-card">
    <h2>面试记录</h2>
    <p class="muted">记录问题、回答、评分和反馈，数据保存在本地 MySQL。</p>

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-position="top"
      status-icon
      @submit.prevent="saveRecord"
    >
      <el-form-item label="关联简历 ID（可选）" prop="resumeId">
        <el-input-number
          v-model="form.resumeId"
          :min="1"
          :precision="0"
          controls-position="right"
          :disabled="saving"
        />
      </el-form-item>
      <el-form-item label="面试问题" prop="question">
        <el-input
          v-model="form.question"
          type="textarea"
          :rows="2"
          :maxlength="MAX_TEXT_LENGTH"
          show-word-limit
          :disabled="saving"
          placeholder="请输入本次面试的问题"
        />
      </el-form-item>
      <el-form-item label="我的回答" prop="answer">
        <el-input
          v-model="form.answer"
          type="textarea"
          :rows="4"
          :maxlength="MAX_TEXT_LENGTH"
          show-word-limit
          :disabled="saving"
          placeholder="可选，记录你的回答"
        />
      </el-form-item>
      <el-form-item label="评分（0-100）" prop="score">
        <el-input-number
          v-model="form.score"
          :min="0"
          :max="100"
          :precision="1"
          :disabled="saving"
        />
      </el-form-item>
      <el-form-item label="反馈" prop="feedback">
        <el-input
          v-model="form.feedback"
          type="textarea"
          :rows="2"
          :maxlength="MAX_TEXT_LENGTH"
          show-word-limit
          :disabled="saving"
          placeholder="可选，记录亮点和改进建议"
        />
      </el-form-item>
      <el-button
        native-type="submit"
        type="primary"
        :loading="saving"
        :disabled="saving || recordsLoading"
      >
        保存记录
      </el-button>
    </el-form>

    <el-divider />
    <div v-if="recordsError" class="resume-list-error">
      <el-alert :title="recordsError" type="error" :closable="false" show-icon />
      <el-button :loading="recordsLoading" @click="loadRecords">重试</el-button>
    </div>
    <el-empty v-else-if="!recordsLoading && records.length === 0" description="暂无面试记录" />
    <el-table v-else v-loading="recordsLoading" :data="records" stripe>
      <el-table-column prop="question" label="问题" min-width="220" show-overflow-tooltip />
      <el-table-column prop="answer" label="回答" min-width="220" show-overflow-tooltip />
      <el-table-column prop="score" label="评分" width="90" />
      <el-table-column prop="feedback" label="反馈" min-width="180" show-overflow-tooltip />
      <el-table-column label="时间" width="190">
        <template #default="{ row }: { row: InterviewRecord }">
          {{ formatDate(row.createTime) }}
        </template>
      </el-table-column>
    </el-table>
  </section>
</template>
