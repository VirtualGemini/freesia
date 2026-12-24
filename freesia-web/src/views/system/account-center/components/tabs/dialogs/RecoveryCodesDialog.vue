<script setup lang="ts">
  import { computed } from 'vue'
  import { ElMessage } from 'element-plus'
  import { CopyDocument } from '@element-plus/icons-vue'
  import { useI18n } from 'vue-i18n'
  import { useEventListener } from '@vueuse/core'
  import { securityMessages } from './security-messages'

  const props = defineProps<{ codes: string[]; requiresLogin: boolean }>()
  const emit = defineEmits<{ saved: [] }>()
  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  useEventListener(window, 'beforeunload', (event) => {
    event.preventDefault()
    event.returnValue = true
  })
  const recoveryTip = computed(() => {
    const tip = t('pages.system.accountCenter.security.mfa.totp.recoveryCodesTip')
    return props.requiresLogin
      ? t('pages.system.accountCenter.security.mfa.totp.recoveryCodesSignIn', {
          tip,
          confirm: t('pages.system.accountCenter.security.mfa.totp.recoveryCodesConfirm')
        })
      : tip
  })
  const formattedRecoveryCodes = computed(() => {
    const rows: string[] = []
    for (let i = 0; i < props.codes.length; i += 4)
      rows.push(props.codes.slice(i, i + 4).join('  '))
    return rows.join('\n')
  })
  const copyRecoveryCodes = async () => {
    try {
      await navigator.clipboard.writeText(props.codes.join('\n'))
      ElMessage.success(t('security.copied'))
    } catch {
      ElMessage.warning(t('security.copyFailed'))
    }
  }
</script>

<template>
  <ElDialog
    :model-value="true"
    :show-close="false"
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    :title="t('pages.system.accountCenter.security.mfa.totp.recoveryCodesTitle')"
    width="520px"
    align-center
  >
    <div class="space-y-4">
      <div class="text-sm text-g-700">
        {{ recoveryTip }}
      </div>

      <div class="rounded-lg bg-g-100 px-4 py-4">
        <div class="mb-3 flex items-center justify-between">
          <div class="text-sm font-medium text-g-800">
            {{ t('pages.system.accountCenter.security.mfa.totp.recoveryCodesListTitle') }}
          </div>
          <ElButton link @click="copyRecoveryCodes">
            <ElIcon class="text-base"><CopyDocument /></ElIcon>
          </ElButton>
        </div>
        <pre class="overflow-x-auto font-mono text-sm leading-7 text-g-800"><code>{{
            formattedRecoveryCodes
          }}</code></pre>
      </div>
    </div>
    <template #footer>
      <ElButton type="primary" @click="emit('saved')">
        {{ t('pages.system.accountCenter.security.mfa.totp.recoveryCodesConfirm') }}
      </ElButton>
    </template>
  </ElDialog>
</template>
