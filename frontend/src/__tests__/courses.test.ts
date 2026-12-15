import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import CourseManagementView from '../views/CourseManagementView.vue'
import CourseDocumentsView from '../views/CourseDocumentsView.vue'
import {
  createCourse,
  deleteCourse,
  deleteDocument,
  listCourses,
  listDocuments,
  reparseDocument,
  uploadDocument,
} from '../lib/courses'
import { useAuthStore } from '../stores/auth'
import type { Course, CourseDocument } from '../types/course'

vi.mock('../lib/courses', () => ({
  listCourses: vi.fn(),
  createCourse: vi.fn(),
  updateCourse: vi.fn(),
  deleteCourse: vi.fn(),
  listDocuments: vi.fn(),
  uploadDocument: vi.fn(),
  reparseDocument: vi.fn(),
  deleteDocument: vi.fn(),
}))

const route = reactive({ params: { courseId: 'course-1' }, query: { name: '操作系统' } })

vi.mock('vue-router', () => ({
  useRoute: () => route,
  RouterLink: { template: '<a><slot /></a>' },
}))

const listCoursesMock = vi.mocked(listCourses)
const createCourseMock = vi.mocked(createCourse)
const deleteCourseMock = vi.mocked(deleteCourse)
const listDocumentsMock = vi.mocked(listDocuments)
const uploadDocumentMock = vi.mocked(uploadDocument)
const reparseDocumentMock = vi.mocked(reparseDocument)
const deleteDocumentMock = vi.mocked(deleteDocument)

const course: Course = {
  id: 'course-1',
  name: '操作系统',
  description: '进程、线程与内存管理',
  teacherId: 'teacher-id',
  documentCount: 1,
  readyDocumentCount: 1,
  createdAt: '2026-12-01T08:00:00Z',
  updatedAt: '2026-12-07T08:00:00Z',
}

function document(status: CourseDocument['status']): CourseDocument {
  return {
    id: 'document-1',
    courseId: 'course-1',
    originalName: '第一章.pdf',
    sizeBytes: 2048,
    status,
    failureReason: status === 'FAILED' ? 'RAG 服务响应超时' : null,
    retryCount: 0,
    chunkCount: status === 'READY' ? 12 : null,
    createdAt: '2026-12-07T08:00:00Z',
    updatedAt: '2026-12-07T08:00:00Z',
  }
}

function coursePage(items = [course]) {
  return { items, page: 0, size: 10, totalElements: items.length, totalPages: 1 }
}

describe('M2 course workflows and M3 document indexing', () => {
  let pinia: Pinia

  beforeEach(() => {
    vi.clearAllMocks()
    route.params.courseId = 'course-1'
    route.query.name = '操作系统'
    pinia = createPinia()
    setActivePinia(pinia)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  async function mountCourses(role: 'TEACHER' | 'STUDENT') {
    const auth = useAuthStore()
    auth.$patch({
      token: `${role.toLowerCase()}-token`,
      user: {
        id: role === 'TEACHER' ? 'teacher-id' : 'student-id',
        username: role.toLowerCase(),
        displayName: role === 'TEACHER' ? '林老师' : '陈同学',
        role,
      },
    })
    const wrapper = mount(CourseManagementView, {
      global: { plugins: [pinia], stubs: { RouterLink: { template: '<a><slot /></a>' } } },
    })
    await flushPromises()
    return wrapper
  }

  function mountDocuments() {
    return mount(CourseDocumentsView, {
      global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } },
    })
  }

  async function chooseFile(wrapper: ReturnType<typeof mount>, file: File) {
    const input = wrapper.get('[data-test="document-file"]')
    Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
    await input.trigger('change')
  }

  it('lists courses and creates a teacher course through the real form', async () => {
    listCoursesMock.mockResolvedValue(coursePage())
    createCourseMock.mockResolvedValue(course)
    const wrapper = await mountCourses('TEACHER')

    expect(wrapper.text()).toContain('操作系统')
    await wrapper.get('[data-test="create-course"]').trigger('click')
    await wrapper.get('#course-name').setValue(' 数据结构 ')
    await wrapper.get('#course-description').setValue(' 线性表与树 ')
    await wrapper.get('[data-test="course-editor"]').trigger('submit')
    await flushPromises()

    expect(createCourseMock).toHaveBeenCalledWith({ name: '数据结构', description: '线性表与树' })
    expect(wrapper.text()).toContain('课程已创建')
  })

  it('shows students a read-only course list without management actions', async () => {
    listCoursesMock.mockResolvedValue(coursePage())
    const wrapper = await mountCourses('STUDENT')

    expect(wrapper.get('h1').text()).toBe('课程列表')
    expect(wrapper.find('[data-test="create-course"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('只读浏览')
    expect(wrapper.text()).not.toContain('删除课程')
  })

  it('confirms and submits course deletion', async () => {
    listCoursesMock.mockResolvedValue(coursePage())
    deleteCourseMock.mockResolvedValue()
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const wrapper = await mountCourses('TEACHER')

    await wrapper.get('.danger-button').trigger('click')
    await flushPromises()

    expect(deleteCourseMock).toHaveBeenCalledWith('course-1')
    expect(wrapper.text()).toContain('课程已删除')
  })

  it('uploads a real file and polls until processing becomes ready', async () => {
    vi.useFakeTimers()
    listDocumentsMock
      .mockResolvedValueOnce([document('PENDING')])
      .mockResolvedValueOnce([document('PENDING')])
      .mockResolvedValue([document('READY')])
    uploadDocumentMock.mockResolvedValue(document('PENDING'))
    const wrapper = mountDocuments()
    await flushPromises()
    const file = new File(['%PDF-1.7'], '第一章.pdf', { type: 'application/pdf' })
    await chooseFile(wrapper, file)

    await wrapper.get('.upload-panel').trigger('submit')
    await flushPromises()
    expect(uploadDocumentMock).toHaveBeenCalledWith('course-1', file)
    expect(wrapper.text()).toContain('资料已上传')

    await vi.advanceTimersByTimeAsync(2000)
    await flushPromises()
    expect(wrapper.text()).toContain('可用')
    expect(wrapper.text()).toContain('知识片段：12')
    expect(wrapper.text()).toContain('真实解析')
    expect(wrapper.text()).not.toContain('契约假实现')
    wrapper.unmount()
  })

  it('accepts legacy office files and sends them to the upload API', async () => {
    listDocumentsMock.mockResolvedValue([])
    uploadDocumentMock.mockResolvedValue(document('PENDING'))
    const wrapper = mountDocuments()
    await flushPromises()
    const file = new File(['legacy'], '第一章.ppt', { type: 'application/vnd.ms-powerpoint' })
    await chooseFile(wrapper, file)

    await wrapper.get('.upload-panel').trigger('submit')
    await flushPromises()

    expect(uploadDocumentMock).toHaveBeenCalledWith('course-1', file)
    wrapper.unmount()
  })

  it('rejects an invalid client-side file without calling upload API', async () => {
    listDocumentsMock.mockResolvedValue([])
    const wrapper = mountDocuments()
    await flushPromises()
    await chooseFile(wrapper, new File(['plain text'], 'notes.txt', { type: 'text/plain' }))

    await wrapper.get('.upload-panel').trigger('submit')

    expect(uploadDocumentMock).not.toHaveBeenCalled()
    expect(wrapper.get('[role="alert"]').text()).toContain('仅支持')
    wrapper.unmount()
  })

  it('shows failure reason and retries a failed document', async () => {
    listDocumentsMock.mockResolvedValue([document('FAILED')])
    reparseDocumentMock.mockResolvedValue(document('PENDING'))
    const wrapper = mountDocuments()
    await flushPromises()

    expect(wrapper.text()).toContain('失败原因：RAG 服务响应超时')
    await wrapper.get('.document-actions .secondary-button').trigger('click')
    await flushPromises()

    expect(reparseDocumentMock).toHaveBeenCalledWith('document-1')
    expect(wrapper.text()).toContain('已重新提交')
    wrapper.unmount()
  })

  it('confirms deletion of the document and its index', async () => {
    listDocumentsMock.mockResolvedValue([document('READY')])
    deleteDocumentMock.mockResolvedValue()
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const wrapper = mountDocuments()
    await flushPromises()

    await wrapper.get('.danger-button').trigger('click')
    await flushPromises()

    expect(deleteDocumentMock).toHaveBeenCalledWith('document-1')
    expect(wrapper.text()).toContain('资料及其索引已删除')
    wrapper.unmount()
  })

  it('refetches documents when the course changes on the same route', async () => {
    listDocumentsMock.mockImplementation(courseId => Promise.resolve([
      { ...document('READY'), id: `document-${courseId}`, courseId },
    ]))
    const wrapper = mountDocuments()
    await flushPromises()
    expect(listDocumentsMock).toHaveBeenLastCalledWith('course-1')
    expect(wrapper.text()).toContain('操作系统')

    route.params.courseId = 'course-2'
    route.query.name = '数据结构'
    await flushPromises()

    expect(listDocumentsMock).toHaveBeenCalledTimes(2)
    expect(listDocumentsMock).toHaveBeenLastCalledWith('course-2')
    expect(wrapper.text()).toContain('数据结构')
    wrapper.unmount()
  })

  it('skips overlapping background polls while one is still in flight', async () => {
    vi.useFakeTimers()
    let resolvePoll!: (value: CourseDocument[]) => void
    listDocumentsMock
      .mockResolvedValueOnce([document('PENDING')])
      .mockImplementationOnce(() => new Promise(resolve => { resolvePoll = resolve }))
      .mockResolvedValue([{ ...document('READY'), id: 'document-course-2', courseId: 'course-2' }])
    const wrapper = mountDocuments()
    await flushPromises()

    await vi.advanceTimersByTimeAsync(2000)
    expect(listDocumentsMock).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(2000)
    expect(listDocumentsMock).toHaveBeenCalledTimes(2)

    route.params.courseId = 'course-2'
    await flushPromises()
    expect(listDocumentsMock).toHaveBeenCalledTimes(3)
    expect(listDocumentsMock).toHaveBeenLastCalledWith('course-2')

    resolvePoll([document('PENDING')])
    await flushPromises()
    expect(wrapper.text()).toContain('知识片段：12')
    wrapper.unmount()
  })

  it('ignores a stale document response after the course has changed', async () => {
    let resolveFirst!: (value: CourseDocument[]) => void
    listDocumentsMock
      .mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve }))
      .mockResolvedValue([{ ...document('READY'), id: 'document-course-2', courseId: 'course-2' }])
    const wrapper = mountDocuments()

    route.params.courseId = 'course-2'
    await flushPromises()
    resolveFirst([document('FAILED')])
    await flushPromises()

    expect(wrapper.text()).not.toContain('失败原因')
    expect(listDocumentsMock).toHaveBeenLastCalledWith('course-2')
    wrapper.unmount()
  })
})
