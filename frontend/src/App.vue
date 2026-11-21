<script setup lang="ts">
const services = [
  { name: 'Vue 3 前端', address: 'http://localhost:5173' },
  { name: 'Spring Boot 业务后端', address: 'http://localhost:8080/api/health' },
  { name: 'FastAPI RAG 服务', address: 'http://localhost:8000/internal/health' },
]
</script>

<template>
  <main class="workspace">
    <section class="hero">
      <p class="eyebrow">COURSE RAG QA</p>
      <h1>课程知识点智能答疑</h1>
      <p class="description">
        基础开发环境已就绪。后续将在当前工程上实现课程管理、资料建库与可溯源问答。
      </p>
    </section>

    <section class="service-grid" aria-label="开发服务地址">
      <article v-for="service in services" :key="service.name" class="service-card">
        <span class="status-dot" aria-hidden="true"></span>
        <h2>{{ service.name }}</h2>
        <a :href="service.address" target="_blank" rel="noreferrer">{{ service.address }}</a>
      </article>
    </section>
  </main>
</template>
