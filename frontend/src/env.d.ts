/// <reference types="vite/client" />

import 'vue-router'

declare module 'vue-router' {
  interface RouteMeta {
    requiresAuth?: boolean
    role?: 'TEACHER' | 'STUDENT'
    title?: string
  }
}

export {}
