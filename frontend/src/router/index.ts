import { createRouter, createWebHistory } from 'vue-router'
import type { Router, RouterHistory } from 'vue-router'
import AppLayout from '../components/AppLayout.vue'
import LoginView from '../views/LoginView.vue'
import WorkspaceView from '../views/WorkspaceView.vue'
import { useAuthStore } from '../stores/auth'

export function createAppRouter(history: RouterHistory = createWebHistory()): Router {
  return createRouter({
    history,
    routes: [
      { path: '/', redirect: '/login' },
      { path: '/login', name: 'login', component: LoginView, meta: { title: '登录' } },
      {
        path: '/teacher',
        component: AppLayout,
        meta: { requiresAuth: true, role: 'TEACHER' },
        children: [
          { path: 'courses', name: 'teacher-courses', component: WorkspaceView, meta: { title: '课程总览' } },
        ],
      },
      {
        path: '/student',
        component: AppLayout,
        meta: { requiresAuth: true, role: 'STUDENT' },
        children: [
          { path: 'courses', name: 'student-courses', component: WorkspaceView, meta: { title: '我的课程' } },
        ],
      },
      { path: '/:pathMatch(.*)*', redirect: '/' },
    ],
  })
}

export function setupRouterGuard(router: Router): void {
  router.beforeEach(async (to) => {
    const auth = useAuthStore()
    await auth.restore()

    if (to.name === 'login') {
      return auth.isAuthenticated ? auth.homePath : true
    }
    if (to.meta.requiresAuth && !auth.isAuthenticated) {
      const query: Record<string, string> = { redirect: to.fullPath }
      if (auth.sessionEndReason === 'disabled') query.disabled = '1'
      else if (auth.sessionEndReason === 'expired') query.expired = '1'
      else if (auth.restoreError) query.unavailable = '1'
      return { name: 'login', query }
    }
    if (to.meta.role && auth.user?.role !== to.meta.role) {
      return auth.homePath
    }
    return true
  })
}
