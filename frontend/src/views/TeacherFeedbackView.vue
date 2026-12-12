<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiErrorMessage } from '../lib/api'
import { listAllCourses } from '../lib/courses'
import { listTeacherFeedback } from '../lib/conversations'
import type { Course, PageResponse } from '../types/course'
import type { FeedbackRating, FeedbackReason, FeedbackRecord } from '../types/conversation'

const courses = ref<Course[]>([])
const courseTruncated = ref(false)
const selectedCourseId = ref('')
const selectedRating = ref<FeedbackRating | ''>('')
const result = ref<PageResponse<FeedbackRecord>>({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })
const page = ref(0)
const loading = ref(true)
const errorMessage = ref('')
let feedbackRequest = 0
const reasonLabels: Record<FeedbackReason, string> = {
  INACCURATE: '回答不准确',
  NOT_ANSWERED: '未回答问题',
  CITATION_MISMATCH: '引用不匹配',
  OTHER: '其他',
}

async function loadFeedback(): Promise<void> {
  const requestId = ++feedbackRequest
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await listTeacherFeedback({
      courseId: selectedCourseId.value || undefined,
      rating: selectedRating.value || undefined,
      page: page.value,
      size: 20,
    })
    if (requestId !== feedbackRequest) return
    result.value = response
  } catch (error) {
    if (requestId === feedbackRequest) {
      errorMessage.value = apiErrorMessage(error, '反馈记录加载失败')
    }
  } finally {
    if (requestId === feedbackRequest) loading.value = false
  }
}

async function applyFilters(): Promise<void> {
  page.value = 0
  await loadFeedback()
}

async function changePage(nextPage: number): Promise<void> {
  if (nextPage < 0 || nextPage >= result.value.totalPages) return
  page.value = nextPage
  await loadFeedback()
}

function formatTime(value: string): string {
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  }).format(new Date(value))
}

function reasonLabel(reason: FeedbackReason | null): string {
  return reason ? reasonLabels[reason] : '—'
}

onMounted(async () => {
  try {
    const catalog = await listAllCourses()
    courses.value = catalog.items
    courseTruncated.value = catalog.truncated
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '课程筛选项加载失败')
  }
  await loadFeedback()
})
</script>

<template>
  <section class="workspace-section feedback-section">
    <div class="section-heading">
      <div>
        <p class="eyebrow">学生评价</p>
        <h1>反馈记录</h1>
        <p>查看本人课程中的真实学生评价，定位答案和引用的改进点。</p>
      </div>
      <button class="secondary-button" type="button" :disabled="loading" @click="loadFeedback">刷新</button>
    </div>

    <div class="feedback-filters" role="group" aria-label="反馈筛选">
      <label class="form-field" for="feedback-course"><span>课程</span>
        <select id="feedback-course" v-model="selectedCourseId" @change="applyFilters">
          <option value="">全部本人课程</option>
          <option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }}</option>
        </select>
      </label>
      <label class="form-field" for="feedback-rating"><span>评价</span>
        <select id="feedback-rating" v-model="selectedRating" @change="applyFilters">
          <option value="">全部评价</option><option value="UP">有用</option><option value="DOWN">需改进</option>
        </select>
      </label>
      <span class="feedback-total">共 {{ result.totalElements }} 条反馈</span>
    </div>
    <div v-if="courseTruncated" class="notice" role="status">
      课程数量较多，筛选下拉框仅加载前 {{ courses.length }} 门课程；如未找到目标课程，请联系课程管理员确认。
    </div>

    <div v-if="errorMessage" class="error-banner" role="alert">
      {{ errorMessage }} <button class="secondary-button" type="button" @click="loadFeedback">重试</button>
    </div>
    <div v-if="loading" class="empty-state" role="status">正在加载反馈记录…</div>
    <div v-else-if="!result.items.length" class="empty-state">
      <h2>暂无匹配反馈</h2><p>学生提交答案评价后，会显示在这里。</p>
    </div>
    <div v-else class="feedback-table-wrap" data-test="feedback-list">
      <table class="feedback-table">
        <thead><tr><th scope="col">会话与答案</th><th scope="col">课程 / 学生</th><th scope="col">评价</th><th scope="col">原因与说明</th><th scope="col">更新时间</th></tr></thead>
        <tbody>
          <tr v-for="item in result.items" :key="item.id">
            <td><strong>{{ item.question }}</strong><small>会话：{{ item.conversationTitle }}</small><details><summary>查看回答</summary><p>{{ item.answer }}</p></details></td>
            <td>{{ item.courseName }}<small>{{ item.studentName }}</small></td>
            <td><span class="rating-badge" :class="item.rating === 'UP' ? 'rating-up' : 'rating-down'">
              {{ item.rating === 'UP' ? '有用' : '需改进' }}</span></td>
            <td>{{ reasonLabel(item.reason) }}<small v-if="item.comment" class="feedback-comment">{{ item.comment }}</small></td>
            <td>{{ formatTime(item.updatedAt) }}</td>
          </tr>
        </tbody>
      </table>
    </div>

    <nav v-if="result.totalPages > 1" class="pagination" aria-label="反馈分页">
      <button class="secondary-button" type="button" :disabled="page === 0 || loading" @click="changePage(page - 1)">上一页</button>
      <span>第 {{ page + 1 }} / {{ result.totalPages }} 页</span>
      <button class="secondary-button" type="button" :disabled="page >= result.totalPages - 1 || loading" @click="changePage(page + 1)">下一页</button>
    </nav>
  </section>
</template>
