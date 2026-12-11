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
    <p>M1 身份认证、M2 课程资料、M3 向量建库、M4 可溯源问答和 M5 学生反馈均已接入。</p>
    <RouterLink class="primary-button link-button workspace-entry" :to="courseHome">
      {{ auth.user?.role === 'TEACHER' ? '进入课程管理' : '浏览课程' }}
    </RouterLink>
  </section>
</template>
