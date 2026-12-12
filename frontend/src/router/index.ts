import { createRouter, createWebHistory } from 'vue-router'
import type { Router, RouterHistory } from 'vue-router'
import AppLayout from '../components/AppLayout.vue'
import LoginView from '../views/LoginView.vue'
import CourseManagementView from '../views/CourseManagementView.vue'
import CourseDocumentsView from '../views/CourseDocumentsView.vue'
import QaWorkspaceView from '../views/QaWorkspaceView.vue'
import TeacherFeedbackView from '../views/TeacherFeedbackView.vue'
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
          { path: '', name: 'teacher-home', component: WorkspaceView, meta: { title: '工作区' } },
          { path: 'courses/:courseId/documents', name: 'teacher-course-documents', component: CourseDocumentsView, meta: { title: '资料管理' } },
          { path: 'courses', name: 'teacher-courses', component: CourseManagementView, meta: { title: '课程管理' } },
          { path: 'feedback', name: 'teacher-feedback', component: TeacherFeedbackView, meta: { title: '反馈记录' } },
        ],
      },
      {
        path: '/student',
        component: AppLayout,
        meta: { requiresAuth: true, role: 'STUDENT' },
        children: [
          { path: '', name: 'student-home', component: WorkspaceView, meta: { title: '工作区' } },
          { path: 'courses', name: 'student-courses', component: CourseManagementView, meta: { title: '课程列表' } },
          { path: 'qa', name: 'student-qa', component: QaWorkspaceView, meta: { title: '智能问答' } },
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
