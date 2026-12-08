<script setup lang="ts">
  import { computed, reactive, ref } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { fetchDisableMfaTotp } from '@/api/security'
  import { useAccountStore } from '@/store/modules/user'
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
  const lifetime = useSecurityDialog(
    () => props.visible,
    () => {
      form.currentPassword = ''
      form.code = ''
      submitting.value = false
    },
    () => emit('update:visible', false)
  )
  const submit = async () => {
    if (submitting.value) return
    if (!form.currentPassword.trim() || !/^\d{6}$/.test(form.code)) {
      ElMessage.warning(t('security.required'))
      return
    }
    const owner = lifetime.capture()
    submitting.value = true
    try {
      const result = await fetchDisableMfaTotp({
        currentPassword: form.currentPassword,
        code: form.code
      })
      if (!lifetime.current(owner)) return
      ElMessage.success(t('security.success'))
      emit('update:visible', false)
      if (result.requiresLogin) await account.logOut({ remote: false })
      else emit('success')
    } finally {
      if (lifetime.current(owner)) submitting.value = false
    }
  }
</script>
<template>
  <ElDialog
    v-model="dialogVisible"
    :title="t('security.disableTotp')"
    width="440px"
    align-center
    :close-on-click-modal="false"
    :lock-scroll="false"
    :show-close="!submitting"
    :close-on-press-escape="!submitting"
  >
    <p class="text-sm text-g-700 mb-4">{{ t('security.relogin') }}</p>
    <ElForm label-position="top">
      <ElFormItem :label="t('security.password')">
        <ElInput
          v-model="form.currentPassword"
          type="password"
          show-password
          autocomplete="current-password"
        />
      </ElFormItem>
      <ElFormItem :label="t('security.totp')"
        ><ElInput v-model="form.code" maxlength="6" autocomplete="one-time-code"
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
