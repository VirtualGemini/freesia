<!-- 登录页面 -->
<template>
  <div class="flex flex-col min-h-dvh" :class="{ 'login-preview': preview }">
    <div class="flex w-full flex-1 min-h-[650px]">
      <LoginLeftView
        :brand="preview?.values"
        :dark="preview?.dark"
        :toggle-theme="preview?.toggleTheme"
        class="!h-auto"
      />

      <div class="relative flex-1">
        <AuthTopBar
          :brand="preview?.values"
          :dark="preview?.dark"
          :toggle-theme="preview?.toggleTheme"
        />

        <div class="auth-right-wrap" :inert="!!preview || undefined">
          <div class="form">
            <AuthLoggedInGuard :preview="!!preview">
              <h3 class="title">{{ $t('login.title') }}</h3>
              <p class="sub-title">{{
                $t(
                  config && !config.loginMethods.includes('password')
                    ? 'login.ownerOnly'
                    : 'login.subTitle'
                )
              }}</p>
              <ElForm
                ref="formRef"
                :model="formData"
                :rules="rules"
                :validate-on-rule-change="false"
                @keyup.enter="handleSubmit"
                style="margin-top: 25px"
              >
                <ElFormItem prop="username">
                  <ElInput
                    class="custom-height"
                    :placeholder="$t('login.placeholder.username')"
                    v-model.trim="formData.username"
                  />
                </ElFormItem>
                <ElFormItem prop="password">
                  <ElInput
                    class="custom-height"
                    :placeholder="$t('login.placeholder.password')"
                    v-model="formData.password"
                    type="password"
                    autocomplete="off"
                    show-password
                  />
                </ElFormItem>

                <!-- 推拽验证 -->
                <div class="relative pb-5 mt-6">
                  <div
                    class="relative z-[2] overflow-hidden select-none rounded-lg border border-transparent tad-300"
                    :class="{ '!border-[#FF4E4F]': !isPassing && isClickPass }"
                  >
                    <FreesiaDragVerify
                      ref="dragVerify"
                      v-model:value="isPassing"
                      :text="$t('login.sliderText')"
                      textColor="var(--freesia-gray-700)"
                      :successText="$t('login.sliderSuccessText')"
                      progressBarBg="var(--main-color)"
                      :background="isDark ? '#26272F' : '#F1F1F4'"
                      handlerBg="var(--default-box-color)"
                    />
                  </div>
                  <p
                    class="absolute top-0 z-[1] px-px mt-2 text-xs text-[#f56c6c] tad-300"
                    :class="{ 'translate-y-10': !isPassing && isClickPass }"
                  >
                    {{ $t('login.placeholder.slider') }}
                  </p>
                </div>

                <div class="flex-cb mt-2 text-sm">
                  <ElCheckbox v-model="rememberAccount" :disabled="loading">
                    {{ $t('login.rememberAccount') }}
                  </ElCheckbox>
                  <RouterLink class="text-theme" :to="{ name: 'ForgetPassword' }">{{
                    $t('login.forgetPwd')
                  }}</RouterLink>
                </div>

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

                <div class="mt-5 min-h-5 flex-cb text-sm text-gray-600">
                  <ElButton v-if="configFailed" link type="primary" @click="loadConfig">
                    {{ $t('login.accessRetry') }}
                  </ElButton>
                  <RouterLink
                    v-else-if="config?.loginMethods.includes('email_code')"
                    class="text-theme"
                    :to="{ name: 'CodeLogin', query: { redirect: route.query.redirect } }"
                    >{{ $t('login.emailCodeLogin') }}</RouterLink
                  >
                </div>
              </ElForm>
            </AuthLoggedInGuard>
          </div>
        </div>
      </div>
    </div>
    <BrandFooter :draft="preview?.values" :inert="!!preview || undefined" />
  </div>
</template>

<script setup lang="ts">
  import { useUserStore } from '@/store/modules/user'
  import { useI18n } from 'vue-i18n'
  import { HttpError } from '@/utils/http/error'
  import { logger, logText } from '@/utils/sys/logger'
  import { fetchLogin } from '@/api/auth'
  import type { FormInstance, FormRules } from 'element-plus'
  import { useSettingStore } from '@/store/modules/setting'
  import { useAccessConfig } from '../shared/useAccessConfig'
  import { completeLogin } from '../shared/completeLogin'
  import { grantAuthRouteAccess } from '../shared/routeAccess'
  import { readRememberedAccount, setRememberedAccount } from '../shared/rememberedAccount'
  import { mfaNotice, pendingMfa } from '../shared/pendingMfa'
  import type { BrandValues } from '@/config/product'

  defineOptions({ name: 'Login' })

  const props = defineProps<{
    preview?: { values: BrandValues; dark: boolean; toggleTheme: () => void }
  }>()
  const settingStore = useSettingStore()
  const { isDark: userDark } = storeToRefs(settingStore)
  const isDark = computed(() => props.preview?.dark ?? userDark.value)
  const { t, locale } = useI18n()

  const { config, configFailed, loadConfig } = useAccessConfig()

  const dragVerify = ref()

  const userStore = useUserStore()
  const router = useRouter()
  const route = useRoute()
  const isPassing = ref(false)
  const isClickPass = ref(false)
  const formRef = ref<FormInstance>()
  watch(locale, () => formRef.value?.clearValidate())

  const formData = reactive({
    username: props.preview ? '' : readRememberedAccount(),
    password: ''
  })

  const rememberAccount = ref(Boolean(formData.username))
  watch(rememberAccount, (remember) => {
    if (!props.preview && !remember) setRememberedAccount('')
  })

  const rules = computed<FormRules>(() => ({
    username: [{ required: true, message: t('login.validation.username'), trigger: 'blur' }],
    password: [{ required: true, message: t('login.validation.password'), trigger: 'blur' }]
  }))

  const loading = ref(false)
  onMounted(() => {
    if (props.preview) return
    const reason = mfaNotice.value
    if (!reason) return
    mfaNotice.value = null
    ElMessage.warning(t(`login.mfaChallenge.${reason}`))
  })

  onBeforeUnmount(() => {
    formData.password = ''
  })

  // 登录
  const handleSubmit = async () => {
    if (props.preview || loading.value || !formRef.value) return
    loading.value = true

    try {
      // 表单验证（失败不抛出，避免校验对象进入下方 catch）
      const valid = await formRef.value.validate().catch(() => false)
      if (!valid) return

      // 拖拽验证
      if (!isPassing.value) {
        isClickPass.value = true
        return
      }

      // 登录请求
      const { username, password } = formData
      const accountToRemember = rememberAccount.value ? username : undefined

      const response = await fetchLogin({
        userName: username,
        password
      })

      const { token, mfaChallenge } = response

      if (mfaChallenge) {
        pendingMfa.value = {
          ...response,
          accountToRemember,
          expiresAt: Date.now() + (response.expiresInSeconds ?? 0) * 1000
        }
        formData.password = ''
        grantAuthRouteAccess('MfaChallenge')
        router.push({
          name: 'MfaChallenge',
          query: {
            redirect: route.query.redirect as string | undefined
          }
        })
        return
      }

      // 验证token
      if (!token) {
        throw new Error(logText('sessionResponseUnknown'))
      }

      await completeLogin({
        accountStore: userStore,
        accountToRemember,
        token,
        redirect: route.query.redirect as string | undefined,
        router,
        successTitle: t('login.success.title'),
        successMessage: t('login.success.message')
      })
    } catch (error) {
      // HttpError 已由 HTTP 层统一提示与记录；此处仅兜底记录非预期的代码异常
      if (!(error instanceof HttpError)) {
        logger.error('loginUnexpected', error)
      }
    } finally {
      loading.value = false
      resetDragVerify()
    }
  }

  // 滑块只控制提交交互；后端账号＋来源限制才是防刷边界
  const resetDragVerify = () => {
    dragVerify.value?.reset()
  }
</script>

<style scoped>
  @import './style.css';

  /* Breakpoint changes must not replay the sign-in entrance animations. */
  .login-preview :deep(.login-left-view *),
  .login-preview .auth-right-wrap {
    animation-duration: 0s !important;
    animation-delay: 0s !important;
  }
</style>
