import { describe, expect, it } from 'vitest'
import {
  DESTINATION_TYPES,
  defaultDestination,
  destinationUsesId,
  destinationUsesValue,
  formatDestinationSummary,
  isValidDestination,
  normalizeDestination,
} from '@/utils/destination'
import type { DestinationType } from '@/types/pbx'

describe('destination helpers', () => {
  const typeLabel = (type: DestinationType) => ({
    EXTENSION: 'Extension',
    RING_GROUP: 'Ring Group',
    IVR: 'IVR',
    QUEUE: 'Queue',
    VOICEMAIL: 'Voicemail',
    CONFERENCE: 'Conference',
    TIME_CONDITION: 'Time Condition',
    ANNOUNCEMENT: 'Announcement',
    EXTERNAL: 'External',
    HANGUP: 'Hang Up',
    BUSY: 'Busy',
  })[type]

  it('covers all 11 backend destination types and maps VOICEMAIL to id', () => {
    expect(DESTINATION_TYPES).toHaveLength(11)
    expect(defaultDestination('HANGUP')).toEqual({ type: 'HANGUP', id: null, value: null })
    expect(destinationUsesId('VOICEMAIL')).toBe(true)
    expect(destinationUsesValue('VOICEMAIL')).toBe(false)
    expect(destinationUsesValue('EXTERNAL')).toBe(true)
  })

  it('validates destinations strictly by target type without value loophole', () => {
    expect(isValidDestination({ type: 'HANGUP' })).toBe(true)
    expect(isValidDestination({ type: 'BUSY' })).toBe(true)
    expect(isValidDestination({ type: 'EXTENSION', id: 4 })).toBe(true)
    expect(isValidDestination({ type: 'EXTENSION', id: null })).toBe(false)
    expect(isValidDestination({ type: 'EXTENSION', id: null, value: '100' })).toBe(false)
    expect(isValidDestination({ type: 'VOICEMAIL', id: 3 })).toBe(true)
    expect(isValidDestination({ type: 'VOICEMAIL', id: null, value: '100' })).toBe(false)
    expect(isValidDestination({ type: 'VOICEMAIL', id: 0 })).toBe(false)
    expect(isValidDestination({ type: 'EXTERNAL', value: '+4930123456' })).toBe(true)
    expect(isValidDestination({ type: 'EXTERNAL', value: 'abc' })).toBe(false)
  })

  it('normalizes unused fields cleanly before API submission', () => {
    expect(normalizeDestination({ type: 'HANGUP', id: 9, value: '123' })).toEqual({
      type: 'HANGUP',
      id: null,
      value: null,
    })
    expect(normalizeDestination({ type: 'EXTERNAL', id: 9, value: ' +49301234 ' })).toEqual({
      type: 'EXTERNAL',
      id: null,
      value: '+49301234',
    })
    expect(normalizeDestination({ type: 'VOICEMAIL', id: 5, value: '100' })).toEqual({
      type: 'VOICEMAIL',
      id: 5,
      value: null,
    })
  })

  it('formats destination summaries with resolved names and fallbacks', () => {
    expect(formatDestinationSummary({ type: 'HANGUP' }, { typeLabel })).toBe('Hang Up')
    expect(formatDestinationSummary({ type: 'EXTERNAL', value: '+4930999' }, { typeLabel })).toBe(
      'External: +4930999',
    )
    expect(
      formatDestinationSummary(
        { type: 'EXTENSION', id: 2 },
        {
          typeLabel,
          resolveName: (_type, id) => (id === 2 ? '100 — Alice' : undefined),
        },
      ),
    ).toBe('Extension: 100 — Alice')
    expect(
      formatDestinationSummary(
        { type: 'VOICEMAIL', id: 2 },
        {
          typeLabel,
          resolveName: (_type, id) => (id === 2 ? '100 — Alice' : undefined),
        },
      ),
    ).toBe('Voicemail: 100 — Alice')
    expect(formatDestinationSummary({ type: 'QUEUE', id: 7 }, { typeLabel })).toBe('Queue #7')
  })
})
