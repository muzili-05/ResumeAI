<script setup lang="ts">
import type { RequirementCriterion } from '../../api/types'
import { t } from '../../i18n'

defineProps<{ criterion: RequirementCriterion }>()
</script>

<template>
  <div class="requirement-comparison">
    <div class="comparison-panel">
      <b>{{ t('JD 要求') }}</b>
      <p>{{ criterion.criterionText }}</p>
      <div v-if="criterion.missingTerms.length" class="term-list">
        <span v-for="term in criterion.missingTerms" :key="term" class="term term--missing">{{
          term
        }}</span>
      </div>
    </div>
    <div class="comparison-panel">
      <b>{{ t('简历原文（最接近的内容）') }}</b>
      <p v-if="criterion.closestSourceText">{{ criterion.closestSourceText }}</p>
      <p v-else class="comparison-empty">{{ t('简历中未找到相关描述') }}</p>
      <div v-if="criterion.matchedTerms.length" class="term-list">
        <span v-for="term in criterion.matchedTerms" :key="term" class="term term--matched">{{
          term
        }}</span>
      </div>
    </div>
    <div class="comparison-conclusion">
      <b>{{ t('判断原因') }}</b>
      <p>{{ criterion.reason }}</p>
      <button type="button" class="truth-action">{{ t('我确实做过，补充事实') }}</button>
      <small>{{ t('仅补充真实经历；未实际使用请保持“未说明”。') }}</small>
    </div>
  </div>
</template>
