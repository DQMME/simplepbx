import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

export type RegistrationState = 'idle' | 'connecting' | 'registered' | 'error'
export type CallState = 'idle' | 'outgoing' | 'incoming' | 'active' | 'ended'

export const useSoftphoneStore = defineStore('softphone', () => {
  const drawerOpen = ref(false)
  const selectedExtensionId = ref<number | null>(null)
  const registeredExtension = ref<string | null>(null)
  const registrationState = ref<RegistrationState>('idle')
  const errorMessage = ref<string | null>(null)

  const dialString = ref('')
  const callState = ref<CallState>('idle')
  const remoteParty = ref<string>('')
  const remoteDisplayName = ref<string>('')
  const muted = ref(false)
  const onHold = ref(false)
  const callDurationSeconds = ref(0)

  const isRegistered = computed(() => registrationState.value === 'registered')
  const isInCall = computed(() => callState.value === 'active' || callState.value === 'outgoing')
  const hasIncomingCall = computed(() => callState.value === 'incoming')

  function openDrawer(): void {
    drawerOpen.value = true
  }

  function closeDrawer(): void {
    drawerOpen.value = false
  }

  function toggleDrawer(): void {
    drawerOpen.value = !drawerOpen.value
  }

  function resetCallState(): void {
    callState.value = 'idle'
    remoteParty.value = ''
    remoteDisplayName.value = ''
    muted.value = false
    onHold.value = false
    callDurationSeconds.value = 0
  }

  function resetAll(): void {
    registrationState.value = 'idle'
    registeredExtension.value = null
    errorMessage.value = null
    drawerOpen.value = false
    dialString.value = ''
    resetCallState()
  }

  return {
    drawerOpen,
    selectedExtensionId,
    registeredExtension,
    registrationState,
    errorMessage,
    dialString,
    callState,
    remoteParty,
    remoteDisplayName,
    muted,
    onHold,
    callDurationSeconds,
    isRegistered,
    isInCall,
    hasIncomingCall,
    openDrawer,
    closeDrawer,
    toggleDrawer,
    resetCallState,
    resetAll,
  }
})
