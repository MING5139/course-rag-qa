<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { deleteDocument, listDocuments, reparseDocument, uploadDocument } from '../lib/courses'
import { apiErrorMessage } from '../lib/api'
import type { CourseDocument, DocumentStatus } from '../types/course'

const MAX_FILE_SIZE = 50 * 1024 * 1024
const route = useRoute()
const courseId = computed(() => String(route.params.courseId))
const courseName = computed(() => typeof route.query.name === 'string' ? route.query.name : '课程资料')
const documents = ref<CourseDocument[]>([])
const selectedFile = ref<File | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const loading = ref(true)
const refreshing = ref(false)
const uploading = ref(false)
const actionId = ref<string | null>(null)
const errorMessage = ref('')
const noticeMessage = ref('')
let pollTimer: number | undefined
let documentRequest = 0
let pendingLoads = 0

const hasProcessingDocuments = computed(() => documents.value.some(document =>
  document.status === 'PENDING' || document.status === 'PARSING'))

async function loadDocuments(background = false): Promise<void> {
  if (background && pendingLoads > 0) return
  const requestId = ++documentRequest
  const requestedCourseId = courseId.value
  pendingLoads += 1
  refreshing.value = true
  if (!background) loading.value = true
  try {
    const items = await listDocuments(requestedCourseId)
    if (requestId !== documentRequest) return
    documents.value = items
    if (!background) errorMessage.value = ''
  } catch (error) {
    if (requestId === documentRequest) errorMessage.value = apiErrorMessage(error, '资料列表加载失败')
  } finally {
    pendingLoads -= 1
    if (requestId === documentRequest) {
      refreshing.value = false
      loading.value = false
    }
  }
}

function selectFile(event: Event): void {
  const input = event.target as HTMLInputElement
  selectedFile.value = input.files?.[0] ?? null
  errorMessage.value = ''
}

function validateFile(file: File): string | null {
  if (!/\.(pdf|doc|docx|ppt|pptx)$/i.test(file.name)) return '仅支持 PDF、DOC、DOCX、PPT 和 PPTX 文件。'
  if (file.size <= 0) return '不能上传空文件。'
  if (file.size > MAX_FILE_SIZE) return '单个资料不能超过 50 MB。'
  return null
}

async function upload(): Promise<void> {
  if (!selectedFile.value) {
    errorMessage.value = '请先选择需要上传的资料。'
    return
  }
  const validationError = validateFile(selectedFile.value)
  if (validationError) {
    errorMessage.value = validationError
    return
  }
  const targetCourseId = courseId.value
  uploading.value = true
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    await uploadDocument(targetCourseId, selectedFile.value)
    if (targetCourseId === courseId.value) {
      noticeMessage.value = '资料已上传，处理任务已进入队列。'
      selectedFile.value = null
      if (fileInput.value) fileInput.value.value = ''
    }
    await loadDocuments(true)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '资料上传失败')
  } finally {
    uploading.value = false
  }
}

async function reparse(document: CourseDocument): Promise<void> {
  actionId.value = document.id
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    await reparseDocument(document.id)
    noticeMessage.value = `已重新提交“${document.originalName}”的处理任务。`
    await loadDocuments(true)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '重新解析失败')
  } finally {
    actionId.value = null
  }
}

async function remove(document: CourseDocument): Promise<void> {
  if (!window.confirm(`确认删除“${document.originalName}”吗？该操作会同时删除对应索引和原始文件。`)) return
  actionId.value = document.id
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    await deleteDocument(document.id)
    noticeMessage.value = '资料及其索引已删除。'
    await loadDocuments(true)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '资料删除失败')
  } finally {
    actionId.value = null
  }
}

function statusLabel(status: DocumentStatus): string {
  return { PENDING: '等待处理', PARSING: '正在解析', READY: '可用', FAILED: '处理失败' }[status]
}

function formatSize(size: number): string {
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

function formatTime(value: string): string {
  return new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).format(new Date(value))
}

onMounted(() => {
  void loadDocuments()
  pollTimer = window.setInterval(() => {
    if (hasProcessingDocuments.value) void loadDocuments(true)
  }, 2000)
})

watch(courseId, () => {
  documents.value = []
  selectedFile.value = null
  if (fileInput.value) fileInput.value.value = ''
  actionId.value = null
  errorMessage.value = ''
  noticeMessage.value = ''
  void loadDocuments()
})

onUnmounted(() => {
  if (pollTimer !== undefined) window.clearInterval(pollTimer)
})
</script>

<template>
  <section class="workspace-section">
    <RouterLink class="back-link" :to="{ name: 'teacher-courses' }">← 返回课程管理</RouterLink>
    <div class="section-heading">
      <div>
        <p class="eyebrow">课程资料</p>
        <h1>{{ courseName }} · 资料管理</h1>
        <p>上传课件后跟踪处理状态；失败资料会保留原因，并可重新解析。</p>
      </div>
    </div>

    <div class="notice">资料已接入真实解析、知识分段与向量索引。默认哈希向量仅用于功能联调；语义检索请配置真实 Embedding 模型。</div>
    <div v-if="noticeMessage" class="success-banner" role="status">{{ noticeMessage }}</div>
    <div v-if="errorMessage" class="error-banner" role="alert">{{ errorMessage }}</div>

    <form class="upload-panel" @submit.prevent="upload">
      <label class="form-field" for="document-file">
        <span>选择课程资料</span>
        <input
          id="document-file"
          ref="fileInput"
          data-test="document-file"
          type="file"
          accept=".pdf,.doc,.docx,.ppt,.pptx"
          :disabled="uploading"
          @change="selectFile"
        >
      </label>
      <div class="upload-actions">
        <span>{{ selectedFile ? `${selectedFile.name} · ${formatSize(selectedFile.size)}` : '单个文件不超过 50 MB' }}</span>
        <button class="primary-button" data-test="upload-document" type="submit" :disabled="uploading">
          {{ uploading ? '正在上传…' : '上传资料' }}
        </button>
      </div>
    </form>

    <div class="document-list-heading">
      <h2>课程资料</h2>
      <button class="secondary-button" type="button" :disabled="refreshing" @click="loadDocuments()">刷新状态</button>
    </div>
    <div v-if="loading" class="empty-state" role="status">正在加载资料…</div>
    <div v-else-if="!documents.length" class="empty-state">
      <h2>尚未上传资料</h2>
      <p>建议先上传课程大纲或一个章节的课件。</p>
    </div>
    <div v-else class="document-list" data-test="document-list" aria-live="polite">
      <article v-for="document in documents" :key="document.id" class="document-row">
        <div class="document-main">
          <div class="document-title">
            <h3>{{ document.originalName }}</h3>
            <span class="status-badge" :class="`status-${document.status.toLowerCase()}`">{{ statusLabel(document.status) }}</span>
          </div>
          <p>{{ formatSize(document.sizeBytes) }} · 上传于 {{ formatTime(document.createdAt) }} · 重试 {{ document.retryCount }} 次</p>
          <p v-if="document.chunkCount !== null">知识片段：{{ document.chunkCount }}</p>
          <p v-if="document.status === 'FAILED' && document.failureReason" class="failure-reason">
            失败原因：{{ document.failureReason }}
          </p>
          <p v-if="document.status === 'PENDING' || document.status === 'PARSING'" class="processing-hint">
            页面会每 2 秒自动刷新处理状态。
          </p>
        </div>
        <div class="button-row document-actions">
          <button
            class="secondary-button"
            type="button"
            :disabled="actionId === document.id || document.status === 'PENDING' || document.status === 'PARSING'"
            @click="reparse(document)"
          >{{ actionId === document.id ? '正在提交…' : '重新解析' }}</button>
          <button
            class="danger-button"
            type="button"
            :disabled="actionId === document.id || document.status === 'PENDING' || document.status === 'PARSING'"
            @click="remove(document)"
          >删除</button>
        </div>
      </article>
    </div>
  </section>
</template>
