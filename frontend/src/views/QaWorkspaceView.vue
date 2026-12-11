<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { apiErrorMessage } from '../lib/api'
import { listCourses } from '../lib/courses'
import {
  askQuestion,
  createConversation,
  listConversations,
  listMessages,
  submitFeedback,
} from '../lib/conversations'
import type { Course } from '../types/course'
import type { Citation, Conversation, ConversationMessage, FeedbackReason } from '../types/conversation'

const route = useRoute()
const router = useRouter()
const courses = ref<Course[]>([])
const conversations = ref<Conversation[]>([])
const messages = ref<ConversationMessage[]>([])
const selectedCourseId = ref('')
const selectedConversationId = ref('')
const selectedCitation = ref<Citation | null>(null)
const question = ref('')
const loading = ref(true)
const conversationLoading = ref(false)
const messageLoading = ref(false)
const sending = ref(false)
const creating = ref(false)
const errorMessage = ref('')
const feedbackNotice = ref('')
const feedbackError = ref('')
const feedbackTarget = ref<ConversationMessage | null>(null)
const feedbackReason = ref<FeedbackReason>('INACCURATE')
const feedbackComment = ref('')
const feedbackPendingId = ref<string | null>(null)
const messageList = ref<HTMLElement | null>(null)
let conversationRequest = 0
let messageRequest = 0

const selectedCourse = computed(() => courses.value.find(course => course.id === selectedCourseId.value))
const currentConversation = computed(() => conversations.value.find(item => item.id === selectedConversationId.value))

async function loadCourses(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await listCourses(0, 100)
    courses.value = response.items
    const requested = typeof route.query.courseId === 'string' ? route.query.courseId : ''
    selectedCourseId.value = courses.value.some(course => course.id === requested)
      ? requested
      : courses.value[0]?.id ?? ''
    if (selectedCourseId.value) {
      const preferred = typeof route.query.conversationId === 'string' ? route.query.conversationId : undefined
      await loadConversations(preferred)
    }
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '课程加载失败')
  } finally {
    loading.value = false
  }
}

async function loadConversations(preferredId?: string): Promise<void> {
  const courseId = selectedCourseId.value
  const requestId = ++conversationRequest
  conversationLoading.value = true
  selectedConversationId.value = ''
  messages.value = []
  selectedCitation.value = null
  if (!courseId) return
  try {
    const items = await listConversations(courseId)
    if (requestId !== conversationRequest) return
    conversations.value = items
    const target = items.find(item => item.id === preferredId) ?? items[0]
    if (target) await openConversation(target.id, false)
  } catch (error) {
    if (requestId === conversationRequest) {
      errorMessage.value = apiErrorMessage(error, '会话列表加载失败')
    }
  } finally {
    if (requestId === conversationRequest) conversationLoading.value = false
  }
}

async function changeCourse(): Promise<void> {
  await router.replace({ query: { courseId: selectedCourseId.value } })
  await loadConversations()
}

async function openConversation(conversationId: string, updateRoute = true): Promise<void> {
  const requestId = ++messageRequest
  selectedConversationId.value = conversationId
  selectedCitation.value = null
  messageLoading.value = true
  errorMessage.value = ''
  try {
    const items = await listMessages(conversationId)
    if (requestId !== messageRequest) return
    messages.value = items
    if (updateRoute) {
      await router.replace({ query: { courseId: selectedCourseId.value, conversationId } })
    }
    await scrollToLatest()
  } catch (error) {
    if (requestId === messageRequest) errorMessage.value = apiErrorMessage(error, '历史消息加载失败')
  } finally {
    if (requestId === messageRequest) messageLoading.value = false
  }
}

async function newConversation(): Promise<void> {
  if (!selectedCourseId.value || creating.value || sending.value) return
  creating.value = true
  errorMessage.value = ''
  try {
    const conversation = await createConversation(selectedCourseId.value)
    conversations.value = [conversation, ...conversations.value]
    await openConversation(conversation.id)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '新建会话失败')
  } finally {
    creating.value = false
  }
}

async function sendQuestion(): Promise<void> {
  const content = question.value.trim()
  if (sending.value || !selectedCourseId.value) return
  if (!content) {
    errorMessage.value = '请输入课程相关问题。'
    return
  }
  sending.value = true
  errorMessage.value = ''
  try {
    let conversationId = selectedConversationId.value
    if (!conversationId) {
      const conversation = await createConversation(selectedCourseId.value)
      conversations.value = [conversation, ...conversations.value]
      conversationId = conversation.id
      selectedConversationId.value = conversationId
      messages.value = []
    }
    const result = await askQuestion(conversationId, content)
    messages.value.push(result.userMessage, result.assistantMessage)
    const conversation = conversations.value.find(item => item.id === conversationId)
    if (conversation) {
      if (conversation.title === '新会话') conversation.title = content.slice(0, 40)
      conversation.lastQuestionAt = result.userMessage.createdAt
      conversation.updatedAt = result.userMessage.createdAt
    }
    question.value = ''
    await router.replace({ query: { courseId: selectedCourseId.value, conversationId } })
    await scrollToLatest()
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '提问失败，请稍后重试')
  } finally {
    sending.value = false
  }
}

async function rateUp(message: ConversationMessage): Promise<void> {
  await saveFeedback(message, { rating: 'UP', reason: null, comment: null })
}

function openDownFeedback(message: ConversationMessage): void {
  if (feedbackPendingId.value) return
  feedbackTarget.value = message
  feedbackReason.value = message.feedback?.rating === 'DOWN' && message.feedback.reason
    ? message.feedback.reason
    : 'INACCURATE'
  feedbackComment.value = message.feedback?.rating === 'DOWN' ? message.feedback.comment ?? '' : ''
  feedbackError.value = ''
}

async function submitDownFeedback(): Promise<void> {
  if (!feedbackTarget.value) return
  await saveFeedback(feedbackTarget.value, {
    rating: 'DOWN', reason: feedbackReason.value, comment: feedbackComment.value.trim() || null,
  })
}

async function saveFeedback(
  message: ConversationMessage,
  payload: { rating: 'UP' | 'DOWN'; reason: FeedbackReason | null; comment: string | null },
): Promise<void> {
  if (feedbackPendingId.value) return
  feedbackPendingId.value = message.id
  feedbackNotice.value = ''
  feedbackError.value = ''
  try {
    message.feedback = await submitFeedback(message.id, payload)
    feedbackNotice.value = payload.rating === 'UP' ? '已记录：这个回答对你有帮助。' : '已保存改进建议，教师端可查看。'
    feedbackTarget.value = null
  } catch (error) {
    const text = apiErrorMessage(error, '反馈保存失败，请稍后重试')
    if (feedbackTarget.value) feedbackError.value = text
    else errorMessage.value = text
  } finally {
    feedbackPendingId.value = null
  }
}

function handleEnter(event: KeyboardEvent): void {
  if (!event.isComposing) void sendQuestion()
}

async function scrollToLatest(): Promise<void> {
  await nextTick()
  if (messageList.value) messageList.value.scrollTop = messageList.value.scrollHeight
}

function formatTime(value: string | null): string {
  if (!value) return '尚未提问'
  return new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).format(new Date(value))
}

watch(() => route.query.courseId, value => {
  if (typeof value === 'string' && value !== selectedCourseId.value && courses.value.some(course => course.id === value)) {
    selectedCourseId.value = value
    void loadConversations()
  }
})

onMounted(loadCourses)
</script>

<template>
  <section class="workspace-section qa-section">
    <div class="section-heading">
      <div>
        <p class="eyebrow">M4–M5 · 可溯源问答与学生反馈</p>
        <h1>智能问答</h1>
        <p>答案仅依据当前课程的可用资料生成，引用可展开查看真实原文。</p>
      </div>
      <button class="primary-button" data-test="new-conversation" type="button"
              :disabled="!selectedCourseId || creating || sending" @click="newConversation">
        {{ creating ? '正在创建…' : '新建会话' }}
      </button>
    </div>

    <div v-if="errorMessage" class="error-banner" role="alert">{{ errorMessage }}</div>
    <div v-if="feedbackNotice" class="success-banner" role="status">{{ feedbackNotice }}</div>
    <div v-if="loading" class="empty-state" role="status">正在加载课程与会话…</div>
    <div v-else-if="!courses.length" class="empty-state">
      <h2>暂无可提问课程</h2><p>教师创建课程后会显示在这里。</p>
    </div>
    <template v-else>
      <label class="form-field qa-course-select" for="qa-course">
        <span>当前课程</span>
        <select id="qa-course" v-model="selectedCourseId" :disabled="sending" @change="changeCourse">
          <option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }}</option>
        </select>
      </label>
      <div v-if="selectedCourse?.readyDocumentCount === 0" class="notice">
        当前课程尚无可用资料。可以先检查课程选择，或联系教师上传并成功建库后再提问。
      </div>

      <div class="qa-layout">
        <aside class="conversation-panel" aria-label="历史会话">
          <div class="conversation-panel-heading"><h2>历史会话</h2><span>{{ conversations.length }}</span></div>
          <div v-if="conversationLoading" class="conversation-empty">正在加载…</div>
          <button v-else-if="!conversations.length" class="conversation-empty conversation-empty-button"
                  type="button" @click="newConversation">还没有会话，点击开始提问</button>
          <button v-for="conversation in conversations" v-else :key="conversation.id" type="button"
                  class="conversation-item" :class="{ active: selectedConversationId === conversation.id }"
                  :disabled="sending" @click="openConversation(conversation.id)">
            <strong>{{ conversation.title }}</strong><small>{{ formatTime(conversation.lastQuestionAt) }}</small>
          </button>
        </aside>

        <div class="chat-panel">
          <div class="chat-heading">
            <div><h2>{{ currentConversation?.title || '新课程问答' }}</h2><p>{{ selectedCourse?.name }}</p></div>
            <span>非流式 · 有限上下文</span>
          </div>
          <div ref="messageList" class="message-list" aria-live="polite">
            <div v-if="messageLoading" class="empty-state" role="status">正在恢复历史消息…</div>
            <div v-else-if="!messages.length" class="empty-state">
              <h2>从课程资料开始提问</h2><p>例如：请解释本章节的核心概念，并指出依据。</p>
            </div>
            <article v-for="message in messages" v-else :key="message.id" class="qa-message"
                     :class="[`message-${message.role.toLowerCase()}`, { 'message-refusal': message.refusal }]">
              <span class="message-role">{{ message.role === 'USER' ? '你' : '课程助手' }}</span>
              <p class="message-content">{{ message.content }}</p>
              <div v-if="message.refusal" class="refusal-label">依据不足 · 未调用模型补写</div>
              <div v-if="message.citations.length" class="citation-list" aria-label="答案引用">
                <button v-for="citation in message.citations" :key="citation.chunkId" type="button"
                        class="citation-chip" :data-test="`citation-${citation.number}`" @click="selectedCitation = citation">
                  <span>[{{ citation.number }}]</span> {{ citation.documentName }} · {{ citation.location }}
                </button>
              </div>
              <div v-if="message.role === 'ASSISTANT'" class="message-footer">
                <small v-if="message.model" class="message-model">{{ message.model }}</small>
                <div class="feedback-actions" aria-label="评价回答">
                  <button type="button" class="feedback-button" :class="{ active: message.feedback?.rating === 'UP' }"
                          :aria-pressed="message.feedback?.rating === 'UP'" :aria-label="`回答有用 ${message.id}`"
                          :data-test="`feedback-up-${message.id}`" :disabled="feedbackPendingId !== null"
                          @click="rateUp(message)">{{ message.feedback?.rating === 'UP' ? '已评价有用' : '有用' }}</button>
                  <button type="button" class="feedback-button" :class="{ active: message.feedback?.rating === 'DOWN' }"
                          :aria-pressed="message.feedback?.rating === 'DOWN'" :aria-label="`回答需改进 ${message.id}`"
                          :data-test="`feedback-down-${message.id}`" :disabled="feedbackPendingId !== null"
                          @click="openDownFeedback(message)">{{ message.feedback?.rating === 'DOWN' ? '已评价需改进' : '需改进' }}</button>
                </div>
              </div>
            </article>
            <div v-if="sending" class="qa-pending" role="status">正在检索资料并生成可校验答案…</div>
          </div>

          <form class="question-form" data-test="question-form" @submit.prevent="sendQuestion">
            <label for="question-input" class="sr-only">课程问题</label>
            <textarea id="question-input" v-model="question" maxlength="4000" rows="3"
                      placeholder="输入当前课程的问题，Enter 发送，Shift+Enter 换行"
                      :disabled="sending" @keydown.enter.exact.prevent="handleEnter" />
            <div class="question-actions">
              <span>{{ question.length }} / 4000</span>
              <button class="primary-button" data-test="send-question" type="submit" :disabled="sending || !selectedCourseId">
                {{ sending ? '正在生成…' : '发送问题' }}
              </button>
            </div>
          </form>
        </div>
      </div>
    </template>

    <div v-if="feedbackTarget" class="feedback-backdrop" @click.self="feedbackTarget = null">
      <form class="feedback-dialog" data-test="down-feedback-form" role="dialog" aria-modal="true"
            aria-labelledby="feedback-dialog-title" @submit.prevent="submitDownFeedback" @keydown.esc="feedbackTarget = null">
        <div class="feedback-dialog-heading">
          <div><p class="eyebrow">答案评价</p><h2 id="feedback-dialog-title">这个回答哪里需要改进？</h2></div>
          <button class="secondary-button" type="button" aria-label="关闭反馈" @click="feedbackTarget = null">关闭</button>
        </div>
        <label class="form-field" for="down-reason"><span>主要原因</span>
          <select id="down-reason" v-model="feedbackReason" required autofocus>
            <option value="INACCURATE">回答不准确</option><option value="NOT_ANSWERED">未回答问题</option>
            <option value="CITATION_MISMATCH">引用不匹配</option><option value="OTHER">其他</option>
          </select>
        </label>
        <label class="form-field" for="down-comment"><span>补充说明（可选）</span>
          <textarea id="down-comment" v-model="feedbackComment" maxlength="1000" rows="4"
                    placeholder="例如：答案与引用原文的含义不一致" />
        </label>
        <div v-if="feedbackError" class="error-banner" role="alert">{{ feedbackError }}</div>
        <div class="question-actions">
          <span>{{ feedbackComment.length }} / 1000</span>
          <button class="primary-button" data-test="save-down-feedback" type="submit" :disabled="feedbackPendingId !== null">
            {{ feedbackPendingId ? '正在保存…' : '保存反馈' }}
          </button>
        </div>
      </form>
    </div>

    <div v-if="selectedCitation" class="citation-backdrop" @click.self="selectedCitation = null">
      <aside class="citation-drawer" role="dialog" aria-modal="true" aria-label="引用原文">
        <div class="citation-drawer-heading">
          <span class="citation-number">[{{ selectedCitation.number }}]</span>
          <button class="secondary-button" type="button" aria-label="关闭引用" @click="selectedCitation = null">关闭</button>
        </div>
        <h2>{{ selectedCitation.documentName }}</h2>
        <p class="citation-location">{{ selectedCitation.location }}</p>
        <p class="citation-excerpt">{{ selectedCitation.excerpt }}</p>
      </aside>
    </div>
  </section>
</template>
