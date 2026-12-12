import { AxiosError } from 'axios'
import type { AxiosAdapter, InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import api, { setUnauthorizedHandler, TOKEN_STORAGE_KEY } from '../lib/api'
import { COURSE_PAGE_SIZE, MAX_COURSE_PAGES, listAllCourses, uploadDocument } from '../lib/courses'
import type { Course } from '../types/course'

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

function course(id: string): Course {
  return {
    id, name: `课程 ${id}`, description: '', teacherId: 'teacher-id', documentCount: 0,
    readyDocumentCount: 0, createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z',
  }
}

function pagedAdapter(
  build: (page: number) => { itemCount: number, totalElements: number },
  requestedPages: number[],
): AxiosAdapter {
  return (async (config: InternalAxiosRequestConfig) => {
    const params = config.params as { page: number, size: number }
    requestedPages.push(params.page)
    const { itemCount, totalElements } = build(params.page)
    return {
      data: {
        items: Array.from({ length: itemCount }, (_, index) => course(`p${params.page}-${index}`)),
        page: params.page,
        size: params.size,
        totalElements,
        totalPages: Math.ceil(totalElements / params.size),
      },
      status: 200, statusText: 'OK', headers: {}, config,
    }
  }) as AxiosAdapter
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

describe('course catalog pagination', () => {
  afterEach(() => {
    api.defaults.adapter = originalAdapter
  })

  it('loads every page until all courses are collected', async () => {
    const requestedPages: number[] = []
    api.defaults.adapter = pagedAdapter(
      page => ({ itemCount: page < 2 ? COURSE_PAGE_SIZE : 50, totalElements: 250 }),
      requestedPages,
    )

    const catalog = await listAllCourses()

    expect(catalog.truncated).toBe(false)
    expect(catalog.items).toHaveLength(250)
    expect(requestedPages).toEqual([0, 1, 2])
  })

  it('stops on a short page even when the reported total is larger', async () => {
    const requestedPages: number[] = []
    api.defaults.adapter = pagedAdapter(() => ({ itemCount: 3, totalElements: 500 }), requestedPages)

    const catalog = await listAllCourses()

    expect(catalog.truncated).toBe(false)
    expect(catalog.items).toHaveLength(3)
    expect(requestedPages).toEqual([0])
  })

  it('reports truncation after reaching the hard page cap', async () => {
    const requestedPages: number[] = []
    api.defaults.adapter = pagedAdapter(() => ({ itemCount: COURSE_PAGE_SIZE, totalElements: 5000 }), requestedPages)

    const catalog = await listAllCourses()

    expect(catalog.truncated).toBe(true)
    expect(catalog.items).toHaveLength(MAX_COURSE_PAGES * COURSE_PAGE_SIZE)
    expect(requestedPages).toHaveLength(MAX_COURSE_PAGES)
  })
})

describe('document upload request', () => {
  it('disables the short global timeout for large uploads', async () => {
    let timeout: number | undefined
    api.defaults.adapter = (async (config: InternalAxiosRequestConfig) => {
      timeout = config.timeout
      return {
        data: {
          id: 'document-1', originalName: 'slides.pptx', fileType: 'pptx', sizeBytes: 4,
          contentHash: 'hash', status: 'PENDING', stage: 'PARSING', retryCount: 0,
          submittedAt: '2026-12-09T00:00:00Z', updatedAt: '2026-12-09T00:00:00Z',
          readyAt: null, failureCode: null, failureMessage: null, vectorDimension: null,
          chunkCount: null, embeddingModel: null,
        },
        status: 202, statusText: 'Accepted', headers: {}, config,
      }
    }) as AxiosAdapter

    const document = await uploadDocument('course-1', new File(['test'], 'slides.pptx'))

    expect(timeout).toBe(0)
    expect(document.id).toBe('document-1')
  })
})
