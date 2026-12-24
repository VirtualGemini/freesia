<script setup lang="ts">
  import { computed, reactive, ref } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { fetchDisableMfaTotp } from '@/api/security'
  import { useAccountStore } from '@/store/modules/user'
  import { sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'
  import { useSecurityDialog } from './useSecurityDialog'
  const props = defineProps<{ visible: boolean }>()
  const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'success'): void }>()
  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const account = useAccountStore()
  const form = reactive({ currentPassword: '', code: '' })
  const submitting = ref(false)
  const dialogVisible = computed({
    get: () => props.visible,
    set: (v) => {
      if (!submitting.value) emit('update:visible', v)
    }
  })
  const attempted = ref(false)
  const lifetime = useSecurityDialog(
    () => props.visible,
    () => {
      attempted.value = false
      form.currentPassword = ''
      form.code = ''
      submitting.value = false
    },
    () => emit('update:visible', false)
  )
  const submit = async () => {
    if (submitting.value) return
    attempted.value = true
    if (!form.currentPassword.trim() || !sixDigits.test(form.code)) return
    const owner = lifetime.capture()
    submitting.value = true
    try {
      const result = await fetchDisableMfaTotp({
        currentPassword: form.currentPassword,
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
    :title="t('security.disableTotp')"
    width="440px"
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
      <ElFormItem
        :label="t('security.totp')"
        :error="attempted && !sixDigits.test(form.code) ? t('security.totpFormat') : ''"
        ><ElInput v-model="form.code" inputmode="numeric" autocomplete="one-time-code"
      /></ElFormItem>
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
