<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { computed, reactive, ref } from 'vue'
  import type { FormInstance, FormRules } from 'element-plus'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { fetchSendMfaEmailCode, fetchChangePersonalPassword } from '@/api/security'
  import { useAccountStore } from '@/store/modules/user'
  import { useSecurityDialog } from './useSecurityDialog'
  import { logger } from '@/utils/sys/logger'
  import { changeFeedback, sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'

  type MfaType = 'email' | 'totp'

  const props = defineProps<{
    visible: boolean
    emailMfaEnabled: boolean
    totpMfaEnabled: boolean
  }>()

  const emit = defineEmits<{
    (e: 'update:visible', value: boolean): void
    (e: 'success'): void
  }>()

  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const account = useAccountStore()
  const passwordFormRef = ref<FormInstance>()
  const mfaFormRef = ref<FormInstance>()
  const activeTab = ref<'password' | 'mfa'>('password')
  const mfaType = ref<MfaType>('totp')
  const cooldown = ref(0)
  const sendingCode = ref(false)
  const submitting = ref(false)

  const passwordForm = reactive({
    currentPassword: '',
    newPassword: '',
    confirmPassword: ''
  })

  const mfaForm = reactive({
    emailCode: '',
    totpCode: ''
  })

  const dialogVisible = computed({
    get: () => props.visible,
    set: (v) => {
      if (!submitting.value) emit('update:visible', v)
    }
  })

  const hasMfa = computed(() => props.emailMfaEnabled || props.totpMfaEnabled)
  const mfaOptions = computed(() => {
    const options: Array<{ value: MfaType; label: string }> = []
    if (props.totpMfaEnabled) {
      options.push({
        value: 'totp',
        label: t('pages.system.accountCenter.security.passwordReset.mfa.totp')
      })
    }
    if (props.emailMfaEnabled) {
      options.push({
        value: 'email',
        label: t('pages.system.accountCenter.security.passwordReset.mfa.email')
      })
    }
    return options
  })

  const passwordRules: FormRules = {
    currentPassword: [
      {
        required: true,
        whitespace: true,
        message: t('security.passwordRequired'),
        trigger: 'blur'
      }
    ],
    newPassword: [
      {
        required: true,
        message: t('pages.system.accountCenter.password.validation.newPasswordRequired'),
        trigger: 'blur'
      }
    ],
    confirmPassword: [
      {
        required: true,
        message: t('pages.system.accountCenter.password.validation.confirmPasswordRequired'),
        trigger: 'blur'
      },
      {
        validator: (_rule, value, callback) => {
          if (value !== passwordForm.newPassword) {
            callback(
              new Error(t('pages.system.accountCenter.password.validation.passwordMismatch'))
            )
            return
          }
          callback()
        },
        trigger: 'blur'
      }
    ]
  }
  const activePasswordRules = useOverlayRules(() => props.visible, passwordRules)

  const mfaRules = computed<FormRules>(() => ({
    emailCode: [
      {
        required: hasMfa.value && mfaType.value === 'email',
        pattern: sixDigits,
        message: t('security.codeFormat'),
        trigger: 'blur'
      }
    ],
    totpCode: [
      {
        required: hasMfa.value && mfaType.value === 'totp',
        pattern: sixDigits,
        message: t('security.totpFormat'),
        trigger: 'blur'
      }
    ]
  }))
  const activeMfaRules = useOverlayRules(() => props.visible, mfaRules)

  let cooldownTimer: number | undefined

  const clearCooldownTimer = () => {
    if (cooldownTimer) {
      window.clearInterval(cooldownTimer)
      cooldownTimer = undefined
    }
  }

  const startCooldown = () => {
    cooldown.value = 60
    clearCooldownTimer()
    cooldownTimer = window.setInterval(() => {
      cooldown.value -= 1
      if (cooldown.value <= 0) {
        clearCooldownTimer()
      }
    }, 1000)
  }

  const resetForms = () => {
    submitting.value = false
    sendingCode.value = false
    if (props.visible) {
      activeTab.value = 'password'
      mfaType.value = props.totpMfaEnabled ? 'totp' : 'email'
    }
    cooldown.value = 0
    passwordForm.currentPassword = ''
    passwordForm.newPassword = ''
    passwordForm.confirmPassword = ''
    mfaForm.emailCode = ''
    mfaForm.totpCode = ''
    passwordFormRef.value?.clearValidate()
    mfaFormRef.value?.clearValidate()
  }

  const lifetime = useSecurityDialog(
    () => props.visible,
    resetForms,
    () => emit('update:visible', false),
    clearCooldownTimer
  )

  const sendEmailCode = async () => {
    if (sendingCode.value || cooldown.value > 0) return
    const owner = lifetime.capture()
    sendingCode.value = true
    try {
      await fetchSendMfaEmailCode('PASSWORD_CHANGE')
      if (!lifetime.current(owner)) return
      ElMessage.success(t('pages.system.accountCenter.security.mfa.email.codeSent'))
      startCooldown()
    } finally {
      if (lifetime.current(owner)) sendingCode.value = false
    }
  }

  const submit = async () => {
    if (submitting.value) return
    const owner = lifetime.capture()
    submitting.value = true
    try {
      const passwordValid = await passwordFormRef.value?.validate().catch(() => false)
      if (!passwordValid) {
        activeTab.value = 'password'
        return
      }

      let mfaValid = true
      if (hasMfa.value) {
        mfaValid = Boolean(await mfaFormRef.value?.validate().catch(() => false))
        if (!mfaValid) {
          activeTab.value = 'mfa'
          return
        }
      }

      const result = await fetchChangePersonalPassword({
        currentPassword: passwordForm.currentPassword,
        newPassword: passwordForm.newPassword,
        confirmPassword: passwordForm.confirmPassword,
        factor: hasMfa.value ? mfaType.value : undefined,
        code: hasMfa.value
          ? mfaType.value === 'email'
            ? mfaForm.emailCode.trim()
            : mfaForm.totpCode.trim()
          : undefined
      })
      if (!lifetime.current(owner)) return
      const feedback = changeFeedback(
        'password',
        result.notification,
        'pages.system.accountCenter.messages.passwordUpdateSuccess'
      )
      if (feedback.type === 'warning') logger.error('noticeFailed', feedback.reason)
      ElMessage[feedback.type](t(feedback.key))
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
    :title="t('pages.system.accountCenter.security.passwordReset.title')"
    width="520px"
    align-center
    :lock-scroll="false"
    :before-close="() => (dialogVisible = false)"
    @closed="lifetime.closed"
  >
    <ElTabs v-if="hasMfa" v-model="activeTab" class="mb-4">
      <ElTabPane
        :label="t('pages.system.accountCenter.security.passwordReset.tabs.password')"
        name="password"
      />
      <ElTabPane
        :label="t('pages.system.accountCenter.security.passwordReset.tabs.mfa')"
        name="mfa"
      />
    </ElTabs>

    <ElForm
      v-show="activeTab === 'password'"
      ref="passwordFormRef"
      :model="passwordForm"
      :rules="activePasswordRules"
      :validate-on-rule-change="false"
      label-position="top"
    >
      <ElFormItem
        :label="t('pages.system.accountCenter.password.fields.currentPassword')"
        prop="currentPassword"
      >
        <ElInput v-model="passwordForm.currentPassword" type="password" show-password />
      </ElFormItem>
      <ElFormItem
        :label="t('pages.system.accountCenter.password.fields.newPassword')"
        prop="newPassword"
      >
        <ElInput v-model="passwordForm.newPassword" type="password" show-password />
      </ElFormItem>
      <ElFormItem
        :label="t('pages.system.accountCenter.password.fields.confirmPassword')"
        prop="confirmPassword"
      >
        <ElInput v-model="passwordForm.confirmPassword" type="password" show-password />
      </ElFormItem>
    </ElForm>

    <div v-if="hasMfa" v-show="activeTab === 'mfa'" class="mfa-verification">
      <ElForm
        ref="mfaFormRef"
        :model="mfaForm"
        :rules="activeMfaRules"
        :validate-on-rule-change="false"
        label-position="top"
      >
        <ElFormItem
          v-if="mfaOptions.length > 1"
          :label="t('pages.system.accountCenter.security.passwordReset.mfa.type')"
        >
          <ElRadioGroup v-model="mfaType">
            <ElRadioButton v-for="option in mfaOptions" :key="option.value" :label="option.value">
              {{ option.label }}
            </ElRadioButton>
          </ElRadioGroup>
        </ElFormItem>

        <ElFormItem
          v-if="mfaType === 'totp'"
          :label="t('pages.system.accountCenter.security.passwordReset.mfa.totpCode')"
          prop="totpCode"
        >
          <ElInput
            v-model="mfaForm.totpCode"
            :placeholder="
              t('pages.system.accountCenter.security.passwordReset.mfa.totpPlaceholder')
            "
            inputmode="numeric"
          />
        </ElFormItem>

        <ElFormItem
          v-if="mfaType === 'email'"
          :label="t('pages.system.accountCenter.security.passwordReset.mfa.emailCode')"
          prop="emailCode"
        >
          <div class="flex w-full gap-2">
            <ElInput
              v-model="mfaForm.emailCode"
              :placeholder="
                t('pages.system.accountCenter.security.passwordReset.mfa.emailPlaceholder')
              "
              inputmode="numeric"
            />
            <ElButton
              class="code-send-btn"
              :disabled="cooldown > 0 || sendingCode"
              :aria-busy="sendingCode"
              @click="sendEmailCode"
            >
              {{
                cooldown > 0
                  ? `${cooldown}s`
                  : t('pages.system.accountCenter.security.passwordReset.mfa.sendEmailCode')
              }}
            </ElButton>
          </div>
        </ElFormItem>
      </ElForm>
    </div>

    <template #footer>
      <ElButton :disabled="submitting" @click="dialogVisible = false">{{
        t('common.cancel')
      }}</ElButton>
      <ElButton type="primary" :disabled="submitting" :aria-busy="submitting" @click="submit">
        {{ t('common.confirm') }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<style scoped>
  .mfa-verification {
    margin-top: 0;
  }
</style>
