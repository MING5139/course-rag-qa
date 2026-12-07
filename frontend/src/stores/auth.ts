import axios from 'axios'
import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import api, { TOKEN_STORAGE_KEY } from '../lib/api'
import type { ApiErrorBody, AuthResponse, LoginCredentials, Role, User } from '../types/auth'

type SessionEndReason = 'expired' | 'disabled' | null

export function homePathForRole(role: Role): string {
  return role === 'TEACHER' ? '/teacher/courses' : '/student/courses'
}

export const useAuthStore = defineStore('auth', () => {
  const user = ref<User | null>(null)
  const token = ref<string | null>(localStorage.getItem(TOKEN_STORAGE_KEY))
  const initialized = ref(false)
  const sessionEndReason = ref<SessionEndReason>(null)
  const restoreError = ref<string | null>(null)
  let restorePromise: Promise<void> | null = null

  const isAuthenticated = computed(() => Boolean(user.value && token.value))
  const homePath = computed(() => user.value ? homePathForRole(user.value.role) : '/login')

  async function login(credentials: LoginCredentials): Promise<User> {
    const { data } = await api.post<AuthResponse>('/auth/login', credentials)
    token.value = data.token
    user.value = data.user
    initialized.value = true
    sessionEndReason.value = null
    restoreError.value = null
    localStorage.setItem(TOKEN_STORAGE_KEY, data.token)
    return data.user
  }

  async function restore(force = false): Promise<void> {
    if (restorePromise) return restorePromise
    if (initialized.value && !force) return

    restorePromise = (async () => {
      restoreError.value = null
      if (!token.value) {
        initialized.value = true
        return
      }
      try {
        const { data } = await api.get<User>('/auth/me')
        user.value = data
        sessionEndReason.value = null
      } catch (error) {
        user.value = null
        if (axios.isAxiosError<ApiErrorBody>(error)) {
          const status = error.response?.status
          if (status === 401 || status === 403) {
            const disabled = status === 403 && error.response?.data?.code === 'ACCOUNT_DISABLED'
            clearSession(disabled ? 'disabled' : 'expired')
            return
          }
        }
        restoreError.value = '无法连接服务器，请检查网络后重试'
      } finally {
        initialized.value = true
      }
    })()

    try {
      await restorePromise
    } finally {
      restorePromise = null
    }
  }

  function clearSession(reason: SessionEndReason = null): void {
    user.value = null
    token.value = null
    initialized.value = true
    sessionEndReason.value = reason
    restoreError.value = null
    localStorage.removeItem(TOKEN_STORAGE_KEY)
  }

  return {
    user,
    token,
    initialized,
    sessionEndReason,
    restoreError,
    isAuthenticated,
    homePath,
    login,
    restore,
    clearSession,
  }
})
