<script setup lang="ts">
import type { EvidenceReference, RequirementAnalysis } from '../../api/types'
import RequirementComparison from './RequirementComparison.vue'
import RequirementStatusTag from './RequirementStatusTag.vue'
import ResumeSourcePanel from './ResumeSourcePanel.vue'
import { t } from '../../i18n'

const props = defineProps<{
  requirement: RequirementAnalysis
  evidenceById: Map<string, EvidenceReference>
  expandedCriterionId: string | null
}>()
const emit = defineEmits<{ toggleSource: [criterionId: string] }>()

function evidenceFor(ids: string[]) {
  return ids.map((id) => props.evidenceById.get(id)).filter(Boolean) as EvidenceReference[]
}
</script>

<template>
  <section class="evidence-mapping" aria-labelledby="evidence-title">
    <h2 id="evidence-title">
      {{ t('匹配依据') }}
      <span>{{ t('（{count} 个子要求）', { count: requirement.criteria.length }) }}</span>
    </h2>
    <div class="evidence-table" role="table">
      <div class="evidence-row evidence-row--head" role="row">
        <span>#</span><span>{{ t('细化要求') }}</span
        ><span>{{ t('匹配状态') }}</span
        ><span>{{ t('证据与说明') }}</span
        ><span>{{ t('操作') }}</span>
      </div>
      <template v-for="(criterion, index) in requirement.criteria" :key="criterion.criterionId">
        <div
          class="evidence-row"
          :class="{ 'is-expanded': expandedCriterionId === criterion.criterionId }"
          role="row"
        >
          <span>{{ index + 1 }}</span>
          <b>{{ criterion.criterionText }}</b>
          <RequirementStatusTag :status="criterion.status" />
          <span class="evidence-summary">
            <template v-if="criterion.evidenceIds.length">
              <i v-for="id in criterion.evidenceIds" :key="id" class="evidence-badge">{{ id }}</i>
            </template>
            {{ criterion.reason }}
          </span>
          <button
            type="button"
            class="source-toggle"
            :aria-expanded="expandedCriterionId === criterion.criterionId"
            @click="emit('toggleSource', criterion.criterionId)"
          >
            {{ expandedCriterionId === criterion.criterionId ? t('收起原文') : t('定位原文') }}
          </button>
        </div>
        <div v-if="expandedCriterionId === criterion.criterionId" class="evidence-expanded">
          <RequirementComparison :criterion="criterion" />
          <ResumeSourcePanel
            :criterion="criterion"
            :evidence="evidenceFor(criterion.evidenceIds)"
          />
        </div>
      </template>
    </div>
  </section>
</template>
