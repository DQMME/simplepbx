declare module 'jssip' {
  export interface WebSocketInterface {
    readonly url: string
    readonly via_transport: string
  }

  export interface UAOptions {
    sockets: WebSocketInterface | WebSocketInterface[]
    uri: string
    password?: string
    authorization_user?: string
    display_name?: string
    register?: boolean
    register_expires?: number
    session_timers?: boolean
    user_agent?: string
    no_answer_timeout?: number
  }

  export interface CallOptions {
    mediaConstraints?: MediaStreamConstraints
    pcConfig?: RTCConfiguration
    extraHeaders?: string[]
    rtcOfferConstraints?: RTCOfferOptions
    rtcAnswerConstraints?: RTCAnswerOptions
  }

  export interface DTMFOptions {
    duration?: number
    interToneGap?: number
    transportType?: 'RFC2833' | 'INFO'
  }

  export interface EndEvent {
    originator?: string
    cause?: string
    message?: unknown
  }

  export interface PeerConnectionEvent {
    peerconnection: RTCPeerConnection
  }

  export interface NameAddrHeader {
    uri?: {
      user?: string
      host?: string
      toString(): string
    }
    display_name?: string
  }

  export interface RTCSession {
    id: string
    direction: 'incoming' | 'outgoing'
    remote_identity: NameAddrHeader
    connection?: RTCPeerConnection
    answer(options?: CallOptions): void
    terminate(options?: { status_code?: number; reason_phrase?: string }): void
    mute(options?: { audio?: boolean; video?: boolean }): void
    unmute(options?: { audio?: boolean; video?: boolean }): void
    hold(options?: { useUpdate?: boolean }): boolean
    unhold(options?: { useUpdate?: boolean }): boolean
    isOnHold(): { local: boolean; remote: boolean }
    isMuted(): { audio: boolean; video: boolean }
    sendDTMF(tones: string | number, options?: DTMFOptions): void
    on(event: 'peerconnection', handler: (e: PeerConnectionEvent) => void): void
    on(event: 'progress' | 'accepted' | 'confirmed' | 'hold' | 'unhold' | 'muted' | 'unmuted', handler: () => void): void
    on(event: 'ended' | 'failed', handler: (e: EndEvent) => void): void
    removeAllListeners(): void
  }

  export interface NewRTCSessionEvent {
    originator: 'local' | 'remote' | 'system'
    session: RTCSession
  }

  export interface RegistrationFailedEvent {
    cause?: string
    response?: { status_code?: number; reason_phrase?: string }
  }

  export class UA {
    constructor(configuration: UAOptions)
    start(): void
    stop(): void
    register(): void
    unregister(options?: { all?: boolean }): void
    isRegistered(): boolean
    isConnected(): boolean
    call(target: string, options?: CallOptions): RTCSession
    on(event: 'connected' | 'disconnected' | 'registered' | 'unregistered', handler: () => void): void
    on(event: 'registrationFailed', handler: (e: RegistrationFailedEvent) => void): void
    on(event: 'newRTCSession', handler: (e: NewRTCSessionEvent) => void): void
    removeAllListeners(): void
  }

  const JsSIP: {
    WebSocketInterface: new (url: string) => WebSocketInterface
    UA: typeof UA
    debug: {
      enable(namespaces?: string): void
      disable(): void
    }
  }

  export default JsSIP
}
