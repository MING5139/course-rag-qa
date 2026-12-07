import { createPinia } from 'pinia'
import { createApp } from 'vue'
import App from './App.vue'
import { setUnauthorizedHandler } from './lib/api'
import { createAppRouter, setupRouterGuard } from './router'
import { useAuthStore } from './stores/auth'
import './style.css'
import './course.css'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)

const router = createAppRouter()
setupRouterGuard(router)
setUnauthorizedHandler(() => {
  const auth = useAuthStore(pinia)
  auth.clearSession('expired')
  if (router.currentRoute.value.name !== 'login') {
    void router.push({ name: 'login', query: { expired: '1' } })
  }
})

app.use(router).mount('#app')
