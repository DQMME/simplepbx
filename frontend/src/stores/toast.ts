import { defineStore } from 'pinia'
import { ref } from 'vue'

export type ToastTone = 'success' | 'error' | 'warning' | 'info'

export interface ToastItem {
  id: number
  tone: ToastTone
  message: string
}

let nextId = 1

export const useToastStore = defineStore('toast', () => {
  const items = ref<ToastItem[]>([])
  const timers = new Map<number, ReturnType<typeof setTimeout>>()

  function remove(id: number): void {
    const timer = timers.get(id)
    if (timer) {
      clearTimeout(timer)
      timers.delete(id)
    }
    items.value = items.value.filter((item) => item.id !== id)
  }

  function push(tone: ToastTone, message: string, durationMs = 4200): number {
    const id = nextId++
    items.value = [...items.value, { id, tone, message }].slice(-5)
    if (durationMs > 0) {
      timers.set(
        id,
        setTimeout(() => remove(id), durationMs),
      )
    }
    return id
  }

  return {
    items,
    push,
    remove,
    success: (message: string) => push('success', message),
    error: (message: string) => push('error', message, 6000),
    warning: (message: string) => push('warning', message, 5000),
    info: (message: string) => push('info', message),
  }
})
