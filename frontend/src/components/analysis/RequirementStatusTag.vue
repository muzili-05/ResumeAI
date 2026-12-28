<script setup lang="ts">
import { CircleCheckFilled, RemoveFilled, WarningFilled } from '@element-plus/icons-vue'
import { computed } from 'vue'
import type { RequirementMatchStatus } from '../../api/types'
import { statusLabel } from '../../utils/analysis-view-model'
import { t } from '../../i18n'

const props = defineProps<{ status: RequirementMatchStatus }>()
const className = computed(
  () => `requirement-status requirement-status--${props.status.toLowerCase()}`,
)
</script>

<template>
  <span :class="className">
    <CircleCheckFilled v-if="status === 'MATCHED'" aria-hidden="true" />
    <WarningFilled v-else-if="status === 'PARTIAL'" aria-hidden="true" />
    <RemoveFilled v-else aria-hidden="true" />
    {{ t(statusLabel[status]) }}
  </span>
</template>
