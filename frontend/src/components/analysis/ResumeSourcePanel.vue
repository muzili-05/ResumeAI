<script setup lang="ts">
import type { EvidenceReference, RequirementCriterion } from '../../api/types'

defineProps<{
  criterion: RequirementCriterion
  evidence: EvidenceReference[]
}>()
</script>

<template>
  <section class="resume-source-panel" aria-live="polite">
    <header>
      <div>
        <h3>简历原文（已定位到相关段落）</h3>
        <span v-if="evidence[0]">来源：{{ evidence[0].sectionName }}</span>
      </div>
    </header>
    <div v-if="evidence.length" class="source-quotes">
      <blockquote v-for="item in evidence" :key="item.evidenceId">
        <span class="evidence-badge">{{ item.evidenceId }}</span>
        {{ item.sourceText }}
      </blockquote>
    </div>
    <div v-else-if="criterion.closestSourceText" class="source-quotes">
      <blockquote>{{ criterion.closestSourceText }}</blockquote>
      <span class="source-missing"
        >此处未说明：{{ criterion.missingTerms.join('、') || criterion.criterionText }}</span
      >
    </div>
    <el-empty v-else :image-size="48" description="没有可定位的简历原文" />
  </section>
</template>
