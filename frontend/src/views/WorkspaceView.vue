<script setup lang="ts">
import { computed } from 'vue'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const isTeacher = computed(() => auth.user?.role === 'TEACHER')
</script>

<template>
  <section class="page-head">
    <div>
      <p class="eyebrow">M1 已完成</p>
      <h1>{{ isTeacher ? '课程总览' : '我的课程' }}</h1>
      <p>{{ isTeacher ? '教师身份与课程归属校验已就绪，下一阶段开始课程和资料管理。' : '学生身份与独立学习路由已就绪，后续将在这里选择课程并提问。' }}</p>
    </div>
  </section>

  <section class="milestone-panel" aria-labelledby="milestone-title">
    <div class="milestone-copy">
      <span class="status-dot" aria-hidden="true"></span>
      <div>
        <h2 id="milestone-title">真实账号认证已经接通</h2>
        <p>当前身份为 <strong>{{ auth.user?.displayName }}</strong>，系统只会展示与你角色相符的导航。</p>
      </div>
    </div>
    <ul class="milestone-list">
      <li>JWT 登录与刷新身份恢复</li>
      <li>角色路由和接口权限校验</li>
      <li>Flyway 业务数据模型</li>
    </ul>
    <div class="next-step"><strong>下一里程碑：M2</strong><span>课程 CRUD、真实文件上传和资料状态管理</span></div>
  </section>
</template>
