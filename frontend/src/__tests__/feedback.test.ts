import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import TeacherFeedbackView from '../views/TeacherFeedbackView.vue'
import { listCourses } from '../lib/courses'
import { listTeacherFeedback } from '../lib/conversations'
import type { Course } from '../types/course'
import type { FeedbackRecord } from '../types/conversation'

vi.mock('../lib/courses', () => ({ listCourses: vi.fn() }))
vi.mock('../lib/conversations', () => ({ listTeacherFeedback: vi.fn() }))

const listCoursesMock = vi.mocked(listCourses)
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

describe('M5 teacher feedback records', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    listCoursesMock.mockResolvedValue({ items: [course], page: 0, size: 100, totalElements: 1, totalPages: 1 })
    listFeedbackMock.mockResolvedValue({ items: [feedback], page: 0, size: 20, totalElements: 1, totalPages: 1 })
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
