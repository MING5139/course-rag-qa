<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth'

interface NavigationItem {
  label: string
  to?: string
  milestone?: string
}

const auth = useAuthStore()
const router = useRouter()
const roleLabel = computed(() => auth.user?.role === 'TEACHER' ? '教师工作区' : '学生学习区')
const navigation = computed<NavigationItem[]>(() => auth.user?.role === 'TEACHER'
  ? [
      { label: '课程总览', to: '/teacher/courses' },
      { label: '资料管理', milestone: 'M2' },
      { label: '反馈记录', milestone: 'M5' },
    ]
  : [
      { label: '我的课程', to: '/student/courses' },
      { label: '智能问答', milestone: 'M4' },
      { label: '历史会话', milestone: 'M4' },
    ])

async function logout(): Promise<void> {
  auth.clearSession()
  await router.replace({ name: 'login' })
}
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar">
      <div class="brand brand-light"><span class="brand-mark" aria-hidden="true">知</span>知课</div>
      <p class="workspace-label">{{ roleLabel }}</p>
      <nav class="side-nav" aria-label="主导航">
        <template v-for="item in navigation" :key="item.label">
          <RouterLink v-if="item.to" class="nav-item" :to="item.to">{{ item.label }}</RouterLink>
          <span v-else class="nav-item nav-disabled" :title="`将在 ${item.milestone} 实现`">
            {{ item.label }}<small>{{ item.milestone }}</small>
          </span>
        </template>
      </nav>
      <div class="sidebar-user">
        <span class="user-avatar" aria-hidden="true">{{ auth.user?.displayName.slice(0, 1) }}</span>
        <span class="user-copy"><strong>{{ auth.user?.displayName }}</strong><small>{{ auth.user?.username }}</small></span>
        <button class="logout-button" type="button" aria-label="退出登录" @click="logout">退出</button>
      </div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <div><strong>{{ $route.meta.title }}</strong><span>基于 RAG 的课程知识点智能答疑 Web 系统</span></div>
        <span class="role-badge">{{ auth.user?.role === 'TEACHER' ? '教师' : '学生' }}</span>
      </header>
      <main class="main-content"><RouterView /></main>
    </div>
  </div>
</template>
