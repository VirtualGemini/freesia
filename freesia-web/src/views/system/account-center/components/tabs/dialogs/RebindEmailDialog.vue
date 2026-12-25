<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { computed, reactive, ref } from 'vue'
  import type { FormInstance, FormRules } from 'element-plus'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { HttpError } from '@/utils/http/error'
  import { validSecurityEmail } from '@/views/system/security-email'
  import {
    fetchRebindEmail,
    fetchSendEmailRebindCode,
    fetchSendMfaEmailCode,
    fetchCancelSecurityProof,
    fetchVerifyEmailRebindProof
  } from '@/api/security'

  import { useAccountStore } from '@/store/modules/user'
  import { useSecurityDialog } from './useSecurityDialog'
  import { logger } from '@/utils/sys/logger'
  import { changeFeedback, sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'

  type StepKey = 'verify_identity' | 'bind_new_email'

  const props = defineProps<{
    visible: boolean
    currentEmail?: string | null
    totpEnabled: boolean
    emailMfaEnabled?: boolean
  }>()

  const emit = defineEmits<{
    (e: 'update:visible', value: boolean): void
    (e: 'success'): void
  }>()

  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const account = useAccountStore()
  const factor = ref<'email' | 'totp'>('totp')

  const identityFormRef = ref<FormInstance>()
  const bindFormRef = ref<FormInstance>()

  const identityForm = reactive({
    currentEmailCode: '',
    totpCode: '',
    currentPassword: ''
  })
  const bindForm = reactive({
    newEmail: '',
    newEmailCode: ''
  })

  const step = ref<StepKey>('verify_identity')
  const proofTicket = ref('')
  const proofExpiresInSeconds = ref(0)
  const proofCooldown = ref(0)
  const bindCooldown = ref(0)
  const sendingProofCode = ref(false)
  const verifyingIdentity = ref(false)
  const sendingBindCode = ref(false)
  const submitting = ref(false)

  const dialogVisible = computed({
    get: () => props.visible,
    set: (v) => {
      if (!submitting.value && !verifyingIdentity.value) {
        const proof = proofTicket.value
        if (!v && proof) void fetchCancelSecurityProof(proof).catch(() => {})
        emit('update:visible', v)
      }
    }
  })

  const proofType = computed<Api.User.Security.EmailRebindProofType>(() => {
    if (!props.totpEnabled && !props.emailMfaEnabled) return 'password'
    return factor.value === 'email' && props.emailMfaEnabled ? 'current_email_code' : 'totp'
  })
  const isCurrentEmailProof = computed(() => proofType.value === 'current_email_code')
  const isTotpProof = computed(() => proofType.value === 'totp')
  const currentEmailSendTip = computed(() =>
    t('pages.system.accountCenter.security.email.dialog.sendToCurrentEmail', {
      email: props.currentEmail || ''
    })
  )
  const dialogTitle = computed(() =>
    props.currentEmail?.trim()
      ? t('pages.system.accountCenter.security.email.dialog.title')
      : t('pages.system.accountCenter.security.email.dialog.bindTitle')
  )

  const identityRules: FormRules = {
    currentEmailCode: [
      {
        required: true,
        pattern: sixDigits,
        message: t('security.codeFormat'),
        trigger: 'blur'
      }
    ],
    totpCode: [
      {
        required: true,
        pattern: sixDigits,
        message: t('security.totpFormat'),
        trigger: 'blur'
      }
    ],
    currentPassword: [
      {
        required: true,
        whitespace: true,
        message: t('security.passwordRequired'),
        trigger: 'blur'
      }
    ]
  }
  const activeIdentityRules = useOverlayRules(() => props.visible, identityRules)

  const bindRules: FormRules = {
    newEmail: [
      {
        required: true,
        message: t('pages.system.accountCenter.security.email.dialog.emailRequired'),
        trigger: 'blur'
      },
      {
        validator: (_, value: string) => validSecurityEmail(value),
        message: t('pages.system.accountCenter.security.email.dialog.emailInvalid'),
        trigger: 'blur'
      }
    ],
    newEmailCode: [
      {
        required: true,
        pattern: sixDigits,
        message: t('security.codeFormat'),
        trigger: 'blur'
      }
    ]
  }
  const activeBindRules = useOverlayRules(() => props.visible, bindRules)

  let proofCooldownTimer: number | undefined
  let bindCooldownTimer: number | undefined

  const clearTimer = (timerId?: number) => {
    if (timerId) {
      window.clearInterval(timerId)
    }
  }

  const startCooldown = (target: 'proof' | 'bind') => {
    const setter = target === 'proof' ? proofCooldown : bindCooldown
    setter.value = 60
    const timer = window.setInterval(() => {
      setter.value -= 1
      if (setter.value <= 0) {
        window.clearInterval(timer)
      }
    }, 1000)
    if (target === 'proof') {
      clearTimer(proofCooldownTimer)
      proofCooldownTimer = timer
      return
    }
    clearTimer(bindCooldownTimer)
    bindCooldownTimer = timer
  }

  const resetState = () => {
    submitting.value = false
    verifyingIdentity.value = false
    sendingProofCode.value = false
    sendingBindCode.value = false
    factor.value = props.totpEnabled ? 'totp' : 'email'
    if (props.visible) step.value = 'verify_identity'
    proofTicket.value = ''
    proofExpiresInSeconds.value = 0
    proofCooldown.value = 0
    bindCooldown.value = 0
    identityForm.currentEmailCode = ''
    identityForm.totpCode = ''
    identityForm.currentPassword = ''
    bindForm.newEmail = ''
    bindForm.newEmailCode = ''
    identityFormRef.value?.clearValidate()
    bindFormRef.value?.clearValidate()
  }
  const stopTimers = () => {
    clearTimer(proofCooldownTimer)
    clearTimer(bindCooldownTimer)
    proofCooldownTimer = undefined
    bindCooldownTimer = undefined
  }

  const lifetime = useSecurityDialog(
    () => props.visible,
    resetState,
    () => emit('update:visible', false),
    stopTimers
  )

  const handleProofExpired = (error: unknown) => {
    if (!(error instanceof HttpError)) return false
    if (error.code !== 10101) return false
    // The API already explained why verification must be repeated.
    step.value = 'verify_identity'
    proofTicket.value = ''
    proofExpiresInSeconds.value = 0
    bindForm.newEmailCode = ''
    bindFormRef.value?.clearValidate()
    return true
  }

  const sendProofCode = async () => {
    if (sendingProofCode.value || proofCooldown.value > 0) return
    const owner = lifetime.capture()
    sendingProofCode.value = true
    try {
      await fetchSendMfaEmailCode('EMAIL_BIND')
      if (!lifetime.current(owner)) return
      ElMessage.success(t('pages.system.accountCenter.security.email.dialog.codeSent'))
      startCooldown('proof')
    } finally {
      if (lifetime.current(owner)) sendingProofCode.value = false
    }
  }

  const verifyIdentity = async () => {
    if (verifyingIdentity.value) return
    const owner = lifetime.capture()
    verifyingIdentity.value = true
    try {
      const valid = await identityFormRef.value?.validate().catch(() => false)
      if (!valid) return

      const result = await fetchVerifyEmailRebindProof({
        purpose: 'EMAIL_BIND',
        factor: proofType.value === 'current_email_code' ? 'email' : 'totp',
        code:
          proofType.value === 'current_email_code'
            ? identityForm.currentEmailCode.trim()
            : identityForm.totpCode.trim(),
        currentPassword: identityForm.currentPassword || undefined
      })
      if (!lifetime.current(owner)) return
      proofTicket.value = result.proofTicket
      proofExpiresInSeconds.value = result.expiresInSeconds
      step.value = 'bind_new_email'
      ElMessage.success(t('pages.system.accountCenter.security.email.dialog.verifySuccess'))
    } finally {
      if (lifetime.current(owner)) verifyingIdentity.value = false
    }
  }

  const sendBindCode = async () => {
    if (sendingBindCode.value || bindCooldown.value > 0) return
    const owner = lifetime.capture()
    sendingBindCode.value = true
    try {
      const ok = await bindFormRef.value?.validateField('newEmail').catch(() => false)
      if (!ok) return
      if (bindForm.newEmail.trim() === (props.currentEmail || '').trim()) {
        ElMessage.warning(t('pages.system.accountCenter.security.email.dialog.emailSame'))
        return
      }

      await fetchSendEmailRebindCode({
        newEmail: bindForm.newEmail.trim(),
        proofTicket: proofTicket.value
      })
      if (!lifetime.current(owner)) return
      ElMessage.success(t('pages.system.accountCenter.security.email.dialog.codeSent'))
      startCooldown('bind')
    } catch (error) {
      if (!lifetime.current(owner)) return
      if (handleProofExpired(error)) return
      throw error
    } finally {
      if (lifetime.current(owner)) sendingBindCode.value = false
    }
  }

  const submit = async () => {
    if (submitting.value) return
    const owner = lifetime.capture()
    submitting.value = true
    try {
      const valid = await bindFormRef.value?.validate().catch(() => false)
      if (!valid) return

      const result = await fetchRebindEmail({
        newEmail: bindForm.newEmail.trim(),
        newEmailCode: bindForm.newEmailCode.trim(),
        proofTicket: proofTicket.value
      })
      if (!lifetime.current(owner)) return
      const feedback = changeFeedback(
        'email',
        result.notification,
        props.currentEmail?.trim()
          ? 'pages.system.accountCenter.security.email.dialog.success'
          : 'pages.system.accountCenter.security.email.dialog.bindSuccess'
      )
      if (feedback.type === 'warning') logger.error('noticeFailed', feedback.reason)
      ElMessage[feedback.type](t(feedback.key))
      proofTicket.value = ''
      if (result.requiresLogin) {
        emit('update:visible', false)
        await account.logOut({ remote: false })
      } else lifetime.finish(() => emit('success'))
    } catch (error) {
      if (!lifetime.current(owner)) return
      if (handleProofExpired(error)) return
      throw error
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
    :title="dialogTitle"
    width="480px"
    align-center
    :lock-scroll="false"
    :before-close="() => (dialogVisible = false)"
    @closed="lifetime.closed"
  >
    <ElForm
      v-if="step === 'verify_identity'"
      ref="identityFormRef"
      :model="identityForm"
      :rules="activeIdentityRules"
      :validate-on-rule-change="false"
      label-position="top"
    >
      <ElFormItem
        v-if="totpEnabled && emailMfaEnabled"
        :label="t('pages.system.accountCenter.security.passwordReset.mfa.type')"
      >
        <ElRadioGroup v-model="factor">
          <ElRadioButton value="totp">{{
            t('pages.system.accountCenter.security.passwordReset.mfa.totp')
          }}</ElRadioButton>
          <ElRadioButton value="email">{{
            t('pages.system.accountCenter.security.passwordReset.mfa.email')
          }}</ElRadioButton>
        </ElRadioGroup>
      </ElFormItem>

      <ElFormItem v-if="isCurrentEmailProof" :label="currentEmailSendTip" prop="currentEmailCode">
        <div class="flex gap-2 w-full">
          <ElInput
            v-model="identityForm.currentEmailCode"
            :placeholder="
              t('pages.system.accountCenter.security.email.dialog.currentEmailCodePlaceholder')
            "
            inputmode="numeric"
          />
          <ElButton
            class="code-send-btn"
            :disabled="proofCooldown > 0 || sendingProofCode"
            :aria-busy="sendingProofCode"
            @click="sendProofCode"
          >
            {{
              proofCooldown > 0
                ? `${proofCooldown}s`
                : t('pages.system.accountCenter.security.email.dialog.verifyCurrentEmailCode')
            }}
          </ElButton>
        </div>
      </ElFormItem>

      <ElFormItem
        v-else-if="isTotpProof"
        :label="t('pages.system.accountCenter.security.email.dialog.totpCode')"
        prop="totpCode"
      >
        <ElInput
          v-model="identityForm.totpCode"
          :placeholder="t('pages.system.accountCenter.security.email.dialog.totpCodePlaceholder')"
          inputmode="numeric"
        />
      </ElFormItem>

      <ElFormItem
        v-else
        :label="t('pages.system.accountCenter.security.email.dialog.currentPassword')"
        prop="currentPassword"
      >
        <ElInput
          v-model="identityForm.currentPassword"
          :placeholder="
            t('pages.system.accountCenter.security.email.dialog.currentPasswordPlaceholder')
          "
          show-password
          type="password"
        />
      </ElFormItem>
    </ElForm>

    <ElForm
      v-else
      ref="bindFormRef"
      :model="bindForm"
      :rules="activeBindRules"
      :validate-on-rule-change="false"
      label-position="top"
    >
      <ElFormItem
        :label="t('pages.system.accountCenter.security.email.dialog.newEmail')"
        prop="newEmail"
      >
        <ElInput
          v-model="bindForm.newEmail"
          :placeholder="t('pages.system.accountCenter.security.email.dialog.newEmailPlaceholder')"
        />
      </ElFormItem>

      <ElFormItem
        :label="t('pages.system.accountCenter.security.email.dialog.code')"
        prop="newEmailCode"
      >
        <div class="flex gap-2 w-full">
          <ElInput
            v-model="bindForm.newEmailCode"
            :placeholder="t('pages.system.accountCenter.security.email.dialog.codePlaceholder')"
            inputmode="numeric"
          />
          <ElButton
            class="code-send-btn"
            :disabled="bindCooldown > 0 || sendingBindCode"
            :aria-busy="sendingBindCode"
            @click="sendBindCode"
          >
            {{
              bindCooldown > 0
                ? `${bindCooldown}s`
                : t('pages.system.accountCenter.security.email.dialog.sendCode')
            }}
          </ElButton>
        </div>
      </ElFormItem>
    </ElForm>

    <template #footer>
      <ElButton :disabled="submitting || verifyingIdentity" @click="dialogVisible = false">{{
        t('common.cancel')
      }}</ElButton>
      <ElButton
        v-if="step === 'verify_identity'"
        type="primary"
        :disabled="verifyingIdentity"
        :aria-busy="verifyingIdentity"
        @click="verifyIdentity"
      >
        {{ t('pages.system.accountCenter.security.email.dialog.next') }}
      </ElButton>
      <ElButton
        v-else
        type="primary"
        :disabled="submitting"
        :aria-busy="submitting"
        @click="submit"
      >
        {{ t('common.confirm') }}
      </ElButton>
    </template>
  </ElDialog>
</template>
