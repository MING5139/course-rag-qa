import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import QaWorkspaceView from '../views/QaWorkspaceView.vue'
import { listCourses } from '../lib/courses'
import { askQuestion, createConversation, listConversations, listMessages, submitFeedback } from '../lib/conversations'
import type { Course } from '../types/course'
import type { Conversation, ConversationMessage, QuestionResult } from '../types/conversation'

vi.mock('../lib/courses', () => ({ listCourses: vi.fn() }))
vi.mock('../lib/conversations', () => ({
  listConversations: vi.fn(),
  createConversation: vi.fn(),
  listMessages: vi.fn(),
  askQuestion: vi.fn(),
  submitFeedback: vi.fn(),
  listTeacherFeedback: vi.fn(),
}))
vi.mock('vue-router', () => ({
  useRoute: () => route,
  useRouter: () => ({ replace: replaceMock }),
}))

const route = reactive({ query: {} as Record<string, string> })
const replaceMock = vi.fn().mockResolvedValue(undefined)
const listCoursesMock = vi.mocked(listCourses)
const listConversationsMock = vi.mocked(listConversations)
const createConversationMock = vi.mocked(createConversation)
const listMessagesMock = vi.mocked(listMessages)
const askQuestionMock = vi.mocked(askQuestion)
const submitFeedbackMock = vi.mocked(submitFeedback)

const courses: Course[] = [
  {
    id: 'course-1', name: '操作系统', description: '', teacherId: 'teacher-id',
    documentCount: 1, readyDocumentCount: 1, createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z',
  },
  {
    id: 'course-2', name: '数据结构', description: '', teacherId: 'teacher-id',
    documentCount: 0, readyDocumentCount: 0, createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z',
  },
]
const conversation: Conversation = {
  id: 'conversation-1', courseId: 'course-1', title: '进程是什么', lastQuestionAt: '2026-12-10T08:00:00Z',
  createdAt: '2026-12-10T08:00:00Z', updatedAt: '2026-12-10T08:00:00Z',
}

function message(role: 'USER' | 'ASSISTANT', content: string, refusal = false): ConversationMessage {
  return {
    id: `${role.toLowerCase()}-1`, conversationId: 'conversation-1', role, content,
    citations: role === 'ASSISTANT' && !refusal ? [{
      number: 1, chunkId: 'chunk-1', documentId: 'document-1', documentName: '第一章.pdf',
      location: '第 3 页', excerpt: '进程是程序的一次执行过程。',
    }] : [],
    model: role === 'ASSISTANT' && !refusal ? 'glm-5.4' : null, refusal, createdAt: '2026-12-10T08:00:00Z', feedback: null,
  }
}

function questionResult(content = '进程是程序的一次执行过程。[1]'): QuestionResult {
  return { userMessage: message('USER', '进程是什么？'), assistantMessage: message('ASSISTANT', content) }
}

async function mountQa() {
  const wrapper = mount(QaWorkspaceView)
  await flushPromises()
  return wrapper
}

describe('M4 traceable course question answering', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    route.query = {}
    listCoursesMock.mockResolvedValue({ items: courses, page: 0, size: 100, totalElements: 2, totalPages: 1 })
    listConversationsMock.mockResolvedValue([conversation])
    listMessagesMock.mockResolvedValue([message('USER', '进程是什么？'), message('ASSISTANT', '进程是程序的一次执行过程。[1]')])
  })

  afterEach(() => vi.restoreAllMocks())

  it('restores history and opens a real citation excerpt drawer', async () => {
    const wrapper = await mountQa()

    expect(listConversationsMock).toHaveBeenCalledWith('course-1')
    expect(listMessagesMock).toHaveBeenCalledWith('conversation-1')
    expect(wrapper.text()).toContain('进程是程序的一次执行过程。[1]')
    await wrapper.get('[data-test="citation-1"]').trigger('click')
    expect(wrapper.get('[role="dialog"]').text()).toContain('第一章.pdf')
    expect(wrapper.get('[role="dialog"]').text()).toContain('第 3 页')
    expect(wrapper.get('.citation-excerpt').text()).toBe('进程是程序的一次执行过程。')
    await wrapper.get('[aria-label="关闭引用"]').trigger('click')
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false)
  })

  it('creates a conversation on the first Enter question and preserves Shift+Enter newlines', async () => {
    listConversationsMock.mockResolvedValue([])
    createConversationMock.mockResolvedValue(conversation)
    askQuestionMock.mockResolvedValue(questionResult())
    const wrapper = await mountQa()
    const textarea = wrapper.get('#question-input')
    await textarea.setValue('进程是什么？')

    await textarea.trigger('keydown', { key: 'Enter', shiftKey: true })
    expect(askQuestionMock).not.toHaveBeenCalled()
    await textarea.trigger('keydown', { key: 'Enter' })
    await flushPromises()

    expect(createConversationMock).toHaveBeenCalledWith('course-1')
    expect(askQuestionMock).toHaveBeenCalledWith('conversation-1', '进程是什么？')
    expect(wrapper.text()).toContain('课程助手')
    expect((textarea.element as HTMLTextAreaElement).value).toBe('')
  })

  it('shows the fixed refusal without fabricated citations', async () => {
    listMessagesMock.mockResolvedValue([
      message('USER', '资料外的问题'),
      message('ASSISTANT', '未在当前课程资料中找到足够依据，请调整问题或联系教师补充资料。', true),
    ])
    const wrapper = await mountQa()

    expect(wrapper.text()).toContain('依据不足')
    expect(wrapper.text()).toContain('未在当前课程资料中找到足够依据')
    expect(wrapper.find('.citation-list').exists()).toBe(false)
  })

  it('clears previous messages when switching courses and shows the no-ready-document hint', async () => {
    listConversationsMock.mockImplementation(courseId => Promise.resolve(courseId === 'course-1' ? [conversation] : []))
    const wrapper = await mountQa()
    expect(wrapper.text()).toContain('进程是程序的一次执行过程。[1]')

    await wrapper.get('#qa-course').setValue('course-2')
    await flushPromises()

    expect(listConversationsMock).toHaveBeenLastCalledWith('course-2')
    expect(wrapper.text()).not.toContain('进程是程序的一次执行过程。[1]')
    expect(wrapper.text()).toContain('当前课程尚无可用资料')
  })

  it('restores and updates useful and improvement feedback', async () => {
    submitFeedbackMock.mockImplementation((_messageId, payload) => Promise.resolve({
      messageId: 'assistant-1', ...payload, createdAt: '2026-12-11T08:00:00Z', updatedAt: '2026-12-11T08:00:00Z',
    }))
    const wrapper = await mountQa()

    await wrapper.get('[data-test="feedback-up-assistant-1"]').trigger('click')
    await flushPromises()
    expect(submitFeedbackMock).toHaveBeenCalledWith('assistant-1', { rating: 'UP', reason: null, comment: null })
    expect(wrapper.get('[data-test="feedback-up-assistant-1"]').attributes('aria-pressed')).toBe('true')

    await wrapper.get('[data-test="feedback-down-assistant-1"]').trigger('click')
    await wrapper.get('#down-reason').setValue('CITATION_MISMATCH')
    await wrapper.get('#down-comment').setValue('引用没有支持结论')
    await wrapper.get('[data-test="down-feedback-form"]').trigger('submit')
    await flushPromises()

    expect(submitFeedbackMock).toHaveBeenLastCalledWith('assistant-1', {
      rating: 'DOWN', reason: 'CITATION_MISMATCH', comment: '引用没有支持结论',
    })
    expect(wrapper.find('[data-test="down-feedback-form"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="feedback-down-assistant-1"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.text()).toContain('已保存改进建议')
  })

  it('restores existing improvement feedback from message history', async () => {
    const answer = message('ASSISTANT', '需要改进的回答')
    answer.feedback = {
      messageId: answer.id, rating: 'DOWN', reason: 'NOT_ANSWERED', comment: '没有回答重点',
      createdAt: '2026-12-11T08:00:00Z', updatedAt: '2026-12-11T08:00:00Z',
    }
    listMessagesMock.mockResolvedValue([answer])
    const wrapper = await mountQa()

    expect(wrapper.get('[data-test="feedback-down-assistant-1"]').attributes('aria-pressed')).toBe('true')
    await wrapper.get('[data-test="feedback-down-assistant-1"]').trigger('click')
    expect((wrapper.get('#down-reason').element as HTMLSelectElement).value).toBe('NOT_ANSWERED')
    expect((wrapper.get('#down-comment').element as HTMLTextAreaElement).value).toBe('没有回答重点')
  })

  it('prevents duplicate submissions and retains the question after an upstream failure', async () => {
    listMessagesMock.mockResolvedValue([])
    let resolveAnswer!: (value: QuestionResult) => void
    askQuestionMock.mockImplementation(() => new Promise(resolve => { resolveAnswer = resolve }))
    const wrapper = await mountQa()
    await wrapper.get('#question-input').setValue('什么是虚拟内存？')

    await wrapper.get('[data-test="question-form"]').trigger('submit')
    await wrapper.get('[data-test="question-form"]').trigger('submit')
    expect(askQuestionMock).toHaveBeenCalledTimes(1)
    resolveAnswer(questionResult())
    await flushPromises()

    askQuestionMock.mockRejectedValue({ isAxiosError: true, response: { status: 502, data: { code: 'RAG_UPSTREAM_ERROR', message: 'RAG 服务暂时无法完成处理，请稍后重试' } } })
    await wrapper.get('#question-input').setValue('失败时保留这个问题')
    await wrapper.get('[data-test="question-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('RAG 服务暂时无法完成处理')
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toBe('失败时保留这个问题')
  })
})
