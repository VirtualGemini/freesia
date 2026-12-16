<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { fetchSendEmailQualificationCode, fetchQualifySecurityEmail } from '@/api/security'
  import { sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'
  import { useSecurityDialog } from './useSecurityDialog'
  const props = defineProps<{ visible: boolean; email?: string | null }>()
  const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'success'): void }>()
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
      clearInterval(timer)
    },
    () => emit('update:visible', false)
  )
  const send = async () => {
    if (sending.value || cooldown.value) return
    const owner = lifetime.capture()
    sending.value = true
    try {
      await fetchSendEmailQualificationCode()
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
    if (saving.value) return
    attempted.value = true
    if (!sixDigits.test(code.value)) return
    const owner = lifetime.capture()
    saving.value = true
    try {
      await fetchQualifySecurityEmail(code.value)
      if (!lifetime.current(owner)) return
      emit('update:visible', false)
      emit('success')
    } finally {
      if (lifetime.current(owner)) saving.value = false
    }
  }
</script>
<template>
  <ElDialog
    v-model="visible"
    :title="t('security.qualify')"
    width="min(480px, 92vw)"
    align-center
    :close-on-click-modal="false"
    :lock-scroll="false"
    :show-close="!saving"
    :close-on-press-escape="!saving"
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
          <ElButton :disabled="sending || cooldown > 0" @click="send">{{
            cooldown ? `${cooldown}s` : t('security.send')
          }}</ElButton>
        </div>
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="saving" @click="visible = false">{{ t('security.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="saving" :aria-busy="saving" @click="submit">{{
        t('security.confirm')
      }}</ElButton>
    </template>
  </ElDialog>
</template>
