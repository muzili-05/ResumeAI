<script setup lang="ts">
import { computed, ref } from 'vue'

interface ProjectFile {
  path: string
  category: string
  description: string
  size: number
  content?: string
}

interface ProjectModule {
  name: string
  type: string
  port: string
  focus: string
  files: number
  color: string
}

const demoFiles: ProjectFile[] = [
  {
    path: 'pom.xml',
    category: '工程配置',
    description: '根 Maven 聚合工程，统一管理 backend 模块。',
    size: 2450,
  },
  {
    path: 'docker-compose.yml',
    category: '基础设施',
    description: '启动 MySQL 和 Redis 开发依赖。',
    size: 1220,
  },
  {
    path: 'backend/pom.xml',
    category: '工程配置',
    description: '后端父 POM，管理 Spring Boot、Java 17 和各业务模块。',
    size: 3380,
  },
  {
    path: 'backend/src/main/java/.../common/security/JwtAuthenticationFilter.java',
    category: '公共模块',
    description: '解析 Authorization Bearer JWT，并把用户身份放入 Spring Security。',
    size: 2860,
  },
  {
    path: 'backend/src/main/java/.../ResumeAiApplication.java',
    category: '单体启动模块',
    description: '唯一 Spring Boot 启动类，扫描并组装所有业务模块。',
    size: 1680,
  },
  {
    path: 'backend/src/main/java/.../auth/controller/AuthController.java',
    category: '认证服务',
    description: '注册、登录和 JWT 签发入口。',
    size: 2140,
  },
  {
    path: 'backend/src/main/java/.../resume/controller/ResumeController.java',
    category: '简历服务',
    description: '上传、查询和 JD 优化入口。',
    size: 3720,
  },
  {
    path: 'backend/src/main/java/.../resume/service/ResumeParsingListener.java',
    category: '简历服务',
    description: '事务提交后异步提取 PDF，并调用 AI 结构化解析。',
    size: 4280,
  },
  {
    path: 'backend/src/main/java/.../analysis/client/DeepSeekClient.java',
    category: 'AI 分析服务',
    description: '统一封装 DeepSeek HTTP 调用、超时和失败降级。',
    size: 3970,
  },
  {
    path: 'backend/src/main/java/.../analysis/service/AiCareerService.java',
    category: 'AI 分析服务',
    description: '简历解析、JD 优化、面试出题和回答评分用例。',
    size: 11200,
  },
  {
    path: 'backend/src/main/java/.../interview/controller/MockInterviewController.java',
    category: '面试服务',
    description: '创建会话、提交回答、结束面试和查询历史。',
    size: 3280,
  },
  {
    path: 'backend/src/main/java/.../interview/service/MockInterviewService.java',
    category: '面试服务',
    description: '编排简历读取、AI 评分、追问和会话持久化。',
    size: 12100,
  },
  {
    path: 'backend/src/main/resources/db/monolith-schema.sql',
    category: '数据库',
    description: '创建 interview_sessions 和 interview_turns。',
    size: 1830,
  },
  {
    path: 'frontend/src/views/ResumeUploadView.vue',
    category: '前端页面',
    description: '简历管理入口：上传 PDF、筛选简历并跳转到对应功能页。',
    size: 8700,
  },
  {
    path: 'frontend/src/views/ResumeDetailView.vue',
    category: '前端页面',
    description: '独立展示解析进度、失败原因和结构化简历结果。',
    size: 7900,
  },
  {
    path: 'frontend/src/views/ResumeOptimizeView.vue',
    category: '前端页面',
    description: '独立输入岗位 JD，并展示匹配度与可执行优化建议。',
    size: 7200,
  },
  {
    path: 'frontend/src/views/MockInterviewView.vue',
    category: '前端页面',
    description: '展示面试题、回答、逐轮反馈和最终报告。',
    size: 8900,
  },
  {
    path: 'frontend/src/api/http.ts',
    category: '前端基础',
    description: 'Axios 请求封装，自动附加 JWT 和处理 401。',
    size: 1320,
  },
  {
    path: 'docs/system-demo.md',
    category: '项目文档',
    description: '模块化单体、异步解析和演示流程说明。',
    size: 15400,
  },
]

const moduleCatalog: ProjectModule[] = [
  {
    name: 'backend',
    type: 'Spring Boot 单体应用',
    port: '8080',
    focus: '一个 Maven 工程内完成认证、简历、AI 分析、模拟面试和数据访问。',
    files: 83,
    color: 'purple',
  },
  {
    name: 'frontend',
    type: 'Vue 3 + TypeScript',
    port: '5173',
    focus: '登录、简历、模拟面试和项目解析演示。',
    files: 18,
    color: 'cyan',
  },
]

const files = ref<ProjectFile[]>([])
const selectedFile = ref<ProjectFile | null>(null)
const analysisStage = ref<'idle' | 'scanning' | 'done'>('idle')
const progress = ref(0)
const progressText = ref('等待载入项目')
const sourceName = ref('ResumeAI 演示项目')
const detectedTech = ref<string[]>([])
const modules = ref<ProjectModule[]>([])
const customAnalysis = ref(false)

const fileCount = computed(() => files.value.length)
const serviceCount = computed(
  () => modules.value.filter((module) => module.name === 'backend').length,
)
const sourceLabel = computed(() => (customAnalysis.value ? '本地文件夹' : '内置演示数据'))
const treeGroups = computed(() => {
  const groups = new Map<string, ProjectFile[]>()
  files.value.forEach((file) => {
    const group = file.path.split('/')[0] || '根目录'
    if (!groups.has(group)) groups.set(group, [])
    groups.get(group)?.push(file)
  })
  return Array.from(groups.entries()).map(([name, items]) => ({ name, items }))
})

function wait(ms: number) {
  return new Promise((resolve) => window.setTimeout(resolve, ms))
}

async function runAnalysis(inputFiles: ProjectFile[], name: string, custom = false) {
  analysisStage.value = 'scanning'
  progress.value = 8
  progressText.value = '扫描目录和文件清单'
  files.value = inputFiles
  sourceName.value = name
  customAnalysis.value = custom
  selectedFile.value = null
  await wait(350)
  progress.value = 34
  progressText.value = '识别工程类型和依赖'
  await wait(350)
  detectedTech.value = detectTechnologies(inputFiles)
  modules.value = deriveModules(inputFiles)
  progress.value = 68
  progressText.value = '建立模块关系和运行流程'
  await wait(350)
  progress.value = 100
  progressText.value = '项目解析完成'
  analysisStage.value = 'done'
}

function loadDemo() {
  void runAnalysis(demoFiles, 'ResumeAI 演示项目')
}

async function readProjectFiles(fileList: FileList) {
  const selected = Array.from(fileList).slice(0, 300)
  const loaded = await Promise.all(
    selected.map(async (file) => {
      const path = file.webkitRelativePath || file.name
      let content = ''
      if (file.size <= 120_000 && /\.(java|ts|vue|yml|yaml|xml|md|json|sql)$/i.test(path)) {
        try {
          content = await file.text()
        } catch {
          content = ''
        }
      }
      return {
        path,
        category: classify(path),
        description: describe(path),
        size: file.size,
        content,
      }
    }),
  )
  await runAnalysis(loaded, selected[0]?.webkitRelativePath?.split('/')[0] || '本地项目', true)
  ElMessage.success(`已分析 ${loaded.length} 个项目文件`)
}

function chooseDirectory(event: Event) {
  const input = event.target as HTMLInputElement
  if (input.files?.length) void readProjectFiles(input.files)
  input.value = ''
}

function detectTechnologies(inputFiles: ProjectFile[]) {
  const text = inputFiles
    .map((file) => `${file.path} ${file.content || ''}`)
    .join('\n')
    .toLowerCase()
  const result: string[] = []
  if (text.includes('pom.xml') || text.includes('spring-boot')) result.push('Java / Maven')
  if (text.includes('spring-cloud') || text.includes('gateway') || text.includes('openfeign'))
    result.push('Spring Cloud')
  if (text.includes('.vue') || text.includes('vue')) result.push('Vue 3')
  if (text.includes('mysql') || text.includes('schema.sql')) result.push('MySQL')
  if (text.includes('jwt')) result.push('JWT 鉴权')
  if (text.includes('docker')) result.push('Docker')
  if (text.includes('deepseek')) result.push('DeepSeek LLM')
  if (text.includes('redis')) result.push('Redis')
  return result.length ? result : ['待识别项目技术栈']
}

function deriveModules(inputFiles: ProjectFile[]) {
  const paths = inputFiles.map((file) => file.path.toLowerCase())
  return moduleCatalog
    .filter((module) => {
      if (!inputFiles.length || !customAnalysis.value) return true
      return paths.some(
        (path) =>
          path.includes(`/${module.name.toLowerCase()}/`) ||
          path.startsWith(`${module.name.toLowerCase()}/`),
      )
    })
    .map((module) => ({
      ...module,
      files: customAnalysis.value
        ? inputFiles.filter((file) => file.path.toLowerCase().includes(module.name.toLowerCase()))
            .length || module.files
        : module.files,
    }))
}

function classify(path: string) {
  if (path.includes('/src/views/')) return '前端页面'
  if (path.includes('/src/main/java/')) return 'Java 业务代码'
  if (path.includes('/resources/db/')) return '数据库'
  if (path.endsWith('.yml') || path.endsWith('.yaml') || path.endsWith('.xml')) return '工程配置'
  if (path.startsWith('docs/')) return '项目文档'
  return '项目文件'
}

function describe(path: string) {
  if (path.endsWith('pom.xml')) return 'Maven 工程配置，决定模块、依赖和构建方式。'
  if (path.endsWith('.vue')) return 'Vue 页面组件，负责展示状态和触发 API。'
  if (path.endsWith('.java')) return 'Java 后端代码，承担业务、接口或基础设施职责。'
  if (path.endsWith('.yml') || path.endsWith('.yaml'))
    return '运行配置，例如端口、数据库和服务地址。'
  if (path.endsWith('.sql')) return '数据库初始化或表结构脚本。'
  return '项目资源文件。'
}

function selectFile(file: ProjectFile) {
  selectedFile.value = file
}

loadDemo()
</script>

<template>
  <section class="page-wrap project-analysis-page">
    <header class="project-heading">
      <div>
        <span class="eyebrow">PROJECT ANALYZER</span>
        <h1>项目解析站</h1>
        <p>把复杂项目拆成看得懂的模块、文件和运行流程。</p>
      </div>
      <div class="project-actions">
        <el-button @click="loadDemo">重新载入演示项目</el-button>
        <label class="folder-button"
          ><span>选择本地项目文件夹</span
          ><input type="file" webkitdirectory directory multiple @change="chooseDirectory"
        /></label>
      </div>
    </header>

    <section class="analysis-console">
      <div class="console-intro">
        <span class="console-dot"></span>
        <div>
          <b>{{ sourceName }}</b
          ><small>{{ sourceLabel }} · 文件名和可读源码仅在浏览器内分析</small>
        </div>
      </div>
      <div class="console-progress">
        <span>{{ progressText }}</span
        ><el-progress
          :percentage="progress"
          :status="analysisStage === 'done' ? 'success' : undefined"
          :stroke-width="8"
        />
      </div>
    </section>

    <div v-if="analysisStage === 'done'" class="analysis-dashboard">
      <section class="metric-row">
        <div>
          <span>项目文件</span><strong>{{ fileCount }}</strong
          ><small>已扫描文件</small>
        </div>
        <div>
          <span>Java 进程</span><strong>{{ serviceCount }}</strong
          ><small>唯一 Spring Boot 入口</small>
        </div>
        <div><span>前后端</span><strong>2</strong><small>Vue3 + Spring Boot</small></div>
        <div>
          <span>解析来源</span><strong>{{ customAnalysis ? '本地' : 'Demo' }}</strong
          ><small>{{ customAnalysis ? '浏览器文件分析' : '内置演示数据' }}</small>
        </div>
      </section>

      <div class="analysis-columns">
        <section class="analysis-card tech-card">
          <div class="analysis-card-title">
            <div>
              <span class="eyebrow">TECH STACK</span>
              <h2>技术栈识别</h2>
            </div>
            <el-tag type="success">已完成</el-tag>
          </div>
          <p>根据工程文件、依赖名和源码关键词推断项目技术组成。</p>
          <div class="tech-tags">
            <el-tag v-for="tech in detectedTech" :key="tech" effect="plain" size="large">{{
              tech
            }}</el-tag>
          </div>
          <div class="analysis-callout">
            <b>分析结论</b>
            <p>
              这是一个前后端分离的 Java 单体项目，后端只有一个 Maven 工程和一个 Spring Boot
              应用，认证、简历、AI 和面试通过 Java 包保持职责清晰。
            </p>
          </div>
        </section>
        <section class="analysis-card tree-card">
          <div class="analysis-card-title">
            <div>
              <span class="eyebrow">FILE MAP</span>
              <h2>文件地图</h2>
            </div>
            <span class="muted">点击文件查看作用</span>
          </div>
          <div class="file-tree">
            <div v-for="group in treeGroups" :key="group.name" class="tree-group">
              <b>📁 {{ group.name }}</b
              ><button
                v-for="file in group.items"
                :key="file.path"
                :class="{ active: selectedFile?.path === file.path }"
                @click="selectFile(file)"
              >
                └ {{ file.path.split('/').slice(1).join('/') || file.path }}
              </button>
            </div>
          </div>
        </section>
      </div>

      <section class="analysis-card module-analysis">
        <div class="analysis-card-title">
          <div>
            <span class="eyebrow">MODULE BREAKDOWN</span>
            <h2>模块拆解</h2>
          </div>
          <span class="muted">每个模块为什么存在？</span>
        </div>
        <div class="module-analysis-grid">
          <article
            v-for="module in modules"
            :key="module.name"
            :class="`module-analysis-item ${module.color}`"
          >
            <div class="module-top">
              <span>{{ module.type }}</span
              ><b>{{ module.port }}</b>
            </div>
            <h3>{{ module.name }}</h3>
            <p>{{ module.focus }}</p>
            <small>{{ module.files }} 个关联文件</small>
          </article>
        </div>
      </section>

      <div class="analysis-columns">
        <section class="analysis-card file-detail-card">
          <div class="analysis-card-title">
            <div>
              <span class="eyebrow">FILE INSIGHT</span>
              <h2>文件解析</h2>
            </div>
          </div>
          <el-empty v-if="!selectedFile" description="从右侧文件地图选择一个文件" /><template v-else
            ><div class="selected-file-path">{{ selectedFile.path }}</div>
            <el-tag>{{ selectedFile.category }}</el-tag>
            <p class="file-description">{{ selectedFile.description }}</p>
            <div class="file-facts">
              <span
                >大小 <b>{{ Math.max(1, Math.round(selectedFile.size / 100) / 10) }} KB</b></span
              ><span
                >用途
                <b>{{
                  selectedFile.path.endsWith('.java')
                    ? '后端逻辑'
                    : selectedFile.path.endsWith('.vue')
                      ? '前端交互'
                      : '配置/文档'
                }}</b></span
              >
            </div></template
          >
        </section>
        <section class="analysis-card flow-card">
          <div class="analysis-card-title">
            <div>
              <span class="eyebrow">RUNTIME FLOW</span>
              <h2>运行流程</h2>
            </div>
          </div>
          <ol class="analysis-flow">
            <li><b>用户操作</b><span>Vue 页面收集登录、简历和回答</span></li>
            <li><b>统一入口</b><span>单体安全过滤链校验 JWT</span></li>
            <li><b>业务编排</b><span>Resume / Interview 模块直接调用 Java Service</span></li>
            <li><b>AI 分析</b><span>Analysis 模块调用 DeepSeek 或明确降级</span></li>
            <li><b>数据留痕</b><span>MySQL 保存简历、会话和每轮评分</span></li>
          </ol>
        </section>
      </div>

      <section class="analysis-card demo-script-card">
        <div>
          <span class="eyebrow">DEMO SCRIPT</span>
          <h2>现场演示怎么讲</h2>
          <p>
            先点击“重新载入演示项目”，然后依次点击文件地图中的
            `ResumeParsingListener`、`AiCareerService` 和
            `MockInterviewService`，向观众说明一个请求如何从前端进入单体应用，经过领域模块调用
            LLM，最后保存结果。
          </p>
        </div>
        <div class="demo-script-steps">
          <span>01 扫描文件</span><span>02 识别模块</span><span>03 解释关键文件</span
          ><span>04 还原业务流程</span>
        </div>
      </section>
    </div>
  </section>
</template>
