<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { apiErrorMessage } from '../lib/api'
import { homePathForRole, useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const username = ref('')
const password = ref('')
const submitting = ref(false)
const errorMessage = ref('')
const sessionExpired = computed(() => route.query.expired === '1')

async function submit(): Promise<void> {
  errorMessage.value = ''
  submitting.value = true
  try {
    const user = await auth.login({ username: username.value.trim(), password: password.value })
    const requested = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/')
      ? route.query.redirect
      : homePathForRole(user.role)
    await router.replace(requested)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '登录失败，请检查网络后重试')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <main class="login-view">
    <section class="login-brand" aria-labelledby="brand-title">
      <div class="brand brand-light"><span class="brand-mark" aria-hidden="true">知</span>知课</div>
      <div class="login-intro">
        <p class="eyebrow">COURSE RAG QA</p>
        <h1 id="brand-title">让每一次提问，<br>都回到课程本身。</h1>
        <p>基于课程资料的智能答疑系统。答案有出处，学习有路径，教师更从容。</p>
      </div>
      <ol class="demo-flow" aria-label="系统流程">
        <li><span>1</span>教师创建课程并上传资料</li>
        <li><span>2</span>系统解析资料并建立知识库</li>
        <li><span>3</span>学生提问、追问并查看原文出处</li>
      </ol>
    </section>

    <section class="login-panel" aria-labelledby="login-title">
      <form class="login-box" data-test="login-form" @submit.prevent="submit">
        <p class="eyebrow">M1 · 身份认证</p>
        <h2 id="login-title">登录知课</h2>
        <p class="login-description">使用教师或学生账号进入对应工作区。</p>

        <div v-if="sessionExpired" class="notice" role="status">登录状态已失效，请重新登录。</div>
        <div v-if="errorMessage" class="error-banner" role="alert">{{ errorMessage }}</div>

        <label class="form-field" for="username">
          <span>用户名</span>
          <input
            id="username"
            v-model="username"
            name="username"
            autocomplete="username"
            required
            maxlength="50"
            placeholder="请输入用户名"
            :disabled="submitting"
          >
        </label>
        <label class="form-field" for="password">
          <span>密码</span>
          <input
            id="password"
            v-model="password"
            name="password"
            type="password"
            autocomplete="current-password"
            required
            maxlength="72"
            placeholder="请输入密码"
            :disabled="submitting"
          >
        </label>
        <button class="primary-button login-submit" type="submit" :disabled="submitting">
          {{ submitting ? '正在登录…' : '登录' }}
        </button>
        <p class="login-note">本地账号由后端环境变量初始化；正式环境不会提供身份切换入口。</p>
      </form>
    </section>
  </main>
</template>
