<template>
  <MailTemplatePage v-if="ownerKey" v-show="!isSessionLoggingOut" :key="ownerKey" />
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { isSessionLoggingOut } from '@/utils/http/browser-session'
  import { useMailOwner } from './use-tab-drafts'
  import MailTemplatePage from './MailTemplatePage.vue'

  defineOptions({ name: 'EmailTemplate' })

  const owner = useMailOwner()
  // Keep the route cached within one login, never its editor/form memory across owners.
  // Each new owner gets independent draft/request closures; late old responses stay fenced.
  const ownerKey = computed(() => {
    const { account, session } = owner.value
    return account && session ? `${account}:${session}` : ''
  })
</script>
