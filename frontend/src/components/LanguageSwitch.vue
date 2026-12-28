<script setup lang="ts">
import { locale } from '../i18n'
</script>

<template>
  <!-- 显示的是点了之后会切到的语言，所以两种文字都不翻译 -->
  <button
    type="button"
    class="language-switch"
    :lang="locale === 'zh' ? 'en' : 'zh-CN'"
    :aria-label="locale === 'zh' ? 'Switch to English' : '切换到中文'"
    @click="locale = locale === 'zh' ? 'en' : 'zh'"
  >
    {{ locale === 'zh' ? 'EN' : '中文' }}
  </button>
</template>
