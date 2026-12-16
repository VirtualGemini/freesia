<template>
  <div class="flex w-full h-screen">
    <LoginLeftView />

    <div class="relative flex-1">
      <AuthTopBar />

      <div class="auth-right-wrap">
        <div class="form">
          <AuthLoggedInGuard>
            <h3 class="title">{{ $t('forgetPassword.title') }}</h3>
            <p class="sub-title">{{ $t('forgetPassword.subTitle') }}</p>

            <div v-if="!available" class="mt-7.5 text-sm">
              <span v-if="loadingConfig" role="status">{{ $t('common.loading') }}</span>
              <ElButton v-else-if="configFailed" link type="primary" @click="loadConfig">
                {{ $t('login.accessRetry') }}
              </ElButton>
              <ElButton class="w-full custom-height mt-5" plain @click="toLogin">
                {{ $t('forgetPassword.backBtnText') }}
              </ElButton>
            </div>
            <ElForm
              v-else
              ref="formRef"
              :model="formData"
              :rules="rules"
              label-position="top"
              class="mt-7.5"
            >
              <ElFormItem prop="email">
                <ElInput
                  class="custom-height"
                  v-model.trim="formData.email"
                  :placeholder="$t('forgetPassword.placeholder')"
                />
              </ElFormItem>

              <ElFormItem prop="code">
                <div class="flex gap-3 w-full">
                  <ElInput
                    class="custom-height flex-1"
                    v-model.trim="formData.code"
                    :placeholder="$t('forgetPassword.codePlaceholder')"
                  />
                  <ElButton
                    class="custom-height code-send-btn"
                    :disabled="sendingCode || loading"
                    :aria-busy="sendingCode"
                    @click="sendCode"
                  >
                    {{
                      countdown > 0
                        ? $t('forgetPassword.resend', { seconds: countdown })
                        : $t('forgetPassword.sendCodeBtnText')
                    }}
                  </ElButton>
                </div>
              </ElFormItem>

              <ElFormItem prop="newPassword">
                <ElInput
                  class="custom-height"
                  v-model="formData.newPassword"
                  autocomplete="new-password"
                  :placeholder="$t('forgetPassword.newPasswordPlaceholder')"
                  type="password"
                  show-password
                />
              </ElFormItem>

              <ElFormItem prop="confirmPassword">
                <ElInput
                  class="custom-height"
                  v-model="formData.confirmPassword"
                  autocomplete="new-password"
                  :placeholder="$t('forgetPassword.confirmPasswordPlaceholder')"
                  type="password"
                  show-password
                  @keyup.enter="resetPassword"
                />
              </ElFormItem>

              <div style="margin-top: 15px">
                <ElButton
                  class="w-full custom-height"
                  type="primary"
                  @click="resetPassword"
                  :disabled="loading || sendingCode"
                  :aria-busy="loading"
                  v-ripple
                >
                  {{ $t('forgetPassword.submitBtnText') }}
                </ElButton>
              </div>

              <div style="margin-top: 15px">
                <ElButton class="w-full custom-height" plain @click="toLogin">
                  {{ $t('forgetPassword.backBtnText') }}
                </ElButton>
              </div>
            </ElForm>
          </AuthLoggedInGuard>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import type { FormInstance, FormRules } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { useAccessConfig } from '../shared/useAccessConfig'
  import { fetchResetPassword, fetchSendResetPasswordCode } from '@/api/auth'

  defineOptions({ name: 'ForgetPassword' })

  const router = useRouter()
  const { t } = useI18n()
  const formRef = ref<FormInstance>()
  const loading = ref(false)
  const sendingCode = ref(false)
  const countdown = ref(0)
  const timer = ref<number | null>(null)
  let disposed = false

  const { config, loadingConfig, configFailed, loadConfig } = useAccessConfig()
  const available = computed(() => config.value?.forgotPasswordEnabled)
  watch(available, (enabled) => {
    if (enabled === false && router.currentRoute.value.name === 'ForgetPassword') {
      ElMessage.warning(t('forgetPassword.disabled'))
      router.replace({ name: 'Login' })
    }
  })

  const formData = reactive({
    email: '',
    code: '',
    newPassword: '',
    confirmPassword: ''
  })

  const rules = computed<FormRules>(() => ({
    email: [
      { required: true, message: t('forgetPassword.placeholder'), trigger: 'blur' },
      { type: 'email', message: t('forgetPassword.emailInvalid'), trigger: 'blur' }
    ],
    code: [{ required: true, pattern: /^\d{6}$/, message: t('login.sixDigits'), trigger: 'blur' }],
    newPassword: [
      {
        required: true,
        whitespace: true,
        message: t('forgetPassword.newPasswordPlaceholder'),
        trigger: 'blur'
      }
    ],
    confirmPassword: [
      { required: true, message: t('forgetPassword.confirmPasswordPlaceholder'), trigger: 'blur' }
    ]
  }))

  const startCountdown = () => {
    if (timer.value !== null) window.clearInterval(timer.value)
    countdown.value = 60
    timer.value = window.setInterval(() => {
      countdown.value -= 1
      if (countdown.value <= 0 && timer.value) {
        window.clearInterval(timer.value)
        timer.value = null
      }
    }, 1000)
  }

  const sendCode = async () => {
    if (!available.value || loading.value || sendingCode.value) return
    sendingCode.value = true
    try {
      if (!(await formRef.value?.validateField('email').catch(() => false))) return
      await fetchSendResetPasswordCode({ email: formData.email })
      if (disposed) return
      ElMessage.success(t('forgetPassword.codeSent'))
      startCountdown()
    } catch {
      // The request layer reports the outcome. Do not automatically resend.
    } finally {
      sendingCode.value = false
    }
  }

  const resetPassword = async () => {
    if (!available.value || sendingCode.value || loading.value || !formRef.value) return
    loading.value = true

    try {
      // 表单校验失败属正常交互，直接返回，不进入下方请求流程
      const valid = await formRef.value.validate().catch(() => false)
      if (!valid) return

      if (formData.newPassword !== formData.confirmPassword) {
        ElMessage.warning(t('forgetPassword.passwordMismatch'))
        return
      }
      const result = await fetchResetPassword({
        email: formData.email,
        code: formData.code,
        newPassword: formData.newPassword,
        confirmPassword: formData.confirmPassword
      })
      if (disposed) return
      if (result.notification === 'SMTP_ACCEPTED')
        ElMessage.success(t('forgetPassword.resetSuccess'))
      else ElMessage.warning(t('forgetPassword.noticeUnconfirmed'))
      toLogin()
    } catch {
      // Leave the input intact and never replay an unconfirmed reset.
    } finally {
      loading.value = false
    }
  }

  const toLogin = () => {
    router.push({ name: 'Login' })
  }

  onBeforeUnmount(() => {
    disposed = true
    if (timer.value) {
      window.clearInterval(timer.value)
    }
  })
</script>

<style scoped>
  @import '../login/style.css';
</style>
