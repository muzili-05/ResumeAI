<script setup lang="ts">
import { computed } from 'vue'
import type { HumanConfirmation, HumanConfirmationDecision } from '../api/types'

const props = defineProps<{
  confirmations: HumanConfirmation[]
  loading: boolean
  submittingId: number | null
  error: string
}>()

const emit = defineEmits<{
  answer: [confirmation: HumanConfirmation, decision: HumanConfirmationDecision]
  refresh: []
}>()

const pendingCount = computed(
  () => props.confirmations.filter((item) => item.status === 'PENDING').length,
)

function claimTypeLabel(claimType: string) {
  if (claimType === 'SUMMARY') return '职业摘要'
  if (claimType === 'HIGHLIGHT') return '项目亮点'
  return claimType
}

function decisionLabel(confirmation: HumanConfirmation) {
  if (confirmation.status === 'CANCELLED') return '确认项已取消'
  const decision = confirmation.decision
  if (decision === 'CONFIRM') return '已确认属实'
  if (decision === 'REMOVE') return '已选择删除'
  return '状态异常'
}

function canChoose(confirmation: HumanConfirmation, decision: HumanConfirmationDecision) {
  return confirmation.status === 'PENDING' && confirmation.options.includes(decision)
}
</script>

<template>
  <section class="content-card compact-card human-confirmation-panel" aria-live="polite">
    <div class="human-confirmation-panel__heading">
      <div>
        <span class="eyebrow">HUMAN FACT CHECK</span>
        <h2>请确认缺少简历证据的表述</h2>
        <p class="muted">
          系统不会把这些表述直接写入结果。请选择“确认属实”承担真实性确认，或选择“删除该内容”。
        </p>
      </div>
      <el-tag type="warning">待处理 {{ pendingCount }} 项</el-tag>
    </div>

    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="detail-alert"
    >
      <template #default>
        <el-button size="small" plain @click="emit('refresh')">重新读取确认项</el-button>
      </template>
    </el-alert>

    <el-skeleton v-if="loading" :rows="3" animated />
    <el-empty
      v-else-if="confirmations.length === 0 && !error"
      description="服务端尚未返回可确认内容"
    />
    <ol v-else class="human-confirmation-list" aria-label="待人工确认的简历表述">
      <li
        v-for="confirmation in confirmations"
        :key="confirmation.id"
        class="human-confirmation-card"
        :data-confirmation-id="confirmation.id"
      >
        <div class="human-confirmation-card__meta">
          <el-tag size="small" type="warning">
            {{ claimTypeLabel(confirmation.claimType) }} #{{ confirmation.claimIndex + 1 }}
          </el-tag>
          <span>版本 {{ confirmation.version }}</span>
        </div>
        <blockquote>{{ confirmation.claimText }}</blockquote>
        <p class="human-confirmation-card__question">{{ confirmation.question }}</p>
        <p class="muted">触发原因：{{ confirmation.reasonCode }}</p>

        <div v-if="confirmation.status === 'PENDING'" class="human-confirmation-card__actions">
          <el-button
            v-if="canChoose(confirmation, 'CONFIRM')"
            type="warning"
            :loading="submittingId === confirmation.id"
            :disabled="submittingId !== null && submittingId !== confirmation.id"
            :aria-label="`确认表述 ${confirmation.claimIndex + 1} 属实`"
            @click="emit('answer', confirmation, 'CONFIRM')"
          >
            确认属实
          </el-button>
          <el-button
            v-if="canChoose(confirmation, 'REMOVE')"
            type="danger"
            plain
            :loading="submittingId === confirmation.id"
            :disabled="submittingId !== null && submittingId !== confirmation.id"
            :aria-label="`删除表述 ${confirmation.claimIndex + 1}`"
            @click="emit('answer', confirmation, 'REMOVE')"
          >
            删除该内容
          </el-button>
        </div>
        <el-tag v-else :type="confirmation.decision === 'CONFIRM' ? 'success' : 'info'">
          {{ decisionLabel(confirmation) }}
        </el-tag>
      </li>
    </ol>
  </section>
</template>
