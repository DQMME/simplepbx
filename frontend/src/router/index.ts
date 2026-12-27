import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/setup',
      name: 'setup',
      component: () => import('@/views/SetupWizardView.vue'),
      meta: { public: true, titleKey: 'auth.setupTitle' },
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { public: true, titleKey: 'auth.loginTitle' },
    },
    {
      path: '/',
      component: () => import('@/components/layout/AppShell.vue'),
      children: [
        {
          path: '',
          name: 'dashboard',
          component: () => import('@/views/DashboardView.vue'),
          meta: { titleKey: 'nav.dashboard' },
        },
        {
          path: 'call-log',
          name: 'call-log',
          component: () => import('@/views/CallLogView.vue'),
          meta: { titleKey: 'nav.callLog' },
        },
        {
          path: 'extensions',
          name: 'extensions',
          component: () => import('@/views/ExtensionsView.vue'),
          meta: { titleKey: 'nav.extensions' },
        },
        {
          path: 'trunks',
          name: 'trunks',
          component: () => import('@/views/TrunksView.vue'),
          meta: { titleKey: 'nav.trunks' },
        },
        {
          path: 'routing',
          name: 'routing',
          component: () => import('@/views/RoutingView.vue'),
          meta: { titleKey: 'nav.routing' },
        },
        {
          path: 'routing/inbound/new/flow',
          name: 'inbound-flow-create',
          component: () => import('@/views/CallFlowEditorView.vue'),
          meta: { titleKey: 'flow.title', fullBleed: true },
        },
        {
          path: 'routing/inbound/:id/flow',
          name: 'inbound-flow-edit',
          component: () => import('@/views/CallFlowEditorView.vue'),
          meta: { titleKey: 'flow.title', fullBleed: true },
        },
        {
          path: 'ring-groups',
          name: 'ring-groups',
          component: () => import('@/views/RingGroupsView.vue'),
          meta: { titleKey: 'nav.ringGroups' },
        },
        {
          path: 'ivr',
          name: 'ivr',
          component: () => import('@/views/IvrView.vue'),
          meta: { titleKey: 'nav.ivr' },
        },
        {
          path: 'time-conditions',
          name: 'time-conditions',
          component: () => import('@/views/TimeConditionsView.vue'),
          meta: { titleKey: 'nav.timeConditions' },
        },
        {
          path: 'queues',
          name: 'queues',
          component: () => import('@/views/QueuesView.vue'),
          meta: { titleKey: 'nav.queues' },
        },
        {
          path: 'conferences',
          name: 'conferences',
          component: () => import('@/views/ConferencesView.vue'),
          meta: { titleKey: 'nav.conferences' },
        },
        {
          path: 'voicemail',
          name: 'voicemail',
          component: () => import('@/views/VoicemailView.vue'),
          meta: { titleKey: 'nav.voicemail' },
        },
        {
          path: 'audio',
          name: 'audio',
          component: () => import('@/views/AudioView.vue'),
          meta: { titleKey: 'nav.audio' },
        },
        {
          path: 'settings',
          name: 'settings',
          component: () => import('@/views/SettingsView.vue'),
          meta: { titleKey: 'nav.settings' },
        },
        {
          path: 'api-tokens',
          name: 'api-tokens',
          component: () => import('@/views/ApiTokensView.vue'),
          meta: { titleKey: 'nav.apiTokens' },
        },
        {
          path: 'api-docs',
          name: 'api-docs',
          component: () => import('@/views/ApiDocsView.vue'),
          meta: { titleKey: 'nav.apiDocs', fullBleed: true },
        },
      ],
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/',
    },
  ],
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (!auth.checked) {
    await auth.fetchStatus()
  }

  if (auth.setupRequired && to.name !== 'setup') {
    return { name: 'setup' }
  }
  if (!auth.setupRequired && to.name === 'setup') {
    return auth.authenticated ? { name: 'dashboard' } : { name: 'login' }
  }
  if (!to.meta.public && !auth.authenticated) {
    return { name: 'login', query: to.fullPath !== '/' ? { redirect: to.fullPath } : undefined }
  }
  if (to.name === 'login' && auth.authenticated) {
    return { name: 'dashboard' }
  }
  return true
})

export default router
