<script setup lang="ts">
  import { computed, reactive, ref } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { fetchSendMfaEmailCode, fetchUpdateMfaEmail } from '@/api/security'
  import { useAccountStore } from '@/store/modules/user'
  import { sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'
  import { useSecurityDialog } from './useSecurityDialog'
  const props = defineProps<{ visible: boolean; enable: boolean; totpEnabled?: boolean }>()
  const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'success'): void }>()
  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const account = useAccountStore()
  const form = reactive({ currentPassword: '', code: '', factor: 'email' as 'email' | 'totp' })
  const sending = ref(false)
  const submitting = ref(false)
  const cooldown = ref(0)
  let timer: ReturnType<typeof setInterval> | undefined
  const dialogVisible = computed({
    get: () => props.visible,
    set: (v) => {
      if (!submitting.value) emit('update:visible', v)
    }
  })
  const needsFactor = computed(() => !props.enable || props.totpEnabled)
  const attempted = ref(false)
  const lifetime = useSecurityDialog(
    () => props.visible,
    () => {
      attempted.value = false
      form.currentPassword = ''
      form.code = ''
      if (props.visible) form.factor = props.totpEnabled ? 'totp' : 'email'
      submitting.value = false
      sending.value = false
      cooldown.value = 0
    },
    () => emit('update:visible', false),
    () => clearInterval(timer)
  )
  const sendCode = async () => {
    if (sending.value || cooldown.value) return
    const owner = lifetime.capture()
    sending.value = true
    try {
      await fetchSendMfaEmailCode('EMAIL_DISABLE')
      if (!lifetime.current(owner)) return
      ElMessage.success(t('security.sent'))
      cooldown.value = 60
      timer = setInterval(() => {
        if (--cooldown.value <= 0) clearInterval(timer)
      }, 1000)
    } finally {
      if (lifetime.current(owner)) sending.value = false
    }
  }
  const submit = async () => {
    if (submitting.value) return
    attempted.value = true
    if (!form.currentPassword.trim() || (needsFactor.value && !sixDigits.test(form.code))) return
    const owner = lifetime.capture()
    submitting.value = true
    try {
      const result = await fetchUpdateMfaEmail({
        enabled: props.enable,
        currentPassword: form.currentPassword,
        factor: props.enable ? 'totp' : form.factor,
        code: form.code
      })
      if (!lifetime.current(owner)) return
      ElMessage.success(t('security.success'))
      if (result.requiresLogin) {
        emit('update:visible', false)
        await account.logOut({ remote: false })
      } else lifetime.finish(() => emit('success'))
    } finally {
      if (lifetime.current(owner)) submitting.value = false
    }
  }
</script>
<template>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="dialogVisible"
    :title="t(enable ? 'security.enableEmail' : 'security.disableEmail')"
    width="480px"
    align-center
    :lock-scroll="false"
    :before-close="() => (dialogVisible = false)"
    @closed="lifetime.closed"
  >
    <ElForm label-position="top">
      <ElFormItem
        :label="t('security.password')"
        :error="attempted && !form.currentPassword.trim() ? t('security.passwordRequired') : ''"
      >
        <ElInput
          v-model="form.currentPassword"
          type="password"
          show-password
          autocomplete="current-password"
        />
      </ElFormItem>
      <ElFormItem v-if="!enable && totpEnabled" :label="t('security.chooseFactor')">
        <ElRadioGroup v-model="form.factor">
          <ElRadioButton value="totp">{{ t('security.totp') }}</ElRadioButton>
          <ElRadioButton value="email">{{ t('security.email') }}</ElRadioButton>
        </ElRadioGroup>
      </ElFormItem>
      <ElFormItem
        v-if="needsFactor"
        :error="
          attempted && !sixDigits.test(form.code)
            ? t(enable || form.factor === 'totp' ? 'security.totpFormat' : 'security.codeFormat')
            : ''
        "
        :label="t(enable || form.factor === 'totp' ? 'security.totp' : 'security.email')"
      >
        <div class="flex gap-2 w-full">
          <ElInput v-model="form.code" inputmode="numeric" autocomplete="one-time-code" />
          <ElButton
            v-if="!enable && form.factor === 'email'"
            class="code-send-btn"
            :disabled="sending || cooldown > 0"
            @click="sendCode"
          >
            {{ cooldown ? `${cooldown}s` : t('security.send') }}
          </ElButton>
        </div>
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="submitting" @click="dialogVisible = false">{{
        t('security.cancel')
      }}</ElButton>
      <ElButton type="primary" :disabled="submitting" :aria-busy="submitting" @click="submit">{{
        t('security.confirm')
      }}</ElButton>
    </template>
  </ElDialog>
</template>
