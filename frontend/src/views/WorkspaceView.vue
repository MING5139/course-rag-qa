<script setup lang="ts">
import { computed } from 'vue'
import { homePathForRole, useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const courseHome = computed(() => auth.user ? homePathForRole(auth.user.role) : '/login')
</script>

<template>
  <section class="workspace-section">
    <p class="eyebrow">课程 RAG 答疑工作区</p>
    <h1>欢迎使用知课</h1>
    <p>M1 身份认证、M2 课程资料闭环和 M3 真实向量建库已经接入。后续问答与引用功能会在对应里程碑开放。</p>
    <RouterLink class="primary-button link-button workspace-entry" :to="courseHome">
      {{ auth.user?.role === 'TEACHER' ? '进入课程管理' : '浏览课程' }}
    </RouterLink>
  </section>
</template>
