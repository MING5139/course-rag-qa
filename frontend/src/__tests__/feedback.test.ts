import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import TeacherFeedbackView from '../views/TeacherFeedbackView.vue'
import { listAllCourses } from '../lib/courses'
import { listTeacherFeedback } from '../lib/conversations'
import type { Course, PageResponse } from '../types/course'
import type { FeedbackRecord } from '../types/conversation'

vi.mock('../lib/courses', () => ({ listCourses: vi.fn(), listAllCourses: vi.fn() }))
vi.mock('../lib/conversations', () => ({ listTeacherFeedback: vi.fn() }))

const listAllCoursesMock = vi.mocked(listAllCourses)
const listFeedbackMock = vi.mocked(listTeacherFeedback)
const course: Course = {
  id: 'course-1', name: '操作系统', description: '', teacherId: 'teacher-id', documentCount: 1,
  readyDocumentCount: 1, createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z',
}
const feedback: FeedbackRecord = {
  id: 'feedback-1', messageId: 'message-1', conversationId: 'conversation-1', conversationTitle: '进程是什么',
  question: '进程和线程有什么区别？', answer: '进程是程序的一次执行过程。[1]', courseId: 'course-1', courseName: '操作系统', studentName: '学生甲',
  rating: 'DOWN', reason: 'CITATION_MISMATCH', comment: '引用没有支持结论',
  createdAt: '2026-12-11T08:00:00Z', updatedAt: '2026-12-11T08:00:00Z',
}

function feedbackPage(items: FeedbackRecord[]): PageResponse<FeedbackRecord> {
  return { items, page: 0, size: 20, totalElements: items.length, totalPages: 1 }
}

describe('M5 teacher feedback records', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    listAllCoursesMock.mockResolvedValue({ items: [course], truncated: false })
    listFeedbackMock.mockResolvedValue(feedbackPage([feedback]))
  })

  it('loads real feedback details and applies course and rating filters', async () => {
    const wrapper = mount(TeacherFeedbackView)
    await flushPromises()

    expect(wrapper.text()).toContain('进程是什么')
    expect(wrapper.get('tbody td strong').text()).toBe('进程和线程有什么区别？')
    expect(wrapper.text()).toContain('引用没有支持结论')
    await wrapper.get('details summary').trigger('click')
    expect(wrapper.text()).toContain('进程是程序的一次执行过程。[1]')

    await wrapper.get('#feedback-course').setValue('course-1')
    await wrapper.get('#feedback-rating').setValue('DOWN')
    await flushPromises()
    expect(listFeedbackMock).toHaveBeenLastCalledWith({ courseId: 'course-1', rating: 'DOWN', page: 0, size: 20 })
  })

  it('marks the filter area as a group and labels table headers as columns', async () => {
    const wrapper = mount(TeacherFeedbackView)
    await flushPromises()

    expect(wrapper.get('.feedback-filters').attributes('role')).toBe('group')
    expect(wrapper.get('.feedback-filters').attributes('aria-label')).toBe('反馈筛选')
    const headers = wrapper.findAll('thead th')
    expect(headers).toHaveLength(5)
    expect(headers.every(header => header.attributes('scope') === 'col')).toBe(true)
  })

  it('ignores a slow earlier response when a newer filter request finishes first', async () => {
    let resolveFirst!: (value: PageResponse<FeedbackRecord>) => void
    listFeedbackMock
      .mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve }))
      .mockResolvedValueOnce(feedbackPage([{ ...feedback, id: 'feedback-2', question: '新的筛选结果' }]))
    const wrapper = mount(TeacherFeedbackView)
    await flushPromises()

    await wrapper.get('#feedback-rating').setValue('DOWN')
    await flushPromises()
    expect(wrapper.text()).toContain('新的筛选结果')

    resolveFirst(feedbackPage([{ ...feedback, question: '过期的筛选结果' }]))
    await flushPromises()

    expect(wrapper.text()).toContain('新的筛选结果')
    expect(wrapper.text()).not.toContain('过期的筛选结果')
  })

  it('hints when the course filter list is truncated by the pagination cap', async () => {
    listAllCoursesMock.mockResolvedValue({ items: [course], truncated: true })
    const wrapper = mount(TeacherFeedbackView)
    await flushPromises()

    expect(wrapper.text()).toContain('仅加载前 1 门课程')
  })

  it('shows an empty state and retries after a failed request', async () => {
    listFeedbackMock.mockResolvedValueOnce({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })
    const wrapper = mount(TeacherFeedbackView)
    await flushPromises()
    expect(wrapper.text()).toContain('暂无匹配反馈')

    listFeedbackMock.mockRejectedValueOnce({ isAxiosError: true, response: { status: 500, data: { message: '服务异常' } } })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('服务异常')
    expect(wrapper.get('[role="alert"]').text()).toContain('重试')
  })

  it('requests the next page without changing filters', async () => {
    listFeedbackMock.mockResolvedValue({ items: [feedback], page: 0, size: 20, totalElements: 40, totalPages: 2 })
    const wrapper = mount(TeacherFeedbackView)
    await flushPromises()

    const buttons = wrapper.findAll('.pagination button')
    await buttons[1].trigger('click')
    await flushPromises()
    expect(listFeedbackMock).toHaveBeenLastCalledWith({ courseId: undefined, rating: undefined, page: 1, size: 20 })
  })
})
