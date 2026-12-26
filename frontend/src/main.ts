import '@fontsource/inter/400.css'
import '@fontsource/inter/500.css'
import '@fontsource/inter/600.css'
import '@fontsource/inter/700.css'
import '@fontsource/jetbrains-mono/400.css'
import '@fontsource/jetbrains-mono/500.css'
import '@fontsource/jetbrains-mono/600.css'
import '@/style.css'

import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from '@/App.vue'
import router from '@/router'
import { i18n } from '@/i18n'
import { setUnauthorizedHandler } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { useLiveStore } from '@/stores/live'
import { usePwaStore } from '@/stores/pwa'
import { useSoftphoneStore } from '@/stores/softphone'
import { useThemeStore } from '@/stores/theme'
import { useWebRtcSoftphone } from '@/composables/useWebRtcSoftphone'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(i18n)
app.use(router)

const themeStore = useThemeStore()
themeStore.init()

const pwaStore = usePwaStore()
pwaStore.init()

document.documentElement.lang = i18n.global.locale.value

setUnauthorizedHandler(() => {
  const auth = useAuthStore()
  const live = useLiveStore()
  const softphone = useSoftphoneStore()
  const rtc = useWebRtcSoftphone()
  rtc.disconnect()
  live.disconnect()
  softphone.resetAll()
  auth.handleUnauthorized()
  if (router.currentRoute.value.name !== 'login' && router.currentRoute.value.name !== 'setup') {
    void router.push({
      name: 'login',
      query: { redirect: router.currentRoute.value.fullPath },
    })
  }
})

app.mount('#app')
