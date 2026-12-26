import JsSIP, { type RTCSession, type UA } from 'jssip'
import { pbxApi } from '@/api/pbx'
import { i18n } from '@/i18n'
import { useSoftphoneStore } from '@/stores/softphone'
import { useToastStore } from '@/stores/toast'

// Singleton module-level WebRTC session references so calls survive route navigation.
let uaInstance: UA | null = null
let activeSession: RTCSession | null = null
let durationTimer: ReturnType<typeof setInterval> | null = null
let endClearTimer: ReturnType<typeof setTimeout> | null = null
let remoteAudioElement: HTMLAudioElement | null = null
let currentStunServer = ''
let registerGen = 0

function clearTimers(): void {
  if (durationTimer) {
    clearInterval(durationTimer)
    durationTimer = null
  }
  if (endClearTimer) {
    clearTimeout(endClearTimer)
    endClearTimer = null
  }
}

function attachRemoteAudio(session: RTCSession): void {
  const bindTracks = (pc: RTCPeerConnection) => {
    pc.addEventListener('track', (event: RTCTrackEvent) => {
      if (!remoteAudioElement) return
      const stream = event.streams[0] ?? new MediaStream([event.track])
      remoteAudioElement.srcObject = stream
      void remoteAudioElement.play().catch(() => {
        // Autoplay might wait until user gesture in strict browsers.
      })
    })
  }

  if (session.connection) {
    bindTracks(session.connection)
  } else {
    session.on('peerconnection', (e) => {
      bindTracks(e.peerconnection)
    })
  }
}

export function useWebRtcSoftphone() {
  const store = useSoftphoneStore()
  const toast = useToastStore()

  function bindAudioElement(el: HTMLAudioElement | null): void {
    remoteAudioElement = el
  }

  function startCallTimer(): void {
    if (durationTimer) clearInterval(durationTimer)
    store.callDurationSeconds = 0
    durationTimer = setInterval(() => {
      store.callDurationSeconds += 1
    }, 1000)
  }

  function finishSession(): void {
    clearTimers()
    activeSession = null
    if (remoteAudioElement) {
      remoteAudioElement.srcObject = null
    }
    store.callState = 'ended'
    store.muted = false
    store.onHold = false
    endClearTimer = setTimeout(() => {
      if (!activeSession) {
        store.resetCallState()
      }
    }, 1500)
  }

  function wireSession(session: RTCSession): void {
    if (activeSession?.id === session.id) return
    activeSession = session
    attachRemoteAudio(session)

    session.on('progress', () => {
      if (session.direction === 'outgoing') {
        store.callState = 'outgoing'
      }
    })

    session.on('accepted', () => {
      store.callState = 'active'
      startCallTimer()
    })

    session.on('confirmed', () => {
      store.callState = 'active'
      if (!durationTimer) startCallTimer()
    })

    session.on('muted', () => {
      store.muted = true
    })

    session.on('unmuted', () => {
      store.muted = false
    })

    session.on('hold', () => {
      store.onHold = true
    })

    session.on('unhold', () => {
      store.onHold = false
    })

    session.on('ended', () => {
      finishSession()
    })

    session.on('failed', () => {
      finishSession()
    })
  }

  function buildRtcConfig(): RTCConfiguration {
    const raw = currentStunServer.trim()
    if (!raw) {
      return { iceServers: [] }
    }
    const url = /^stuns?:/i.test(raw) ? raw : `stun:${raw}`
    return {
      iceServers: [{ urls: url }],
    }
  }

  function teardownUa(): void {
    clearTimers()
    if (activeSession) {
      try {
        activeSession.terminate()
      } catch {
        // Ignore terminate error during teardown
      }
      activeSession = null
    }
    if (uaInstance) {
      try {
        uaInstance.unregister({ all: false })
        uaInstance.stop()
        uaInstance.removeAllListeners()
      } catch {
        // Ignore stop error during teardown
      }
      uaInstance = null
    }
    if (remoteAudioElement) {
      remoteAudioElement.srcObject = null
    }
  }

  function disconnect(): void {
    registerGen += 1
    teardownUa()
    store.registrationState = 'idle'
    store.registeredExtension = null
    store.errorMessage = null
    store.resetCallState()
  }

  async function registerExtension(extensionId: number): Promise<void> {
    const myGen = ++registerGen
    teardownUa()
    store.selectedExtensionId = extensionId
    store.registrationState = 'connecting'
    store.registeredExtension = null
    store.errorMessage = null
    store.resetCallState()

    try {
      const cfg = await pbxApi.getWebRtcConfig(extensionId)
      if (myGen !== registerGen) {
        return
      }
      const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
      const wsPath = cfg.wsPath.startsWith('/') ? cfg.wsPath : `/${cfg.wsPath}`
      const wsUrl = `${protocol}//${window.location.host}${wsPath}`
      const domain = cfg.domain || window.location.hostname
      currentStunServer = cfg.stunServer || ''

      JsSIP.debug.disable()
      const socket = new JsSIP.WebSocketInterface(wsUrl)
      const ua = new JsSIP.UA({
        sockets: [socket],
        uri: `sip:${cfg.extension}@${domain}`,
        authorization_user: cfg.authUsername || cfg.extension,
        password: cfg.password,
        display_name: cfg.displayName || cfg.extension,
        register: true,
        register_expires: 300,
        session_timers: false,
        user_agent: 'SimplePBX-WebRTC/1.0',
      })

      ua.on('registered', () => {
        if (myGen !== registerGen) return
        store.registrationState = 'registered'
        store.registeredExtension = cfg.extension
        store.errorMessage = null
      })

      ua.on('unregistered', () => {
        if (myGen !== registerGen) return
        if (store.registrationState !== 'error') {
          store.registrationState = 'idle'
        }
        store.registeredExtension = null
      })

      ua.on('registrationFailed', (event) => {
        if (myGen !== registerGen) return
        store.registrationState = 'error'
        store.registeredExtension = null
        store.errorMessage =
          event.response?.reason_phrase || event.cause || i18n.global.t('softphone.registerFailed')
        toast.error(store.errorMessage)
      })

      ua.on('disconnected', () => {
        if (myGen !== registerGen) return
        store.registeredExtension = null
        if (store.registrationState === 'connecting' || store.registrationState === 'registered') {
          store.registrationState = 'error'
          store.errorMessage = i18n.global.t('softphone.registerFailed')
        }
      })

      ua.on('newRTCSession', ({ originator, session }) => {
        if (myGen !== registerGen) return
        if (activeSession && activeSession.id !== session.id) {
          try {
            session.terminate({ status_code: 486, reason_phrase: 'Busy Here' })
          } catch {
            // Ignore reject error
          }
          return
        }
        if (originator === 'remote') {
          store.remoteParty = session.remote_identity?.uri?.user ?? ''
          store.remoteDisplayName = session.remote_identity?.display_name ?? ''
          store.callState = 'incoming'
        }
        wireSession(session)
      })

      uaInstance = ua
      ua.start()
    } catch (error) {
      if (myGen !== registerGen) return
      store.registrationState = 'error'
      store.errorMessage =
        error instanceof Error ? error.message : i18n.global.t('softphone.registerFailed')
      toast.error(store.errorMessage)
    }
  }

  function makeCall(targetInput?: string): void {
    const rawTarget = (targetInput ?? store.dialString).trim()
    if (!uaInstance || !store.isRegistered || !rawTarget) return
    if (activeSession) return

    store.dialString = rawTarget
    store.remoteParty = rawTarget
    store.remoteDisplayName = ''
    store.callState = 'outgoing'
    store.errorMessage = null

    try {
      const session = uaInstance.call(rawTarget, {
        mediaConstraints: { audio: true, video: false },
        pcConfig: buildRtcConfig(),
      })
      // Fallback only if JsSIP didn't fire newRTCSession synchronously.
      if (!activeSession) {
        wireSession(session)
      }
    } catch (error) {
      store.errorMessage =
        error instanceof Error ? error.message : i18n.global.t('softphone.mediaError')
      toast.error(store.errorMessage)
      finishSession()
    }
  }

  function answerCall(): void {
    if (!activeSession || store.callState !== 'incoming') return
    try {
      activeSession.answer({
        mediaConstraints: { audio: true, video: false },
        pcConfig: buildRtcConfig(),
      })
      store.openDrawer()
    } catch {
      toast.error(i18n.global.t('softphone.mediaError'))
      finishSession()
    }
  }

  function rejectCall(): void {
    if (!activeSession) return
    try {
      activeSession.terminate({ status_code: 486, reason_phrase: 'Declined' })
    } finally {
      finishSession()
    }
  }

  function hangup(): void {
    if (!activeSession) return
    try {
      activeSession.terminate()
    } finally {
      finishSession()
    }
  }

  function toggleMute(): void {
    if (!activeSession || store.callState !== 'active') return
    const isMuted = activeSession.isMuted().audio || store.muted
    if (isMuted) {
      activeSession.unmute({ audio: true })
    } else {
      activeSession.mute({ audio: true })
    }
    store.muted = activeSession.isMuted().audio
  }

  function toggleHold(): void {
    if (!activeSession || store.callState !== 'active') return
    const currentlyHeld = activeSession.isOnHold().local || store.onHold
    if (currentlyHeld) {
      if (activeSession.unhold()) {
        store.onHold = false
      }
    } else if (activeSession.hold()) {
      store.onHold = true
    }
  }

  function sendDigit(digit: string): void {
    if (activeSession && store.callState === 'active') {
      try {
        activeSession.sendDTMF(digit, { transportType: 'RFC2833' })
      } catch {
        // Ignore DTMF failure when session transitions
      }
      return
    }
    store.dialString += digit
  }

  function backspace(): void {
    store.dialString = store.dialString.slice(0, -1)
  }

  return {
    store,
    bindAudioElement,
    registerExtension,
    disconnect,
    makeCall,
    answerCall,
    rejectCall,
    hangup,
    toggleMute,
    toggleHold,
    sendDigit,
    backspace,
  }
}
