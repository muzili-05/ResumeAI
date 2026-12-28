<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { t } from '../i18n'
</script>

<template>
  <section class="not-found" aria-labelledby="not-found-title">
    <p class="status-code">404</p>
    <h1 id="not-found-title">{{ t('页面不存在') }}</h1>
    <p>{{ t('你访问的地址可能已被移动或删除。') }}</p>
    <RouterLink to="/">{{ t('返回首页') }}</RouterLink>
  </section>
</template>

<style scoped>
.not-found {
  max-width: 36rem;
  margin: 6rem auto;
  text-align: center;
}

.status-code {
  margin: 0;
  color: #409eff;
  font-size: 4rem;
  font-weight: 700;
}
</style>
