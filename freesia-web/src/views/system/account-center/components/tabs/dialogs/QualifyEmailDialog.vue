<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { HttpError } from '@/utils/http/error'
  import { fetchSendEmailQualificationCode, fetchQualifySecurityEmail } from '@/api/security'
  import { sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'
  import { useSecurityDialog } from './useSecurityDialog'
  const props = defineProps<{ visible: boolean; email: string; securityVersion: number }>()
  const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'refresh'): void }>()
  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const code = ref('')
  const sending = ref(false)
  const saving = ref(false)
  const cooldown = ref(0)
  let timer: ReturnType<typeof setInterval> | undefined
  const visible = computed({
    get: () => props.visible,
    set: (v) => {
      if (!saving.value) emit('update:visible', v)
    }
  })
  const attempted = ref(false)
  const lifetime = useSecurityDialog(
    () => props.visible,
    () => {
      attempted.value = false
      code.value = ''
      sending.value = false
      saving.value = false
      cooldown.value = 0
    },
    () => emit('update:visible', false),
    () => clearInterval(timer)
  )
  // Other business errors are displayed by the HTTP client; preserve the code for correction.
  const onFailure = (owner: number, error: unknown) => {
    if (lifetime.current(owner) && error instanceof HttpError && error.code === 10104) {
      lifetime.finish(() => emit('refresh'))
    }
  }
  const send = async () => {
    if (sending.value || saving.value || cooldown.value) return
    const owner = lifetime.capture()
    sending.value = true
    try {
      await fetchSendEmailQualificationCode(props.securityVersion)
      if (!lifetime.current(owner)) return
      ElMessage.success(t('security.sent'))
      cooldown.value = 60
      timer = setInterval(() => {
        if (--cooldown.value <= 0) clearInterval(timer)
      }, 1000)
    } catch (error) {
      onFailure(owner, error)
    } finally {
      if (lifetime.current(owner)) sending.value = false
    }
  }
  const submit = async () => {
    if (saving.value || sending.value) return
    attempted.value = true
    if (!sixDigits.test(code.value)) return
    const owner = lifetime.capture()
    saving.value = true
    try {
      await fetchQualifySecurityEmail(code.value, props.securityVersion)
      if (!lifetime.current(owner)) return
      ElMessage.success(t('security.activated'))
      lifetime.finish(() => emit('refresh'))
    } catch (error) {
      onFailure(owner, error)
    } finally {
      if (lifetime.current(owner)) saving.value = false
    }
  }
</script>
<template>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="visible"
    :title="t('security.qualify')"
    width="min(480px, 92vw)"
    align-center
    :lock-scroll="false"
    :before-close="() => (visible = false)"
    @closed="lifetime.closed"
  >
    <p class="text-sm text-g-600">{{ t('security.qualifyHint') }}</p>
    <p class="mb-4 text-sm break-all">{{ email }}</p>
    <ElForm label-position="top" @submit.prevent="submit">
      <ElFormItem
        :error="attempted && !sixDigits.test(code) ? t('security.codeFormat') : ''"
        :label="t('security.email')"
      >
        <div class="flex gap-2 w-full">
          <ElInput v-model="code" inputmode="numeric" autocomplete="one-time-code" />
          <ElButton
            class="code-send-btn"
            :disabled="saving || sending || cooldown > 0"
            @click="send"
            >{{ cooldown ? `${cooldown}s` : t('security.send') }}</ElButton
          >
        </div>
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="saving" @click="visible = false">{{ t('security.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="sending || saving" :aria-busy="saving" @click="submit">{{
        t('security.confirm')
      }}</ElButton>
    </template>
  </ElDialog>
</template>
