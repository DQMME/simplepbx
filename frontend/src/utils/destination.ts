import type { Destination, DestinationType } from '@/types/pbx'

export const DESTINATION_TYPES: DestinationType[] = [
  'EXTENSION',
  'RING_GROUP',
  'IVR',
  'QUEUE',
  'VOICEMAIL',
  'CONFERENCE',
  'TIME_CONDITION',
  'ANNOUNCEMENT',
  'EXTERNAL',
  'HANGUP',
  'BUSY',
]

export function defaultDestination(type: DestinationType = 'HANGUP'): Destination {
  return {
    type,
    id: null,
    value: null,
  }
}

export function destinationUsesId(type: DestinationType): boolean {
  return (
    type === 'EXTENSION' ||
    type === 'RING_GROUP' ||
    type === 'IVR' ||
    type === 'QUEUE' ||
    type === 'VOICEMAIL' ||
    type === 'CONFERENCE' ||
    type === 'TIME_CONDITION' ||
    type === 'ANNOUNCEMENT'
  )
}

export function destinationUsesValue(type: DestinationType): boolean {
  return type === 'EXTERNAL'
}

export function isValidDestination(destination: Destination | null | undefined): boolean {
  if (!destination || !DESTINATION_TYPES.includes(destination.type)) {
    return false
  }
  if (destination.type === 'HANGUP' || destination.type === 'BUSY') {
    return true
  }
  if (destination.type === 'EXTERNAL') {
    const val = (destination.value ?? '').trim()
    return /^[+]?[0-9*#]{2,32}$/.test(val)
  }
  return typeof destination.id === 'number' && Number.isInteger(destination.id) && destination.id > 0
}

export function formatDestinationSummary(
  destination: Destination | null | undefined,
  labels: {
    typeLabel: (type: DestinationType) => string
    resolveName?: (type: DestinationType, id: number | null | undefined) => string | undefined
  },
): string {
  if (!destination) {
    return '—'
  }
  const base = labels.typeLabel(destination.type)
  if (destination.type === 'HANGUP' || destination.type === 'BUSY') {
    return base
  }
  if (destination.type === 'EXTERNAL') {
    const val = destination.value?.trim()
    return val ? `${base}: ${val}` : base
  }
  const resolved = labels.resolveName?.(destination.type, destination.id)
  if (resolved) {
    return `${base}: ${resolved}`
  }
  if (destination.id != null) {
    return `${base} #${destination.id}`
  }
  if (destination.value?.trim()) {
    return `${base}: ${destination.value.trim()}`
  }
  return base
}

export function normalizeDestination(destination: Destination): Destination {
  if (destination.type === 'HANGUP' || destination.type === 'BUSY') {
    return { type: destination.type, id: null, value: null }
  }
  if (destinationUsesValue(destination.type)) {
    return {
      type: destination.type,
      id: null,
      value: (destination.value ?? '').trim() || null,
    }
  }
  return {
    type: destination.type,
    id: destination.id ?? null,
    value: null,
  }
}
