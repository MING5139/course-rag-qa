import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import api, { TOKEN_STORAGE_KEY } from '../lib/api'
import type { AuthResponse, LoginCredentials, Role, User } from '../types/auth'

export function homePathForRole(role: Role): string {
  return role === 'TEACHER' ? '/teacher/courses' : '/student/courses'
}

export const useAuthStore = defineStore('auth', () => {
  const user = ref<User | null>(null)
  const token = ref<string | null>(localStorage.getItem(TOKEN_STORAGE_KEY))
  const initialized = ref(false)
  let restorePromise: Promise<void> | null = null

  const isAuthenticated = computed(() => Boolean(user.value && token.value))
  const homePath = computed(() => user.value ? homePathForRole(user.value.role) : '/login')

  async function login(credentials: LoginCredentials): Promise<User> {
    const { data } = await api.post<AuthResponse>('/auth/login', credentials)
    token.value = data.token
    user.value = data.user
    initialized.value = true
    localStorage.setItem(TOKEN_STORAGE_KEY, data.token)
    return data.user
  }

  async function restore(): Promise<void> {
    if (initialized.value) return
    if (restorePromise) return restorePromise

    restorePromise = (async () => {
      if (!token.value) {
        initialized.value = true
        return
      }
      try {
        const { data } = await api.get<User>('/auth/me')
        user.value = data
      } catch {
        clearSession()
      } finally {
        initialized.value = true
      }
    })()

    await restorePromise
    restorePromise = null
  }

  function clearSession(): void {
    user.value = null
    token.value = null
    initialized.value = true
    localStorage.removeItem(TOKEN_STORAGE_KEY)
  }

  return {
    user,
    token,
    initialized,
    isAuthenticated,
    homePath,
    login,
    restore,
    clearSession,
  }
})
