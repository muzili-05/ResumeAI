<script setup lang="ts">
import { ROUTE_NAMES } from '../router'
</script>

<template>
  <section class="hero demo-hero">
    <el-tag type="primary">DeepSeek 驱动的求职演示平台</el-tag>
    <h1>从一份简历，走完整个求职准备流程</h1>
    <p>异步解析 PDF，按岗位 JD 生成优化建议，再由 AI 面试官基于简历逐题提问、动态追问并评分。</p>
    <div class="hero-actions">
      <el-button type="primary" size="large" @click="$router.push({ name: ROUTE_NAMES.RESUMES })">
        开始体验
      </el-button>
      <el-button size="large" @click="$router.push({ name: ROUTE_NAMES.PROJECT_ANALYSIS })">
        分析这个项目
      </el-button>
    </div>
    <div class="feature-grid">
      <article>
        <b>01</b>
        <h3>异步简历解析</h3>
        <p>上传立即返回，后台线程提取 PDF 并调用 AI。</p>
      </article>
      <article>
        <b>02</b>
        <h3>JD 定向优化</h3>
        <p>技能匹配、差距定位、摘要重写与真实建议。</p>
      </article>
      <article>
        <b>03</b>
        <h3>动态模拟面试</h3>
        <p>根据简历出题，依据回答追问，每轮评分留痕。</p>
      </article>
    </div>
  </section>
</template>
