<script setup lang="ts">
import type { RequirementAnalysis, RequirementPriority } from '../../api/types'
import { priorityLabel, priorityOrder } from '../../utils/analysis-view-model'
import RequirementStatusTag from './RequirementStatusTag.vue'
import { t } from '../../i18n'

const props = defineProps<{
  requirements: RequirementAnalysis[]
  selectedId: string
}>()
const emit = defineEmits<{ select: [id: string] }>()

function group(priority: RequirementPriority) {
  return props.requirements.filter((item) => item.priority === priority)
}
</script>

<template>
  <aside class="requirement-sidebar" :aria-label="t('职位要求')">
    <div class="requirement-sidebar__heading">
      <h2>{{ t('职位要求') }}</h2>
      <span>{{ t('共 {count} 项', { count: requirements.length }) }}</span>
    </div>
    <section v-for="priority in priorityOrder" :key="priority" class="requirement-group">
      <h3>
        {{ t(priorityLabel[priority]) }} <span>({{ group(priority).length }})</span>
      </h3>
      <button
        v-for="item in group(priority)"
        :key="item.requirementId"
        type="button"
        class="requirement-item"
        :class="{ 'is-selected': selectedId === item.requirementId }"
        :aria-pressed="selectedId === item.requirementId"
        @click="emit('select', item.requirementId)"
      >
        <span class="requirement-item__index">{{ requirements.indexOf(item) + 1 }}</span>
        <span class="requirement-item__text">{{ item.requirementText }}</span>
        <RequirementStatusTag :status="item.status" />
      </button>
    </section>
  </aside>
</template>
