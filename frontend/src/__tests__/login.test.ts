import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import LoginView from '../views/LoginView.vue'
import api from '../lib/api'
import type { AuthResponse } from '../types/auth'

vi.mock('../lib/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../lib/api')>()
  return { ...actual, default: { post: vi.fn(), get: vi.fn() } }
})

vi.mock('vue-router', () => ({
  useRoute: () => route,
  useRouter: () => ({ replace: replaceMock }),
}))

const route = reactive({ query: {} as Record<string, string> })
const replaceMock = vi.fn().mockResolvedValue(undefined)
const postMock = vi.mocked(api.post)

const teacherResponse: AuthResponse = {
  token: 'teacher-token',
  tokenType: 'Bearer',
  expiresIn: 7200,
  user: { id: 'teacher-id', username: 'teacher', displayName: '林老师', role: 'TEACHER' },
}

async function login(redirect?: string): Promise<void> {
  route.query = redirect === undefined ? {} : { redirect }
  postMock.mockResolvedValue({ data: teacherResponse })
  const wrapper = mount(LoginView)
  await wrapper.get('#username').setValue('teacher')
  await wrapper.get('#password').setValue('secret-password')
  await wrapper.get('[data-test="login-form"]').trigger('submit')
  await flushPromises()
}

describe('login redirect handling', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    setActivePinia(createPinia())
  })

  it('keeps an internal redirect target', async () => {
    await login('/teacher/feedback')

    expect(replaceMock).toHaveBeenCalledWith('/teacher/feedback')
  })

  it.each([
    ['//evil.example', 'a protocol-relative URL'],
    ['https://evil.example/steal', 'an absolute URL'],
    ['teacher/courses', 'a relative path'],
  ])('rejects %s (%s) and falls back to the role home', async (redirect) => {
    await login(redirect)

    expect(replaceMock).toHaveBeenCalledWith('/teacher/courses')
  })

  it('falls back to the role home without a redirect parameter', async () => {
    await login()

    expect(replaceMock).toHaveBeenCalledWith('/teacher/courses')
  })
})
