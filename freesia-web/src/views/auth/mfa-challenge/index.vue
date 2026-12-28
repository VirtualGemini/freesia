<!-- 登录虚拟 MFA 设备验证页：邮箱二次验证码 / TOTP 动态口令 -->
<template>
  <div class="flex flex-col min-h-dvh">
    <div class="flex w-full flex-1 min-h-[650px]">
      <LoginLeftView class="!h-auto" />

      <div class="relative flex-1">
        <AuthTopBar />

        <div class="auth-right-wrap">
          <div ref="challengePanel" class="form">
            <AuthLoggedInGuard>
              <h3 class="title">{{ $t('login.mfaChallenge.title') }}</h3>
              <p class="sub-title">
                {{ subTitleText }}
              </p>

              <ElForm
                ref="formRef"
                :model="formData"
                :rules="rules"
                :validate-on-rule-change="false"
                @submit.prevent
                @keyup.enter="handleSubmit"
                style="margin-top: 25px"
              >
                <ElFormItem>
                  <ElRadioGroup v-model="factor" :disabled="loading">
                    <ElRadioButton v-for="method in methods" :key="method" :value="method">{{
                      factorLabel(method)
                    }}</ElRadioButton>
                  </ElRadioGroup>
                </ElFormItem>
                <ElFormItem :key="factor" prop="code">
                  <div class="flex gap-3 w-full">
                    <ElInput
                      class="custom-height flex-1"
                      v-model.trim="formData.code"
                      :placeholder="codePlaceholder"
                      :maxlength="factor === 'recovery' ? 9 : undefined"
                    />
                    <ElButton
                      v-if="factor === 'email'"
                      class="custom-height code-send-btn"
                      :disabled="countdown > 0 || sendingCode || loading"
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

                <div class="mt-5 flex-cb text-sm text-g-600">
                  <RouterLink class="text-theme" :to="loginRoute">
                    {{ $t('login.mfaChallenge.backToLogin') }}
                  </RouterLink>
                </div>
              </ElForm>
            </AuthLoggedInGuard>
          </div>
        </div>
      </div>
    </div>
    <BrandFooter />
  </div>
</template>

<script setup lang="ts">
  import { useEventListener } from '@vueuse/core'
  import { useI18n } from 'vue-i18n'
  import type { FormInstance, FormRules } from 'element-plus'
  import { fetchSendMfaChallengeCode, fetchVerifyMfaChallenge } from '@/api/auth'
  import { useUserStore } from '@/store/modules/user'
  import { HttpError, showError } from '@/utils/http/error'
  import { logger, logText } from '@/utils/sys/logger'
  import { completeLogin } from '../shared/completeLogin'
  import { mfaNotice, pendingMfa, type MfaNotice } from '../shared/pendingMfa'
  import { subscribeBrowserSession } from '@/utils/http/browser-session'

  defineOptions({ name: 'MfaChallenge' })

  const { t, locale } = useI18n()
  const router = useRouter()
  const route = useRoute()
  const userStore = useUserStore()

  const challengePanel = ref<HTMLElement>()
  const formRef = ref<FormInstance>()
  watch(locale, () => formRef.value?.clearValidate())
  const loading = ref(false)
  const sendingCode = ref(false)
  const countdown = ref(0)
  const timer = ref<number | null>(null)

  const pending = pendingMfa.value
  const challenge = pending?.mfaChallenge || ''
  const loginRoute = { name: 'Login', query: { redirect: route.query.redirect } }
  let finished = false
  const target = ref(pending?.mfaEmailMasked || '')
  const methods = ref(pending?.mfaMethods || [])
  const factor = ref<'totp' | 'email' | 'recovery'>(methods.value[0] || 'totp')
  const totpDigits = 6
  const isTotp = computed(() => factor.value === 'totp')
  const factorLabel = (value: string) => {
    const labels =
      locale.value === 'en'
        ? { totp: 'Authenticator', email: 'Email', recovery: 'Recovery code' }
        : { totp: '动态码', email: '邮箱验证码', recovery: '恢复码' }
    return labels[value as keyof typeof labels]
  }

  const subTitleText = computed(() => {
    if (factor.value === 'recovery')
      return locale.value === 'en'
        ? 'Enter an unused recovery code. You can still use your authenticator next time.'
        : '请输入一个未用过的恢复码。下次登录仍可使用原来的验证器。'
    if (isTotp.value) {
      return t('login.mfaChallenge.totpSubTitle', { digits: totpDigits })
    }
    return target.value
      ? t('login.mfaChallenge.subTitleWithTarget', { target: target.value })
      : t('login.mfaChallenge.subTitle')
  })

  const codePlaceholder = computed(() =>
    factor.value === 'recovery'
      ? 'XXXX-XXXX'
      : isTotp.value
        ? t('login.mfaChallenge.totpPlaceholder', { digits: totpDigits })
        : t('login.placeholder.code')
  )

  const formData = reactive({
    code: ''
  })

  watch(factor, () => {
    formData.code = ''
  })

  const rules = computed<FormRules>(() => ({
    code: [
      factor.value === 'recovery'
        ? { required: true, message: t('login.mfaChallenge.recoveryRequired'), trigger: 'blur' }
        : {
            required: true,
            pattern: /^\d{6}$/,
            message: t(factor.value === 'totp' ? 'login.authenticatorDigits' : 'login.sixDigits'),
            trigger: 'blur'
          }
    ]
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

  const finish = () => {
    finished = true
    if (pendingMfa.value === pending) pendingMfa.value = null
    formData.code = ''
    if (timer.value !== null) window.clearInterval(timer.value)
  }

  const returnToLogin = (reason: MfaNotice) => {
    if (finished) return
    finish()
    mfaNotice.value = reason
    void router.replace(loginRoute)
  }

  const ensureChallenge = () => {
    if (finished) return false
    if (!challenge || !pending?.expiresAt) returnToLogin('missingChallenge')
    else if (Date.now() >= pending.expiresAt) returnToLogin('timeout')
    return !finished
  }

  // Idle expiry must not navigate. Block the first stale form action, including method changes.
  useEventListener(
    challengePanel,
    ['click', 'input'],
    (event) => {
      if (loading.value || ensureChallenge()) return
      event.preventDefault()
      event.stopPropagation()
    },
    { capture: true }
  )

  const handleFailure = (error: unknown, action: 'mfaSend' | 'mfaVerify') => {
    if (!ensureChallenge()) return
    if (error instanceof HttpError) {
      if (error.code === 10101) returnToLogin('missingChallenge')
      else showError(error)
    } else logger.error(action, error)
  }

  const handleSendCode = async () => {
    if (loading.value || sendingCode.value || countdown.value > 0) return
    if (!ensureChallenge()) return
    sendingCode.value = true
    try {
      await fetchSendMfaChallengeCode({ challenge })
      if (loading.value || !ensureChallenge()) return
      ElMessage.success(t('login.code.sent'))
      startCountdown()
    } catch (error) {
      if (!loading.value) handleFailure(error, 'mfaSend')
    } finally {
      sendingCode.value = false
    }
  }

  const handleSubmit = async () => {
    if (loading.value || !formRef.value) return
    if (!ensureChallenge()) return
    loading.value = true
    try {
      const valid = await formRef.value.validate().catch(() => false)
      if (!valid || !ensureChallenge()) return

      const { token } = await fetchVerifyMfaChallenge({
        challenge,
        factor: factor.value,
        code: formData.code
      })

      if (finished) return
      if (!token) {
        throw new Error(logText('sessionResponseUnknown'))
      }

      finish()
      await completeLogin({
        accountStore: userStore,
        accountToRemember: pending?.accountToRemember,
        token,
        redirect: route.query.redirect as string | undefined,
        router,
        successTitle: t('login.success.title'),
        successMessage: t('login.success.message')
      })
    } catch (error) {
      if (!finished) handleFailure(error, 'mfaVerify')
      else if (!(error instanceof HttpError)) logger.error('mfaVerify', error)
    } finally {
      loading.value = false
    }
  }

  onMounted(() => {
    ensureChallenge()
  })

  const unsubscribe = subscribeBrowserSession((event) => {
    if (event.peer) returnToLogin('sessionChanged')
  })
  onBeforeUnmount(() => {
    unsubscribe()
    finish()
  })
</script>

<style scoped>
  @import '../login/style.css';
</style>
