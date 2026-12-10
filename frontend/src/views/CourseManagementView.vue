<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { createCourse, deleteCourse, listCourses, updateCourse } from '../lib/courses'
import { apiErrorMessage } from '../lib/api'
import { useAuthStore } from '../stores/auth'
import type { Course } from '../types/course'

const auth = useAuthStore()
const isTeacher = computed(() => auth.user?.role === 'TEACHER')
const courses = ref<Course[]>([])
const loading = ref(true)
const saving = ref(false)
const deletingId = ref<string | null>(null)
const errorMessage = ref('')
const noticeMessage = ref('')
const page = ref(0)
const totalPages = ref(0)
const totalElements = ref(0)
const editorVisible = ref(false)
const editingId = ref<string | null>(null)
const form = reactive({ name: '', description: '' })

async function loadCourses(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await listCourses(page.value, 10)
    courses.value = response.items
    totalPages.value = response.totalPages
    totalElements.value = response.totalElements
    if (!response.items.length && page.value > 0) {
      page.value -= 1
      await loadCourses()
    }
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '课程列表加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  form.name = ''
  form.description = ''
  editorVisible.value = true
}

function openEdit(course: Course): void {
  editingId.value = course.id
  form.name = course.name
  form.description = course.description
  editorVisible.value = true
}

async function submitCourse(): Promise<void> {
  saving.value = true
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    const payload = { name: form.name.trim(), description: form.description.trim() }
    if (editingId.value) {
      await updateCourse(editingId.value, payload)
      noticeMessage.value = '课程信息已更新。'
    } else {
      await createCourse(payload)
      noticeMessage.value = '课程已创建，可以继续上传资料。'
    }
    editorVisible.value = false
    await loadCourses()
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '课程保存失败')
  } finally {
    saving.value = false
  }
}

async function removeCourse(course: Course): Promise<void> {
  if (!window.confirm(`确认删除课程“${course.name}”吗？存在资料或会话时系统将拒绝删除。`)) return
  deletingId.value = course.id
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    await deleteCourse(course.id)
    noticeMessage.value = '课程已删除。'
    await loadCourses()
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '课程删除失败')
  } finally {
    deletingId.value = null
  }
}

async function changePage(nextPage: number): Promise<void> {
  if (nextPage < 0 || nextPage >= totalPages.value) return
  page.value = nextPage
  await loadCourses()
}

function formatDate(value: string): string {
  return new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date(value))
}

onMounted(loadCourses)
</script>

<template>
  <section class="workspace-section">
    <div class="section-heading">
      <div>
        <p class="eyebrow">M2–M4 · 课程学习与资料管理</p>
        <h1>{{ isTeacher ? '课程管理' : '课程列表' }}</h1>
        <p>{{ isTeacher ? '维护自己负责的课程，并为每门课程准备可追溯的学习资料。' : '浏览全部可用课程；课程资料由负责教师统一维护。' }}</p>
      </div>
      <button v-if="isTeacher" class="primary-button" data-test="create-course" type="button" @click="openCreate">
        新建课程
      </button>
    </div>

    <div v-if="isTeacher" class="notice">
      M3 已接入真实文档解析、知识分段与 pgvector 向量索引；资料“可用”表示建库完成，可进入后续课程问答。
    </div>
    <div v-if="noticeMessage" class="success-banner" role="status">{{ noticeMessage }}</div>
    <div v-if="errorMessage" class="error-banner" role="alert">{{ errorMessage }}</div>

    <form v-if="editorVisible && isTeacher" class="course-editor" data-test="course-editor" @submit.prevent="submitCourse">
      <h2>{{ editingId ? '编辑课程' : '创建课程' }}</h2>
      <label class="form-field" for="course-name">
        <span>课程名称</span>
        <input id="course-name" v-model="form.name" required maxlength="100" placeholder="例如：操作系统">
      </label>
      <label class="form-field" for="course-description">
        <span>课程简介</span>
        <textarea id="course-description" v-model="form.description" maxlength="500" rows="3" placeholder="说明课程内容与适用对象" />
      </label>
      <div class="button-row">
        <button class="primary-button" type="submit" :disabled="saving">{{ saving ? '正在保存…' : '保存课程' }}</button>
        <button class="secondary-button" type="button" :disabled="saving" @click="editorVisible = false">取消</button>
      </div>
    </form>

    <div v-if="loading" class="empty-state" role="status">正在加载课程…</div>
    <div v-else-if="!courses.length" class="empty-state">
      <h2>{{ isTeacher ? '还没有课程' : '暂无可浏览课程' }}</h2>
      <p>{{ isTeacher ? '点击“新建课程”开始准备课程内容。' : '教师创建课程后会显示在这里。' }}</p>
    </div>
    <div v-else class="course-grid" data-test="course-list">
      <article v-for="course in courses" :key="course.id" class="course-card">
        <div class="course-card-heading">
          <span class="course-icon" aria-hidden="true">{{ course.name.slice(0, 1) }}</span>
          <span class="course-date">更新于 {{ formatDate(course.updatedAt) }}</span>
        </div>
        <h2>{{ course.name }}</h2>
        <p>{{ course.description || '教师尚未填写课程简介。' }}</p>
        <div class="course-stats">
          <span>资料 {{ course.documentCount }}</span>
          <span>可用 {{ course.readyDocumentCount }}</span>
        </div>
        <div class="button-row card-actions">
          <RouterLink
            v-if="isTeacher"
            class="primary-button link-button"
            :to="{ name: 'teacher-course-documents', params: { courseId: course.id }, query: { name: course.name } }"
          >资料管理</RouterLink>
          <button v-if="isTeacher" class="secondary-button" type="button" @click="openEdit(course)">编辑</button>
          <button
            v-if="isTeacher"
            class="danger-button"
            type="button"
            :disabled="deletingId === course.id"
            @click="removeCourse(course)"
          >{{ deletingId === course.id ? '正在删除…' : '删除' }}</button>
          <template v-else>
            <RouterLink
              class="primary-button link-button"
              :to="{ name: 'student-qa', query: { courseId: course.id } }"
            >进入问答</RouterLink>
            <span class="muted-label">只读浏览课程资料</span>
          </template>
        </div>
      </article>
    </div>

    <nav v-if="totalPages > 1" class="pagination" aria-label="课程分页">
      <button class="secondary-button" type="button" :disabled="page === 0" @click="changePage(page - 1)">上一页</button>
      <span>第 {{ page + 1 }} / {{ totalPages }} 页，共 {{ totalElements }} 门</span>
      <button class="secondary-button" type="button" :disabled="page >= totalPages - 1" @click="changePage(page + 1)">下一页</button>
    </nav>
  </section>
</template>
