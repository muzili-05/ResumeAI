import { watch } from 'vue'
import {
  createRouter,
  createWebHistory,
  type NavigationGuard,
  type RouteRecordRaw,
} from 'vue-router'
import { getToken } from '../auth/session'
import { locale, t, type Message } from '../i18n'

declare module 'vue-router' {
  interface RouteMeta {
    title?: Message
  }
}

export const ROUTE_NAMES = {
  HOME: 'home',
  LOGIN: 'login',
  RESUMES: 'resumes',
  RESUME_DETAIL: 'resume-detail',
  RESUME_OPTIMIZE: 'resume-optimize',
  MOCK_INTERVIEWS: 'mock-interviews',
  INTERVIEW_RECORDS: 'interview-records',
  JOB_APPLICATIONS: 'job-applications',
  KNOWLEDGE: 'knowledge',
  PROFILE: 'profile',
  SETTINGS: 'settings',
  NOT_FOUND: 'not-found',
} as const

const routes = [
  {
    path: '/',
    name: ROUTE_NAMES.HOME,
    component: () => import('../views/HomeView.vue'),
    meta: { public: true, title: '首页' },
  },
  {
    path: '/login',
    name: ROUTE_NAMES.LOGIN,
    component: () => import('../views/LoginView.vue'),
    meta: { public: true, guestOnly: true, title: '登录' },
  },
  {
    path: '/resumes',
    name: ROUTE_NAMES.RESUMES,
    component: () => import('../views/ResumeUploadView.vue'),
    meta: { requiresAuth: true, title: '简历解析' },
  },
  {
    path: '/resumes/:id/optimize',
    name: ROUTE_NAMES.RESUME_OPTIMIZE,
    component: () => import('../views/ResumeOptimizeView.vue'),
    meta: { requiresAuth: true, title: 'JD 优化' },
  },
  {
    path: '/resumes/:id',
    name: ROUTE_NAMES.RESUME_DETAIL,
    component: () => import('../views/ResumeDetailView.vue'),
    meta: { requiresAuth: true, title: '简历详情' },
  },
  {
    path: '/interviews',
    name: ROUTE_NAMES.MOCK_INTERVIEWS,
    component: () => import('../views/MockInterviewView.vue'),
    meta: { requiresAuth: true, title: '模拟面试' },
  },
  {
    path: '/interview-records',
    name: ROUTE_NAMES.INTERVIEW_RECORDS,
    component: () => import('../views/InterviewRecordsView.vue'),
    meta: { requiresAuth: true, title: '面试记录' },
  },
  {
    path: '/knowledge',
    name: ROUTE_NAMES.KNOWLEDGE,
    component: () => import('../views/KnowledgeView.vue'),
    meta: { requiresAuth: true, title: '知识库' },
  },
  {
    path: '/job-applications',
    name: ROUTE_NAMES.JOB_APPLICATIONS,
    component: () => import('../views/JobApplicationsView.vue'),
    meta: { requiresAuth: true, title: '投递记录' },
  },
  {
    path: '/profile',
    name: ROUTE_NAMES.PROFILE,
    component: () => import('../views/ProfileView.vue'),
    meta: { requiresAuth: true, title: '个人主页' },
  },
  {
    path: '/settings',
    name: ROUTE_NAMES.SETTINGS,
    component: () => import('../views/SettingsView.vue'),
    meta: { requiresAuth: true, title: '设置' },
  },
  {
    path: '/:pathMatch(.*)*',
    name: ROUTE_NAMES.NOT_FOUND,
    component: () => import('../views/NotFoundView.vue'),
    meta: { public: true, title: '页面不存在' },
  },
] satisfies RouteRecordRaw[]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

export function createAuthGuard(readToken: () => string | null = getToken): NavigationGuard {
  return (to) => {
    const authenticated = Boolean(readToken())
    if (to.meta.requiresAuth && !authenticated) {
      return { name: ROUTE_NAMES.LOGIN, query: { redirect: to.fullPath } }
    }
    if (to.meta.guestOnly && authenticated) {
      return { name: ROUTE_NAMES.HOME }
    }
    return true
  }
}

router.beforeEach(createAuthGuard())
// 换页面和切换语言都要更新浏览器标题
watch([router.currentRoute, locale], ([route]) => {
  document.title = route.meta.title ? `${t(route.meta.title)} | ResumeAI` : 'ResumeAI'
})

export default router
