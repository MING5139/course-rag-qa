import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import type { Pinia } from 'pinia'
import { createMemoryHistory } from 'vue-router'
import type { Router } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../App.vue'
import api, { TOKEN_STORAGE_KEY } from '../lib/api'
import { createAppRouter, setupRouterGuard } from '../router'
import type { AuthResponse } from '../types/auth'

vi.mock('../lib/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../lib/api')>()
  return {
    ...actual,
    default: { post: vi.fn(), get: vi.fn() },
  }
})

const postMock = vi.mocked(api.post)
const getMock = vi.mocked(api.get)

enableAutoUnmount(afterEach)

const teacherResponse: AuthResponse = {
  token: 'teacher-token',
  tokenType: 'Bearer',
  expiresIn: 7200,
  user: { id: 'teacher-id', username: 'teacher', displayName: '林老师', role: 'TEACHER' },
}

const studentResponse: AuthResponse = {
  token: 'student-token',
  tokenType: 'Bearer',
  expiresIn: 7200,
  user: { id: 'student-id', username: 'student', displayName: '陈同学', role: 'STUDENT' },
}

function httpError(status: number, code: string) {
  return {
    isAxiosError: true,
    response: { status, data: { status, code, message: code } },
  }
}

describe('M1 authentication flow', () => {
  let pinia: Pinia
  let router: Router

  beforeEach(() => {
    localStorage.clear()
    vi.resetAllMocks()
    getMock.mockImplementation((url: string) => {
      if (url === '/courses') {
        return Promise.resolve({ data: { items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 } })
      }
      return Promise.reject(new Error(`Unexpected GET ${url}`))
    })
    pinia = createPinia()
    setActivePinia(pinia)
    router = createAppRouter(createMemoryHistory())
    setupRouterGuard(router)
  })

  async function renderAt(path: string) {
    await router.push(path)
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [pinia, router] } })
    await flushPromises()
    return wrapper
  }

  async function login(response: AuthResponse) {
    postMock.mockResolvedValue({ data: response })
    const wrapper = await renderAt('/login')
    await wrapper.get('#username').setValue(response.user.username)
    await wrapper.get('#password').setValue('secret-password')
    await wrapper.get('[data-test="login-form"]').trigger('submit')
    await flushPromises()
    return wrapper
  }

  it('redirects an anonymous user from a protected page to login', async () => {
    const wrapper = await renderAt('/teacher/courses')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.redirect).toBe('/teacher/courses')
    expect(wrapper.text()).toContain('登录知课')
    expect(getMock).not.toHaveBeenCalled()
  })

  it('logs in a teacher and only shows teacher navigation', async () => {
    const wrapper = await login(teacherResponse)

    expect(postMock).toHaveBeenCalledWith('/auth/login', { username: 'teacher', password: 'secret-password' })
    expect(router.currentRoute.value.name).toBe('teacher-courses')
    expect(wrapper.text()).toContain('教师工作区')
    expect(wrapper.text()).toContain('林老师')
    expect(wrapper.text()).toContain('资料管理')
    expect(wrapper.text()).not.toContain('学生学习区')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('teacher-token')
  })

  it('keeps a student out of teacher routes and shows student navigation', async () => {
    const wrapper = await login(studentResponse)
    await router.push('/teacher/courses')
    await flushPromises()

    expect(router.currentRoute.value.name).toBe('student-courses')
    expect(wrapper.text()).toContain('学生学习区')
    expect(wrapper.text()).toContain('智能问答')
    expect(wrapper.text()).not.toContain('教师工作区')
    expect(wrapper.text()).not.toContain('新建课程')
    expect(wrapper.find('.danger-button').exists()).toBe(false)
  })

  it('restores the current user through auth/me after a refresh', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'saved-token')
    getMock.mockImplementation((url: string) => Promise.resolve({
      data: url === '/auth/me'
        ? studentResponse.user
        : { items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 },
    }))

    const wrapper = await renderAt('/student/courses')

    expect(getMock).toHaveBeenCalledWith('/auth/me')
    expect(router.currentRoute.value.name).toBe('student-courses')
    expect(wrapper.text()).toContain('陈同学')
  })

  it('clears an invalid saved token and returns to login', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'expired-token')
    getMock.mockRejectedValue(httpError(401, 'TOKEN_EXPIRED'))

    await renderAt('/teacher/courses')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.expired).toBe('1')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull()
  })

  it.each([
    ['network failure', { isAxiosError: true, message: 'Network Error' }],
    ['server failure', httpError(500, 'INTERNAL_ERROR')],
  ])('retains the token and offers retry after %s', async (_label, error) => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'saved-token')
    getMock.mockRejectedValue(error)

    const wrapper = await renderAt('/teacher/courses')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.unavailable).toBe('1')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('saved-token')
    expect(wrapper.text()).toContain('无法连接服务器')
    expect(wrapper.find('[data-test="retry-restore"]').exists()).toBe(true)
  })

  it('retries identity restoration without requiring credentials again', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'saved-token')
    getMock
      .mockRejectedValueOnce({ isAxiosError: true, message: 'Network Error' })
      .mockResolvedValueOnce({ data: teacherResponse.user })
      .mockResolvedValue({ data: { items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 } })
    const wrapper = await renderAt('/teacher/courses')

    await wrapper.get('[data-test="retry-restore"]').trigger('click')
    await flushPromises()

    expect(getMock).toHaveBeenCalledTimes(3)
    expect(getMock.mock.calls.filter(([url]) => url === '/auth/me')).toHaveLength(2)
    expect(router.currentRoute.value.name).toBe('teacher-courses')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('saved-token')
    expect(wrapper.text()).toContain('林老师')
  })

  it('shows a disabled-account notice while clearing the session', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'disabled-token')
    getMock.mockRejectedValue(httpError(403, 'ACCOUNT_DISABLED'))

    const wrapper = await renderAt('/student/courses')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.disabled).toBe('1')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull()
    expect(wrapper.text()).toContain('账号已被禁用')
  })

  it('links teachers to feedback records without disabled navigation placeholders', async () => {
    const wrapper = await login(teacherResponse)

    const feedbackLink = wrapper.get('a[href="/teacher/feedback"]')
    expect(feedbackLink.text()).toBe('反馈记录')
    expect(wrapper.find('.nav-disabled').exists()).toBe(false)
  })

  it('renders the teacher workspace landing page on /teacher', async () => {
    const wrapper = await login(teacherResponse)
    await router.push('/teacher')
    await flushPromises()

    expect(router.currentRoute.value.name).toBe('teacher-home')
    expect(wrapper.text()).toContain('欢迎使用知课')
    expect(wrapper.text()).toContain('进入课程管理')
  })

  it('renders the student workspace landing page on /student', async () => {
    const wrapper = await login(studentResponse)
    await router.push('/student')
    await flushPromises()

    expect(router.currentRoute.value.name).toBe('student-home')
    expect(wrapper.text()).toContain('欢迎使用知课')
    expect(wrapper.text()).toContain('浏览课程')
  })

  it('redirects an anonymous visitor of a role root to login', async () => {
    const wrapper = await renderAt('/student')

    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.redirect).toBe('/student')
    expect(wrapper.text()).toContain('登录知课')
  })

  it('logs out and removes the saved token', async () => {
    const wrapper = await login(teacherResponse)

    await wrapper.get('button[aria-label="退出登录"]').trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.name).toBe('login')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull()
  })

  it('shows a readable error when login fails', async () => {
    postMock.mockRejectedValue(new Error('network unavailable'))
    const wrapper = await renderAt('/login')
    await wrapper.get('#username').setValue('teacher')
    await wrapper.get('#password').setValue('wrong-password')

    await wrapper.get('[data-test="login-form"]').trigger('submit')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain('登录失败')
    expect(router.currentRoute.value.name).toBe('login')
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull()
  })
})
