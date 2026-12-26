import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { usePwaStore, type BeforeInstallPromptEvent } from '@/stores/pwa'

interface ManifestIcon {
  src: string
  sizes: string
  type: string
  purpose?: string
}

interface ManifestShortcut {
  name: string
  url: string
  icons?: ManifestIcon[]
}

interface WebManifest {
  name: string
  short_name: string
  start_url: string
  display: string
  icons: ManifestIcon[]
  shortcuts?: ManifestShortcut[]
}

describe('PWA store & manifest', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    Object.defineProperty(window, 'matchMedia', {
      writable: true,
      value: vi.fn().mockImplementation((query: string) => ({
        matches: false,
        media: query,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      })),
    })
  })

  afterEach(() => {
    usePwaStore().dispose()
  })

  it('tracks online/offline events and beforeinstallprompt/appinstalled lifecycle', async () => {
    const store = usePwaStore()
    store.init({ enableServiceWorker: false })

    window.dispatchEvent(new Event('offline'))
    expect(store.isOnline).toBe(false)

    window.dispatchEvent(new Event('online'))
    expect(store.isOnline).toBe(true)

    const promptMock = vi.fn().mockResolvedValue(undefined)
    const fakePrompt = Object.assign(new Event('beforeinstallprompt', { cancelable: true }), {
      platforms: ['web'],
      prompt: promptMock,
      userChoice: Promise.resolve({ outcome: 'accepted' as const, platform: 'web' }),
    }) as BeforeInstallPromptEvent

    window.dispatchEvent(fakePrompt)
    expect(fakePrompt.defaultPrevented).toBe(true)
    expect(store.canInstall).toBe(true)

    const outcome = await store.promptInstall()
    expect(outcome).toBe('accepted')
    expect(promptMock).toHaveBeenCalledTimes(1)
    expect(store.canInstall).toBe(false)

    window.dispatchEvent(new Event('appinstalled'))
    expect(store.isStandalone).toBe(true)
    expect(store.canInstall).toBe(false)
  })

  it('retains install button when prompt is dismissed', async () => {
    const store = usePwaStore()
    store.init({ enableServiceWorker: false })

    const fakePrompt = Object.assign(new Event('beforeinstallprompt', { cancelable: true }), {
      platforms: ['web'],
      prompt: vi.fn().mockResolvedValue(undefined),
      userChoice: Promise.resolve({ outcome: 'dismissed' as const, platform: 'web' }),
    }) as BeforeInstallPromptEvent

    window.dispatchEvent(fakePrompt)
    expect(store.canInstall).toBe(true)
    const outcome = await store.promptInstall()
    expect(outcome).toBe('dismissed')
    expect(store.canInstall).toBe(true)
  })

  it('detects waiting service worker update and posts SKIP_WAITING on applyUpdate', async () => {
    const postMessage = vi.fn()
    const waitingWorker = {
      state: 'installed',
      postMessage,
      addEventListener: vi.fn(),
    }
    const reg = {
      waiting: waitingWorker,
      installing: null,
      update: vi.fn().mockResolvedValue(undefined),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    }
    const register = vi.fn().mockResolvedValue(reg)

    Object.defineProperty(navigator, 'serviceWorker', {
      configurable: true,
      value: {
        controller: {},
        register,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      },
    })

    const store = usePwaStore()
    store.init({ enableServiceWorker: true })
    await Promise.resolve()
    await Promise.resolve()

    expect(register).toHaveBeenCalledWith('/sw.js', { scope: '/' })
    expect(store.updateAvailable).toBe(true)

    store.dismissUpdate()
    expect(store.updateDismissed).toBe(true)

    store.applyUpdate()
    expect(postMessage).toHaveBeenCalledWith({ type: 'SKIP_WAITING' })
    expect(store.updating).toBe(true)
  })

  it('ships a valid installable manifest.webmanifest with all referenced icons on disk', () => {
    const publicDir = resolve(__dirname, '../../public')
    const manifestPath = resolve(publicDir, 'manifest.webmanifest')
    expect(existsSync(manifestPath)).toBe(true)

    const manifest = JSON.parse(readFileSync(manifestPath, 'utf-8')) as WebManifest
    expect(manifest.name).toBe('SimplePBX')
    expect(manifest.short_name).toBe('SimplePBX')
    expect(manifest.start_url).toBe('/')
    expect(manifest.display).toBe('standalone')

    const any192 = manifest.icons.find((i) => i.sizes === '192x192' && i.purpose === 'any')
    const any512 = manifest.icons.find((i) => i.sizes === '512x512' && i.purpose === 'any')
    const mask192 = manifest.icons.find((i) => i.sizes === '192x192' && i.purpose === 'maskable')
    const mask512 = manifest.icons.find((i) => i.sizes === '512x512' && i.purpose === 'maskable')
    expect(any192).toBeTruthy()
    expect(any512).toBeTruthy()
    expect(mask192).toBeTruthy()
    expect(mask512).toBeTruthy()

    for (const icon of manifest.icons) {
      const iconPath = resolve(publicDir, icon.src.replace(/^\//, ''))
      expect(existsSync(iconPath), `Missing manifest icon ${icon.src}`).toBe(true)
    }

    for (const shortcut of manifest.shortcuts ?? []) {
      for (const icon of shortcut.icons ?? []) {
        const iconPath = resolve(publicDir, icon.src.replace(/^\//, ''))
        expect(existsSync(iconPath), `Missing shortcut icon ${icon.src}`).toBe(true)
      }
    }

    expect(existsSync(resolve(publicDir, 'offline.html'))).toBe(true)
    expect(existsSync(resolve(publicDir, 'apple-touch-icon.png'))).toBe(true)
    expect(existsSync(resolve(publicDir, 'favicon.ico'))).toBe(true)
    expect(existsSync(resolve(publicDir, 'favicon.svg'))).toBe(true)
  })
})
