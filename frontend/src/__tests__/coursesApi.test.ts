import type { AxiosAdapter, InternalAxiosRequestConfig } from 'axios'
import { afterEach, describe, expect, it } from 'vitest'
import api from '../lib/api'
import { uploadDocument } from '../lib/courses'

const originalAdapter = api.defaults.adapter

afterEach(() => {
  api.defaults.adapter = originalAdapter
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
