<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import {
  changeJobApplicationStatus,
  createJobApplication,
  getErrorMessage,
  listJobApplications,
  type JobApplication,
  type JobApplicationStatus,
} from '../api'
import { formatDate } from '../utils/resume'
import { t, type Message } from '../i18n'

const STATUS: Record<
  JobApplicationStatus,
  { label: Message; type: 'info' | 'warning' | 'success'; next?: JobApplicationStatus }
> = {
  APPLIED: { label: '已投', type: 'info', next: 'INTERVIEW' },
  INTERVIEW: { label: '面试', type: 'warning', next: 'FINISHED' },
  FINISHED: { label: '结束', type: 'success' },
}

const lifecycleController = new AbortController()
const formRef = ref<FormInstance>()
const form = reactive({ company: '', jobTitle: '', appliedTime: currentTime() })
const rules = computed<FormRules>(() => ({
  company: [{ required: true, whitespace: true, message: t('请填写公司'), trigger: 'blur' }],
  jobTitle: [{ required: true, whitespace: true, message: t('请填写岗位'), trigger: 'blur' }],
  appliedTime: [{ required: true, message: t('请选择投递时间'), trigger: 'change' }],
}))
const items = ref<JobApplication[]>([])
const page = ref(1)
const size = 10
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const changingId = ref<number>()
const error = ref('')

/** 当前本地时间，格式与后端的 LocalDateTime 一致。 */
function currentTime(): string {
  const now = new Date()
  return new Date(now.getTime() - now.getTimezoneOffset() * 60_000).toISOString().slice(0, 19)
}

/** 加载当前页。 */
async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const result = await listJobApplications(
      { page: page.value, size },
      { signal: lifecycleController.signal },
    )
    items.value = result.items
    total.value = result.total
  } catch (reason: unknown) {
    if (!lifecycleController.signal.aborted) {
      error.value = getErrorMessage(reason, t('加载投递记录失败'))
    }
  } finally {
    loading.value = false
  }
}

/** 新增投递，成功后回到第一页。 */
async function submit(): Promise<void> {
  if (!(await formRef.value?.validate().catch(() => false))) return
  saving.value = true
  try {
    await createJobApplication(form)
    Object.assign(form, { company: '', jobTitle: '', appliedTime: currentTime() })
    formRef.value?.clearValidate()
    page.value = 1
    ElMessage.success(t('已记录'))
    await load()
  } catch (reason: unknown) {
    ElMessage.error(getErrorMessage(reason, t('保存失败，请稍后重试')))
  } finally {
    saving.value = false
  }
}

/** 推进到下一个状态；失败时重新加载，页面可能已经过期。 */
async function advance(item: JobApplication, next: JobApplicationStatus): Promise<void> {
  changingId.value = item.id
  try {
    Object.assign(item, await changeJobApplicationStatus(item.id, next))
  } catch (reason: unknown) {
    ElMessage.error(getErrorMessage(reason, t('状态变更失败')))
    await load()
  } finally {
    changingId.value = undefined
  }
}

onMounted(() => void load())
onBeforeUnmount(() => lifecycleController.abort())
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading">
      <div>
        <span class="eyebrow">JOB APPLICATIONS</span>
        <h1>{{ t('投递记录') }}</h1>
        <p class="muted">{{ t('记下投了哪些岗位，进入面试或流程结束时更新状态。') }}</p>
      </div>
    </header>

    <section class="content-card compact-card resume-management-card">
      <h2>{{ t('新增投递') }}</h2>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        :validate-on-rule-change="false"
        label-position="top"
        class="job-application-form"
        @submit.prevent="submit"
      >
        <el-form-item :label="t('公司')" prop="company">
          <el-input v-model="form.company" maxlength="100" />
        </el-form-item>
        <el-form-item :label="t('岗位')" prop="jobTitle">
          <el-input v-model="form.jobTitle" maxlength="100" />
        </el-form-item>
        <el-form-item :label="t('投递时间')" prop="appliedTime">
          <el-date-picker
            v-model="form.appliedTime"
            type="datetime"
            format="YYYY-MM-DD HH:mm"
            value-format="YYYY-MM-DDTHH:mm:ss"
            :clearable="false"
          />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="saving">{{ t('添加') }}</el-button>
      </el-form>
    </section>

    <section class="content-card wide-card">
      <div class="resume-list-heading">
        <div>
          <h2>{{ t('我的投递') }}</h2>
          <span>{{ t('{count} 条', { count: total }) }}</span>
        </div>
      </div>

      <div v-if="error" class="resume-list-error" role="alert">
        <el-alert :title="error" type="error" :closable="false" show-icon />
        <el-button type="primary" plain @click="load">{{ t('重新加载') }}</el-button>
      </div>

      <el-table v-loading="loading" :data="items">
        <el-table-column prop="company" :label="t('公司')" min-width="140" show-overflow-tooltip />
        <el-table-column prop="jobTitle" :label="t('岗位')" min-width="160" show-overflow-tooltip />
        <el-table-column :label="t('投递时间')" min-width="160">
          <template #default="{ row }">{{ formatDate(row.appliedTime) }}</template>
        </el-table-column>
        <el-table-column :label="t('状态')" width="110">
          <template #default="{ row }">
            <el-tag :type="STATUS[row.status as JobApplicationStatus].type" size="small">
              {{ t(STATUS[row.status as JobApplicationStatus].label) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('操作')" width="130">
          <template #default="{ row }">
            <el-button
              v-if="STATUS[row.status as JobApplicationStatus].next"
              link
              type="primary"
              :loading="changingId === row.id"
              @click="advance(row, STATUS[row.status as JobApplicationStatus].next!)"
            >
              {{ row.status === 'APPLIED' ? t('进入面试') : t('标记结束') }}
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty
            :description="error ? t('列表暂时不可用') : t('还没有投递，先在上面添加一条')"
            :image-size="72"
          />
        </template>
      </el-table>

      <div v-if="total > size" class="resume-pagination">
        <span>{{ t('共 {count} 条', { count: total }) }}</span>
        <el-pagination
          v-model:current-page="page"
          :page-size="size"
          :total="total"
          layout="prev, pager, next"
          background
          @current-change="load"
        />
      </div>
    </section>
  </section>
</template>
