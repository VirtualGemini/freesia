<!-- 验证码登录页：验证码表单（仅邮箱） -->
<template>
  <div class="flex w-full h-screen">
    <LoginLeftView />

    <div class="relative flex-1">
      <AuthTopBar />

      <div class="auth-right-wrap">
        <div class="form">
          <AuthLoggedInGuard>
            <h3 class="title">{{ $t('login.code.emailTitle') }}</h3>
            <p v-if="loadingConfig" role="status">{{ $t('common.loading') }}</p>
            <ElButton v-else-if="configFailed" link type="primary" @click="loadConfig">{{
              $t('login.accessRetry')
            }}</ElButton>
            <p v-else-if="!config?.loginMethods.includes('email_code')" class="sub-title">{{
              $t('login.code.disabled')
            }}</p>
            <p v-else class="sub-title">{{ $t('login.code.subTitle') }}</p>

            <ElForm
              v-if="config?.loginMethods.includes('email_code')"
              ref="formRef"
              :model="formData"
              :rules="rules"
              :key="formKey"
              @keyup.enter="handleSubmit"
              style="margin-top: 25px"
            >
              <ElFormItem prop="email">
                <ElInput
                  class="custom-height"
                  v-model.trim="formData.email"
                  :placeholder="$t('login.placeholder.email')"
                />
              </ElFormItem>

              <ElFormItem prop="code">
                <div class="flex gap-3 w-full">
                  <ElInput
                    class="custom-height flex-1"
                    v-model.trim="formData.code"
                    :placeholder="$t('login.placeholder.code')"
                  />
                  <ElButton
                    class="custom-height code-send-btn"
                    :disabled="countdown > 0 || sendingCode"
                    :aria-busy="sendingCode"
                    @click="handleSendCode"
                  >
                    {{ countdown > 0 ? `${countdown}s` : $t('login.code.sendBtn') }}
                  </ElButton>
                </div>
              </ElFormItem>

              <div style="margin-top: 30px">
                <ElButton
                  class="w-full custom-height"
                  type="primary"
                  @click="handleSubmit"
                  :disabled="loading"
                  :aria-busy="loading"
                  v-ripple
                >
                  {{ $t('login.btnText') }}
                </ElButton>
              </div>
            </ElForm>
            <div class="mt-5 text-sm">
              <RouterLink
                class="text-theme"
                :to="{ name: 'Login', query: { redirect: route.query.redirect } }"
                >{{ $t('login.passwordLogin') }}</RouterLink
              >
            </div>
          </AuthLoggedInGuard>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import type { FormInstance, FormRules } from 'element-plus'
  import { fetchSendLoginCode, fetchLoginByCode } from '@/api/auth'
  import { useUserStore } from '@/store/modules/user'
  import { HttpError } from '@/utils/http/error'
  import { logger, logText } from '@/utils/sys/logger'
  import { completeLogin } from '../shared/completeLogin'

  import { useAccessConfig } from '../shared/useAccessConfig'
  const { config, loadingConfig, configFailed, loadConfig } = useAccessConfig()
  defineOptions({ name: 'CodeLogin' })

  const { t, locale } = useI18n()
  const router = useRouter()
  const route = useRoute()
  const userStore = useUserStore()

  const formRef = ref<FormInstance>()
  const formKey = ref(0)
  const loading = ref(false)
  const sendingCode = ref(false)
  const countdown = ref(0)
  const timer = ref<number | null>(null)

  const formData = reactive({
    email: '',
    code: ''
  })

  watch(locale, () => {
    formKey.value++
  })

  const emailRegex = /^[\w.+-]+@[\w-]+\.[\w.-]+$/

  const rules = computed<FormRules>(() => ({
    email: [
      {
        required: true,
        message: t('login.validation.email'),
        trigger: 'blur'
      },
      {
        validator: (_rule, value, callback) => {
          if (!value) return callback()
          if (!emailRegex.test(value)) {
            return callback(new Error(t('login.code.emailInvalid')))
          }
          callback()
        },
        trigger: 'blur'
      }
    ],
    code: [{ required: true, pattern: /^\d{6}$/, message: t('login.sixDigits'), trigger: 'blur' }]
  }))

  const startCountdown = () => {
    countdown.value = 60
    timer.value = window.setInterval(() => {
      countdown.value -= 1
      if (countdown.value <= 0 && timer.value) {
        window.clearInterval(timer.value)
        timer.value = null
      }
    }, 1000)
  }

  const handleSendCode = async () => {
    if (sendingCode.value || countdown.value > 0 || !formRef.value) return
    sendingCode.value = true
    try {
      const valid = await formRef.value.validateField('email').catch(() => false)
      if (!valid) return

      await fetchSendLoginCode({ email: formData.email })
      ElMessage.info(
        locale.value === 'en'
          ? 'If you can sign in with this email address, check your inbox for a code.'
          : '如果这个邮箱可以用于登录，请查收验证码。'
      )
      startCountdown()
    } catch (error) {
      if (!(error instanceof HttpError)) {
        logger.error('codeSend', error)
      }
    } finally {
      sendingCode.value = false
    }
  }

  const handleSubmit = async () => {
    if (loading.value || !formRef.value) return
    loading.value = true
    try {
      const valid = await formRef.value.validate().catch(() => false)
      if (!valid) return

      const response = await fetchLoginByCode({
        email: formData.email,
        code: formData.code
      })

      const { token } = response

      if (!token) {
        throw new Error(logText('sessionResponseUnknown'))
      }

      await completeLogin({
        accountStore: userStore,
        token,
        redirect: route.query.redirect as string | undefined,
        router,
        successTitle: t('login.success.title'),
        successMessage: t('login.success.message')
      })
    } catch (error) {
      if (!(error instanceof HttpError)) {
        logger.error('codeLogin', error)
      }
    } finally {
      loading.value = false
    }
  }

  onBeforeUnmount(() => {
    if (timer.value) {
      window.clearInterval(timer.value)
    }
  })
</script>

<style scoped>
  @import '../login/style.css';
</style>
