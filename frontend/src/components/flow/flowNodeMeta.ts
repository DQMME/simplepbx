import type { Component } from 'vue'
import {
  PhoneIncoming,
  Clock,
  UserCheck,
  Grid3x3,
  Users,
  Phone,
  ListOrdered,
  Volume2,
  Voicemail,
  MessagesSquare,
  ExternalLink,
  PhoneOff,
} from 'lucide-vue-next'
import type { CallFlowNodeType } from '@/types/pbx'
import type { FlowPortTone } from '@/utils/callFlow'

export interface FlowNodeMeta {
  icon: Component
  badgeClass: string
  iconClass: string
}

export const FLOW_NODE_META: Record<CallFlowNodeType, FlowNodeMeta> = {
  START: {
    icon: PhoneIncoming,
    badgeClass: 'bg-emerald-50 border-emerald-200 dark:bg-emerald-500/15 dark:border-emerald-500/30',
    iconClass: 'text-emerald-700 dark:text-emerald-300',
  },
  TIME_CONDITION: {
    icon: Clock,
    badgeClass: 'bg-amber-50 border-amber-200 dark:bg-amber-500/15 dark:border-amber-500/30',
    iconClass: 'text-amber-700 dark:text-amber-300',
  },
  AVAILABILITY_CHECK: {
    icon: UserCheck,
    badgeClass: 'bg-amber-50 border-amber-200 dark:bg-amber-500/15 dark:border-amber-500/30',
    iconClass: 'text-amber-700 dark:text-amber-300',
  },
  IVR_MENU: {
    icon: Grid3x3,
    badgeClass: 'bg-sky-50 border-sky-200 dark:bg-sky-500/15 dark:border-sky-500/30',
    iconClass: 'text-sky-700 dark:text-sky-300',
  },
  RING_GROUP: {
    icon: Users,
    badgeClass: 'bg-emerald-50 border-emerald-200 dark:bg-emerald-500/15 dark:border-emerald-500/30',
    iconClass: 'text-emerald-700 dark:text-emerald-300',
  },
  EXTENSION: {
    icon: Phone,
    badgeClass: 'bg-emerald-50 border-emerald-200 dark:bg-emerald-500/15 dark:border-emerald-500/30',
    iconClass: 'text-emerald-700 dark:text-emerald-300',
  },
  QUEUE: {
    icon: ListOrdered,
    badgeClass: 'bg-sky-50 border-sky-200 dark:bg-sky-500/15 dark:border-sky-500/30',
    iconClass: 'text-sky-700 dark:text-sky-300',
  },
  ANNOUNCEMENT: {
    icon: Volume2,
    badgeClass: 'bg-subtle border-line-strong',
    iconClass: 'text-ink-muted',
  },
  VOICEMAIL: {
    icon: Voicemail,
    badgeClass: 'bg-amber-50 border-amber-200 dark:bg-amber-500/15 dark:border-amber-500/30',
    iconClass: 'text-amber-700 dark:text-amber-300',
  },
  CONFERENCE: {
    icon: MessagesSquare,
    badgeClass: 'bg-subtle border-line-strong',
    iconClass: 'text-ink-muted',
  },
  EXTERNAL: {
    icon: ExternalLink,
    badgeClass: 'bg-subtle border-line-strong',
    iconClass: 'text-ink-muted',
  },
  END: {
    icon: PhoneOff,
    badgeClass: 'bg-rose-50 border-rose-200 dark:bg-rose-500/15 dark:border-rose-500/30',
    iconClass: 'text-rose-700 dark:text-rose-300',
  },
}

export const FLOW_PORT_DOT_CLASS: Record<FlowPortTone, string> = {
  emerald: 'bg-emerald-500',
  amber: 'bg-amber-500',
  rose: 'bg-rose-500',
  zinc: 'bg-zinc-400 dark:bg-zinc-500',
}

export const FLOW_PORT_STROKE: Record<FlowPortTone, string> = {
  emerald: '#10b981',
  amber: '#f59e0b',
  rose: '#f43f5e',
  zinc: '#71717a',
}

export const FLOW_DRAG_MIME = 'application/x-simplepbx-node'
