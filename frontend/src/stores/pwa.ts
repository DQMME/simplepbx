import { defineStore } from 'pinia'
import { ref } from 'vue'

export interface BeforeInstallPromptEvent extends Event {
  readonly platforms: string[]
  readonly userChoice: Promise<{
    outcome: 'accepted' | 'dismissed'
    platform: string
  }>
  prompt(): Promise<void>
}

export interface PwaInitOptions {
  enableServiceWorker?: boolean
}

const UPDATE_CHECK_INTERVAL_MS = 30 * 60 * 1000

export const usePwaStore = defineStore('pwa', () => {
  const isStandalone = ref(false)
  const isOnline = ref(true)
  const canInstall = ref(false)
  const updateAvailable = ref(false)
  const updateDismissed = ref(false)
  const installing = ref(false)
  const updating = ref(false)

  let initialized = false
  let reloadArmed = false
  let hasReloaded = false
  let deferredPrompt: BeforeInstallPromptEvent | null = null
  let registration: ServiceWorkerRegistration | null = null
  let standaloneMedia: MediaQueryList | null = null
  let updateTimer: ReturnType<typeof setInterval> | null = null

  function computeStandalone(): boolean {
    if (typeof window === 'undefined') return false
    const mqMatch =
      typeof window.matchMedia === 'function'
        ? window.matchMedia('(display-mode: standalone)').matches
        : false
    const iosStandalone = Boolean((window.navigator as Navigator & { standalone?: boolean }).standalone)
    return mqMatch || iosStandalone
  }

  function onStandaloneChange(event: MediaQueryListEvent): void {
    isStandalone.value = event.matches || Boolean((window.navigator as Navigator & { standalone?: boolean }).standalone)
    if (isStandalone.value) {
      canInstall.value = false
      deferredPrompt = null
    }
  }

  function onOnline(): void {
    isOnline.value = true
    if (registration) {
      void registration.update().catch(() => {})
    }
  }

  function onOffline(): void {
    isOnline.value = false
  }

  function onBeforeInstallPrompt(event: Event): void {
    event.preventDefault()
    deferredPrompt = event as BeforeInstallPromptEvent
    canInstall.value = !isStandalone.value
  }

  function onAppInstalled(): void {
    deferredPrompt = null
    canInstall.value = false
    isStandalone.value = true
  }

  function onVisibilityChange(): void {
    if (typeof document !== 'undefined' && document.visibilityState === 'visible' && isOnline.value && registration) {
      void registration.update().catch(() => {})
    }
  }

  function onControllerChange(): void {
    if (reloadArmed && !hasReloaded && typeof window !== 'undefined') {
      hasReloaded = true
      window.location.reload()
    }
  }

  function watchInstallingWorker(worker: ServiceWorker | null): void {
    if (!worker) return
    const handleStateChange = () => {
      if (worker.state === 'installed' && navigator.serviceWorker.controller) {
        updateAvailable.value = true
        updateDismissed.value = false
      }
    }
    worker.addEventListener('statechange', handleStateChange)
  }

  function onUpdateFound(): void {
    if (registration) {
      watchInstallingWorker(registration.installing)
    }
  }

  async function registerServiceWorker(): Promise<void> {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return
    try {
      const reg = await navigator.serviceWorker.register('/sw.js', { scope: '/' })
      registration = reg
      if (reg.waiting && navigator.serviceWorker.controller) {
        updateAvailable.value = true
      }
      reg.addEventListener('updatefound', onUpdateFound)
      navigator.serviceWorker.addEventListener('controllerchange', onControllerChange)
      document.addEventListener('visibilitychange', onVisibilityChange)
      updateTimer = setInterval(() => {
        if (isOnline.value && registration) {
          void registration.update().catch(() => {})
        }
      }, UPDATE_CHECK_INTERVAL_MS)
    } catch {
      // Service worker registration failed (e.g. non-HTTPS non-localhost or restricted browser).
    }
  }

  function init(options?: PwaInitOptions): void {
    if (initialized || typeof window === 'undefined') return
    initialized = true

    isOnline.value = typeof navigator !== 'undefined' ? navigator.onLine !== false : true
    isStandalone.value = computeStandalone()

    if (typeof window.matchMedia === 'function') {
      standaloneMedia = window.matchMedia('(display-mode: standalone)')
      standaloneMedia.addEventListener('change', onStandaloneChange)
    }

    window.addEventListener('online', onOnline)
    window.addEventListener('offline', onOffline)
    window.addEventListener('beforeinstallprompt', onBeforeInstallPrompt)
    window.addEventListener('appinstalled', onAppInstalled)

    const shouldRegisterSw = options?.enableServiceWorker ?? import.meta.env.PROD
    if (shouldRegisterSw) {
      void registerServiceWorker()
    }
  }

  async function promptInstall(): Promise<'accepted' | 'dismissed' | 'unavailable'> {
    if (!deferredPrompt || installing.value) return 'unavailable'
    installing.value = true
    try {
      await deferredPrompt.prompt()
      const choice = await deferredPrompt.userChoice
      if (choice.outcome === 'accepted') {
        deferredPrompt = null
        canInstall.value = false
      }
      return choice.outcome
    } catch {
      return 'unavailable'
    } finally {
      installing.value = false
    }
  }

  function applyUpdate(): void {
    if (updating.value) return
    updating.value = true
    reloadArmed = true
    if (registration?.waiting) {
      registration.waiting.postMessage({ type: 'SKIP_WAITING' })
    } else if (typeof window !== 'undefined') {
      hasReloaded = true
      window.location.reload()
    }
  }

  function dismissUpdate(): void {
    updateDismissed.value = true
  }

  function dispose(): void {
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', onOnline)
      window.removeEventListener('offline', onOffline)
      window.removeEventListener('beforeinstallprompt', onBeforeInstallPrompt)
      window.removeEventListener('appinstalled', onAppInstalled)
    }
    if (standaloneMedia) {
      standaloneMedia.removeEventListener('change', onStandaloneChange)
      standaloneMedia = null
    }
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', onVisibilityChange)
    }
    if (registration) {
      registration.removeEventListener('updatefound', onUpdateFound)
      registration = null
    }
    if (typeof navigator !== 'undefined' && 'serviceWorker' in navigator) {
      navigator.serviceWorker.removeEventListener('controllerchange', onControllerChange)
    }
    if (updateTimer !== null) {
      clearInterval(updateTimer)
      updateTimer = null
    }
    deferredPrompt = null
    initialized = false
    reloadArmed = false
    hasReloaded = false
  }

  return {
    isStandalone,
    isOnline,
    canInstall,
    updateAvailable,
    updateDismissed,
    installing,
    updating,
    init,
    promptInstall,
    applyUpdate,
    dismissUpdate,
    dispose,
  }
})
