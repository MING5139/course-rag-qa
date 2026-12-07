import axios from 'axios'
import type { ApiErrorBody } from '../types/auth'

export const TOKEN_STORAGE_KEY = 'course-rag-qa.access-token'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 10_000,
  headers: { Accept: 'application/json' },
})

let unauthorizedHandler: (() => void) | undefined

api.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_STORAGE_KEY)
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

api.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (axios.isAxiosError(error) && error.response?.status === 401) {
      const requestUrl = error.config?.url ?? ''
      const isLoginRequest = /(^|\/)auth\/login(?:[?#]|$)/.test(requestUrl)
      if (!isLoginRequest) {
        localStorage.removeItem(TOKEN_STORAGE_KEY)
        unauthorizedHandler?.()
      }
    }
    return Promise.reject(error)
  },
)

export function setUnauthorizedHandler(handler: () => void): void {
  unauthorizedHandler = handler
}

export function apiErrorMessage(error: unknown, fallback = '请求失败，请稍后重试'): string {
  if (axios.isAxiosError<ApiErrorBody>(error)) {
    return error.response?.data?.message || fallback
  }
  return fallback
}

export default api
