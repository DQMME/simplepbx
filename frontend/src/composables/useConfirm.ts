import { reactive } from 'vue'

export interface ConfirmOptions {
  title: string
  message: string
  confirmLabel?: string
  cancelLabel?: string
  danger?: boolean
}

interface ConfirmState {
  open: boolean
  title: string
  message: string
  confirmLabel: string
  cancelLabel: string
  danger: boolean
}

const state = reactive<ConfirmState>({
  open: false,
  title: '',
  message: '',
  confirmLabel: '',
  cancelLabel: '',
  danger: true,
})

let resolver: ((confirmed: boolean) => void) | null = null

export function useConfirm() {
  function confirm(options: ConfirmOptions): Promise<boolean> {
    if (resolver) {
      resolver(false)
      resolver = null
    }
    state.open = true
    state.title = options.title
    state.message = options.message
    state.confirmLabel = options.confirmLabel ?? ''
    state.cancelLabel = options.cancelLabel ?? ''
    state.danger = options.danger ?? true
    return new Promise<boolean>((resolve) => {
      resolver = resolve
    })
  }

  function accept(): void {
    state.open = false
    const resolve = resolver
    resolver = null
    resolve?.(true)
  }

  function dismiss(): void {
    state.open = false
    const resolve = resolver
    resolver = null
    resolve?.(false)
  }

  return {
    state,
    confirm,
    accept,
    dismiss,
  }
}
