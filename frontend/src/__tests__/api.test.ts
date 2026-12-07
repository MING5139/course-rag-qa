import { AxiosError } from 'axios'
import type { AxiosAdapter, InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import api, { setUnauthorizedHandler, TOKEN_STORAGE_KEY } from '../lib/api'

const originalAdapter = api.defaults.adapter

function unauthorizedAdapter(config: InternalAxiosRequestConfig): Promise<never> {
  return Promise.reject(new AxiosError(
    'Unauthorized',
    AxiosError.ERR_BAD_REQUEST,
    config,
    undefined,
    {
      status: 401,
      statusText: 'Unauthorized',
      headers: {},
      config,
      data: { code: 'TOKEN_EXPIRED', message: '登录状态已过期' },
    },
  ))
}

describe('API authentication interceptor', () => {
  beforeEach(() => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'saved-token')
    api.defaults.adapter = unauthorizedAdapter as AxiosAdapter
  })

  afterEach(() => {
    api.defaults.adapter = originalAdapter
    setUnauthorizedHandler(() => {})
    localStorage.clear()
  })

  it('does not globally intercept a failed login response', async () => {
    const handler = vi.fn()
    setUnauthorizedHandler(handler)

    await expect(api.post('/auth/login', { username: 'teacher', password: 'wrong' })).rejects.toThrow()

    expect(handler).not.toHaveBeenCalled()
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('saved-token')
  })

  it('clears the token and notifies the app for protected API 401 responses', async () => {
    const handler = vi.fn()
    setUnauthorizedHandler(handler)

    await expect(api.get('/auth/me')).rejects.toThrow()

    expect(handler).toHaveBeenCalledOnce()
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull()
  })
})
