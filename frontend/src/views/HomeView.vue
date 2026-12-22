<script setup lang="ts">
import { getToken } from '../auth/session'
import HomeWorkbench from '../components/HomeWorkbench.vue'
import { ROUTE_NAMES } from '../router'

// 登录和退出都会离开本页，进入时读一次就够
const loggedIn = Boolean(getToken())
</script>

<template>
  <HomeWorkbench v-if="loggedIn" />
  <section v-else class="hero demo-hero">
    <el-tag type="primary">DeepSeek 驱动 · 模型异常时自动本地降级</el-tag>
    <h1>从岗位匹配分析，到动态模拟面试</h1>
    <p>
      结合简历和岗位 JD
      生成匹配评分、技能差距及优化建议，再基于完整会话上下文动态提问、追问、评估回答并汇总报告。
    </p>
    <div class="hero-actions">
      <el-button type="primary" size="large" @click="$router.push({ name: ROUTE_NAMES.RESUMES })">
        开始简历与 JD 分析
      </el-button>
      <el-button size="large" @click="$router.push({ name: ROUTE_NAMES.MOCK_INTERVIEWS })">
        进入动态模拟面试
      </el-button>
    </div>
    <div class="feature-grid">
      <article>
        <b>01</b>
        <h3>简历与 JD 匹配</h3>
        <p>生成岗位匹配分、已匹配技能、待补强技能与可执行优化建议。</p>
      </article>
      <article>
        <b>02</b>
        <h3>上下文动态面试</h3>
        <p>结合简历、JD 和历史问答动态出题、追问，并逐轮评估回答。</p>
      </article>
      <article>
        <b>03</b>
        <h3>可靠降级</h3>
        <p>模型调用设置超时并捕获异常，服务不可用时仍返回本地规则结果。</p>
      </article>
    </div>
  </section>
</template>
