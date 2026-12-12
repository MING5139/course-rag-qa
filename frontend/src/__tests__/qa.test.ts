import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import QaWorkspaceView from '../views/QaWorkspaceView.vue'
import { listAllCourses } from '../lib/courses'
import {
  askQuestion,
  createConversation,
  deleteConversation,
  listConversations,
  listMessages,
  submitFeedback,
} from '../lib/conversations'
import type { Course } from '../types/course'
import type { Conversation, ConversationMessage, QuestionResult } from '../types/conversation'

vi.mock('../lib/courses', () => ({ listCourses: vi.fn(), listAllCourses: vi.fn() }))
vi.mock('../lib/conversations', () => ({
  listConversations: vi.fn(),
  createConversation: vi.fn(),
  listMessages: vi.fn(),
  askQuestion: vi.fn(),
  submitFeedback: vi.fn(),
  deleteConversation: vi.fn(),
  listTeacherFeedback: vi.fn(),
}))
vi.mock('vue-router', () => ({
  useRoute: () => route,
  useRouter: () => ({ replace: replaceMock }),
}))

const route = reactive({ query: {} as Record<string, string> })
const replaceMock = vi.fn().mockResolvedValue(undefined)
const listAllCoursesMock = vi.mocked(listAllCourses)
const listConversationsMock = vi.mocked(listConversations)
const createConversationMock = vi.mocked(createConversation)
const listMessagesMock = vi.mocked(listMessages)
const askQuestionMock = vi.mocked(askQuestion)
const submitFeedbackMock = vi.mocked(submitFeedback)
const deleteConversationMock = vi.mocked(deleteConversation)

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
const olderConversation: Conversation = {
  id: 'conversation-2', courseId: 'course-1', title: '旧会话', lastQuestionAt: '2026-12-01T08:00:00Z',
  createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z',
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

async function mountQa(options: { attach?: boolean } = {}) {
  const wrapper = mount(QaWorkspaceView, options.attach ? { attachTo: document.body } : {})
  await flushPromises()
  return wrapper
}

describe('M4 traceable course question answering', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    route.query = {}
    listAllCoursesMock.mockResolvedValue({ items: courses, truncated: false })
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

  it('closes the citation drawer with Escape and manages focus', async () => {
    const wrapper = await mountQa({ attach: true })
    const chip = wrapper.get('[data-test="citation-1"]')
    ;(chip.element as HTMLElement).focus()

    await chip.trigger('click')
    await flushPromises()
    expect(wrapper.get('.citation-drawer').attributes('aria-modal')).toBe('true')
    expect(document.activeElement).toBe(wrapper.get('[aria-label="关闭引用"]').element)

    await wrapper.get('.citation-drawer').trigger('keydown.esc')
    await flushPromises()
    expect(wrapper.find('.citation-drawer').exists()).toBe(false)
    expect(document.activeElement).toBe(chip.element)

    await chip.trigger('click')
    await flushPromises()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await flushPromises()
    expect(wrapper.find('.citation-drawer').exists()).toBe(false)
    wrapper.unmount()
  })

  it('traps focus inside the feedback dialog and restores the trigger', async () => {
    const wrapper = await mountQa({ attach: true })
    const trigger = wrapper.get('[data-test="feedback-down-assistant-1"]')
    ;(trigger.element as HTMLElement).focus()

    await trigger.trigger('click')
    await flushPromises()
    const dialog = wrapper.get('[data-test="down-feedback-form"]')
    expect(document.activeElement).toBe(wrapper.get('#down-reason').element)

    const saveButton = wrapper.get('[data-test="save-down-feedback"]').element as HTMLElement
    saveButton.focus()
    await dialog.trigger('keydown.tab')
    expect(document.activeElement).toBe(wrapper.get('[aria-label="关闭反馈"]').element)

    await dialog.trigger('keydown.tab', { shiftKey: true })
    expect(document.activeElement).toBe(saveButton)

    await wrapper.get('[aria-label="关闭反馈"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="down-feedback-form"]').exists()).toBe(false)
    expect(document.activeElement).toBe(trigger.element)
    wrapper.unmount()
  })

  it('labels feedback buttons with a message ordinal instead of the message id', async () => {
    const wrapper = await mountQa()

    expect(wrapper.get('[data-test="feedback-up-assistant-1"]').attributes('aria-label')).toBe('第 2 条消息：回答有用')
    expect(wrapper.get('[data-test="feedback-down-assistant-1"]').attributes('aria-label')).toBe('第 2 条消息：回答需改进')
    expect(wrapper.get('[data-test="feedback-up-assistant-1"]').attributes('aria-label')).not.toContain('assistant-1')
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
    expect(replaceMock).toHaveBeenLastCalledWith({
      name: 'student-qa', query: { courseId: 'course-1', conversationId: 'conversation-1' },
    })
  })

  it('does not touch the router once the view is unmounted while a question is pending', async () => {
    listMessagesMock.mockResolvedValue([])
    let resolveAnswer!: (value: QuestionResult) => void
    askQuestionMock.mockImplementation(() => new Promise(resolve => { resolveAnswer = resolve }))
    const wrapper = await mountQa()
    await wrapper.get('#question-input').setValue('进程是什么？')
    await wrapper.get('[data-test="question-form"]').trigger('submit')
    expect(askQuestionMock).toHaveBeenCalledTimes(1)

    wrapper.unmount()
    resolveAnswer(questionResult())
    await flushPromises()

    expect(replaceMock).not.toHaveBeenCalled()
  })

  it('moves the conversation with the newest question to the top of the list', async () => {
    listConversationsMock.mockResolvedValue([conversation, olderConversation])
    askQuestionMock.mockResolvedValue(questionResult())
    const wrapper = await mountQa()
    const items = wrapper.findAll('.conversation-item')
    expect(items[0].text()).toContain('进程是什么')

    await items[1].trigger('click')
    await flushPromises()
    await wrapper.get('#question-input').setValue('再追问一次')
    await wrapper.get('[data-test="question-form"]').trigger('submit')
    await flushPromises()

    const reordered = wrapper.findAll('.conversation-item')
    expect(reordered).toHaveLength(2)
    expect(reordered[0].text()).toContain('旧会话')
    expect(reordered[1].text()).toContain('进程是什么')
  })

  it('shows the fixed refusal without fabricated citations', async () => {
    listMessagesMock.mockResolvedValue([
      message('USER', '资料外的问题'),
      message('ASSISTANT', '未在当前课程资料中找到足够依据，请调整问题或联系教师补充资料。', true),
    ])
    const wrapper = await mountQa()

    expect(wrapper.text()).toContain('依据不足 · 未生成答案')
    expect(wrapper.text()).not.toContain('未调用模型补写')
    expect(wrapper.text()).toContain('未在当前课程资料中找到足够依据')
    expect(wrapper.find('.citation-list').exists()).toBe(false)
  })

  it('renders the answer as plain text without interpreting Markdown', async () => {
    listMessagesMock.mockResolvedValue([
      message('USER', '什么是进程？'),
      message('ASSISTANT', '**进程**是程序的一次执行过程。'),
    ])
    const wrapper = await mountQa()

    const contents = wrapper.findAll('.message-content')
    expect(contents[1].text()).toContain('**进程**是程序的一次执行过程。')
    expect(wrapper.find('.message-content strong').exists()).toBe(false)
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

  it('hints when the course list is truncated by the pagination cap', async () => {
    listAllCoursesMock.mockResolvedValue({ items: courses, truncated: true })
    const wrapper = await mountQa()

    expect(wrapper.text()).toContain('当前仅加载前 2 门课程')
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

  it('skips the request when the feedback did not change and clears the toast on conversation change', async () => {
    listConversationsMock.mockResolvedValue([conversation, olderConversation])
    submitFeedbackMock.mockImplementation((_messageId, payload) => Promise.resolve({
      messageId: 'assistant-1', ...payload, createdAt: '2026-12-11T08:00:00Z', updatedAt: '2026-12-11T08:00:00Z',
    }))
    const wrapper = await mountQa()

    await wrapper.get('[data-test="feedback-up-assistant-1"]').trigger('click')
    await flushPromises()
    expect(submitFeedbackMock).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('已记录：这个回答对你有帮助。')

    await wrapper.get('[data-test="feedback-up-assistant-1"]').trigger('click')
    await flushPromises()
    expect(submitFeedbackMock).toHaveBeenCalledTimes(1)

    await wrapper.findAll('.conversation-item')[1].trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('已记录：这个回答对你有帮助。')
  })

  it('keeps the feedback dialog open while the save request is in flight', async () => {
    let resolveFeedback!: (value: never) => void
    submitFeedbackMock.mockImplementation(() => new Promise(resolve => { resolveFeedback = resolve as never }))
    const wrapper = await mountQa()

    await wrapper.get('[data-test="feedback-down-assistant-1"]').trigger('click')
    await wrapper.get('[data-test="down-feedback-form"]').trigger('submit')
    await flushPromises()

    await wrapper.get('[data-test="down-feedback-form"]').trigger('keydown.esc')
    await wrapper.get('.feedback-backdrop').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="down-feedback-form"]').exists()).toBe(true)
    expect(wrapper.get('[aria-label="关闭反馈"]').attributes('disabled')).toBeDefined()

    resolveFeedback({
      messageId: 'assistant-1', rating: 'DOWN', reason: 'INACCURATE', comment: null,
      createdAt: '2026-12-11T08:00:00Z', updatedAt: '2026-12-11T08:00:00Z',
    } as never)
    await flushPromises()
    expect(wrapper.find('[data-test="down-feedback-form"]').exists()).toBe(false)
  })

  it('deletes a conversation after confirmation and opens the remaining one', async () => {
    listConversationsMock.mockResolvedValue([conversation, olderConversation])
    deleteConversationMock.mockResolvedValue()
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const wrapper = await mountQa()

    await wrapper.get('[data-test="delete-conversation-conversation-1"]').trigger('click')
    await flushPromises()

    expect(deleteConversationMock).toHaveBeenCalledWith('conversation-1')
    expect(wrapper.findAll('.conversation-item')).toHaveLength(1)
    expect(wrapper.text()).toContain('会话已删除')
    expect(listMessagesMock).toHaveBeenLastCalledWith('conversation-2')
  })

  it('keeps the conversation and shows the backend message when deletion conflicts', async () => {
    deleteConversationMock.mockRejectedValue({
      isAxiosError: true,
      response: { status: 409, data: { code: 'CONVERSATION_BUSY', message: '会话正在回答中，请稍后再试' } },
    })
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const wrapper = await mountQa()

    await wrapper.get('[data-test="delete-conversation-conversation-1"]').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.conversation-item')).toHaveLength(1)
    expect(wrapper.get('[role="alert"]').text()).toContain('会话正在回答中，请稍后再试')
  })

  it('does not delete a conversation when the confirmation is cancelled', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(false)
    const wrapper = await mountQa()

    await wrapper.get('[data-test="delete-conversation-conversation-1"]').trigger('click')
    await flushPromises()

    expect(deleteConversationMock).not.toHaveBeenCalled()
    expect(wrapper.findAll('.conversation-item')).toHaveLength(1)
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
