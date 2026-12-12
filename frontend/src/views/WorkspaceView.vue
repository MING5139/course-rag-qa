<script setup lang="ts">
import { computed } from 'vue'
import { homePathForRole, useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const isTeacher = computed(() => auth.user?.role === 'TEACHER')
const courseHome = computed(() => auth.user ? homePathForRole(auth.user.role) : '/login')
</script>

<template>
  <section class="workspace-section">
    <p class="eyebrow">课程 RAG 答疑工作区</p>
    <h1>欢迎使用知课</h1>
    <p>{{ isTeacher
      ? '在这里维护课程与学习资料，并查看学生对答案的评价。'
      : '在这里浏览课程资料，并围绕课程内容向智能助手提问。' }}</p>
    <RouterLink class="primary-button link-button workspace-entry" :to="courseHome">
      {{ isTeacher ? '进入课程管理' : '浏览课程' }}
    </RouterLink>
  </section>
</template>
