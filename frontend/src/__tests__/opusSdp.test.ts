import { describe, expect, it } from 'vitest'
import { enhanceOpusSdp } from '@/composables/useWebRtcSoftphone'

describe('enhanceOpusSdp', () => {
  it('merges fullband 48 kHz and FEC parameters into an existing opus fmtp line', () => {
    const sdp = [
      'v=0',
      'm=audio 40000 RTP/SAVPF 111 0',
      'a=rtpmap:111 opus/48000/2',
      'a=fmtp:111 minptime=10;useinbandfec=0',
      'a=rtpmap:0 PCMU/8000',
    ].join('\r\n')

    const enhanced = enhanceOpusSdp(sdp)
    expect(enhanced).toContain('minptime=10')
    expect(enhanced).toContain('useinbandfec=1')
    expect(enhanced).toContain('usedtx=0')
    expect(enhanced).toContain('maxaveragebitrate=64000')
    expect(enhanced).toContain('maxplaybackrate=48000')
    expect(enhanced).toContain('sprop-maxcapturerate=48000')
  })

  it('inserts an opus fmtp line when none is present', () => {
    const sdp = [
      'v=0',
      'm=audio 40000 RTP/SAVPF 111',
      'a=rtpmap:111 opus/48000/2',
    ].join('\r\n')

    const enhanced = enhanceOpusSdp(sdp)
    expect(enhanced).toContain(
      'a=fmtp:111 useinbandfec=1;usedtx=0;maxaveragebitrate=64000;maxplaybackrate=48000;sprop-maxcapturerate=48000',
    )
  })

  it('leaves non-opus SDP untouched', () => {
    const sdp = ['v=0', 'm=audio 40000 RTP/AVP 8', 'a=rtpmap:8 PCMA/8000'].join('\r\n')
    expect(enhanceOpusSdp(sdp)).toBe(sdp)
  })
})
