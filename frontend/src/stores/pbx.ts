import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { pbxApi } from '@/api/pbx'
import type {
  AudioFile,
  CallQueue,
  ConferenceRoom,
  DestinationType,
  Extension,
  IvrMenu,
  MohClass,
  RingGroup,
  TimeCondition,
  TimeGroup,
  Trunk,
} from '@/types/pbx'

export const usePbxStore = defineStore('pbx', () => {
  const extensions = ref<Extension[]>([])
  const trunks = ref<Trunk[]>([])
  const ringGroups = ref<RingGroup[]>([])
  const ivrs = ref<IvrMenu[]>([])
  const queues = ref<CallQueue[]>([])
  const conferences = ref<ConferenceRoom[]>([])
  const timeConditions = ref<TimeCondition[]>([])
  const timeGroups = ref<TimeGroup[]>([])
  const audioFiles = ref<AudioFile[]>([])
  const mohClasses = ref<MohClass[]>([])
  const loaded = ref(false)

  const webrtcExtensions = computed(() =>
    extensions.value.filter(
      (ext) => ext.enabled && (ext.endpointType === 'WEBRTC' || ext.endpointType === 'BOTH'),
    ),
  )

  async function loadReferenceData(force = false): Promise<void> {
    if (loaded.value && !force) return
    const results = await Promise.allSettled([
      pbxApi.listExtensions(),
      pbxApi.listTrunks(),
      pbxApi.listRingGroups(),
      pbxApi.listIvrs(),
      pbxApi.listQueues(),
      pbxApi.listConferences(),
      pbxApi.listTimeConditions(),
      pbxApi.listTimeGroups(),
      pbxApi.listAudio(),
      pbxApi.listMohClasses(),
    ])
    if (results[0].status === 'fulfilled') extensions.value = results[0].value
    if (results[1].status === 'fulfilled') trunks.value = results[1].value
    if (results[2].status === 'fulfilled') ringGroups.value = results[2].value
    if (results[3].status === 'fulfilled') ivrs.value = results[3].value
    if (results[4].status === 'fulfilled') queues.value = results[4].value
    if (results[5].status === 'fulfilled') conferences.value = results[5].value
    if (results[6].status === 'fulfilled') timeConditions.value = results[6].value
    if (results[7].status === 'fulfilled') timeGroups.value = results[7].value
    if (results[8].status === 'fulfilled') audioFiles.value = results[8].value
    if (results[9].status === 'fulfilled') mohClasses.value = results[9].value
    loaded.value = true
  }

  function resolveDestinationName(type: DestinationType, id: number | null | undefined): string | undefined {
    if (id == null) return undefined
    switch (type) {
      case 'EXTENSION': {
        const ext = extensions.value.find((e) => e.id === id)
        return ext ? `${ext.number} — ${ext.name}` : undefined
      }
      case 'RING_GROUP': {
        const rg = ringGroups.value.find((r) => r.id === id)
        return rg ? `${rg.number} — ${rg.name}` : undefined
      }
      case 'IVR':
        return ivrs.value.find((i) => i.id === id)?.name
      case 'QUEUE': {
        const q = queues.value.find((item) => item.id === id)
        return q ? `${q.number} — ${q.name}` : undefined
      }
      case 'CONFERENCE': {
        const c = conferences.value.find((item) => item.id === id)
        return c ? `${c.number} — ${c.name}` : undefined
      }
      case 'TIME_CONDITION':
        return timeConditions.value.find((item) => item.id === id)?.name
      case 'ANNOUNCEMENT':
        return audioFiles.value.find((item) => item.id === id)?.name
      default:
        return undefined
    }
  }

  return {
    extensions,
    trunks,
    ringGroups,
    ivrs,
    queues,
    conferences,
    timeConditions,
    timeGroups,
    audioFiles,
    mohClasses,
    loaded,
    webrtcExtensions,
    loadReferenceData,
    resolveDestinationName,
  }
})
