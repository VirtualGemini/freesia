<!-- 登录页面 -->
<template>
  <div class="flex w-full h-screen">
    <LoginLeftView />

    <div class="relative flex-1">
      <AuthTopBar />

      <div class="auth-right-wrap">
        <div class="form">
          <AuthLoggedInGuard>
            <h3 class="title">{{ $t('login.title') }}</h3>
            <p class="sub-title">{{ $t('login.subTitle') }}</p>
            <ElForm
              ref="formRef"
              :model="formData"
              :rules="rules"
              :key="formKey"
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
                <span v-if="loadingConfig" role="status">{{ $t('common.loading') }}</span>
                <ElButton v-else-if="configFailed" link type="primary" @click="loadConfig">
                  {{ $t('login.accessRetry') }}
                </ElButton>
                <RouterLink
                  v-else-if="config?.forgotPasswordEnabled"
                  class="text-theme"
                  :to="{ name: 'ForgetPassword' }"
                  >{{ $t('login.forgetPwd') }}</RouterLink
                >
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

              <div
                v-if="config?.loginMethods.includes('email_code')"
                class="mt-5 flex-cb text-sm text-gray-600"
              >
                <RouterLink class="text-theme" :to="{ name: 'CodeLogin' }">{{
                  $t('login.otherLogin')
                }}</RouterLink>
              </div>
              <div class="mt-5 text-sm">
                <ElButton link type="primary" @click="lostVisible = true">{{
                  locale === 'en' ? 'Lost your authenticator?' : '验证器丢失？'
                }}</ElButton>
              </div>
            </ElForm>
            <LostTotpDialog v-model="lostVisible" :username="formData.username" />
          </AuthLoggedInGuard>
        </div>
      </div>
    </div>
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
  import { pendingMfa } from '../shared/pendingMfa'
  import LostTotpDialog from './LostTotpDialog.vue'

  defineOptions({ name: 'Login' })

  const settingStore = useSettingStore()
  const { isDark } = storeToRefs(settingStore)
  const { t, locale } = useI18n()
  const formKey = ref(0)

  const { config, loadingConfig, configFailed, loadConfig } = useAccessConfig()

  // 监听语言切换，重置表单
  watch(locale, () => {
    formKey.value++
  })

  const dragVerify = ref()

  const userStore = useUserStore()
  const router = useRouter()
  const route = useRoute()
  const isPassing = ref(false)
  const isClickPass = ref(false)
  const formRef = ref<FormInstance>()

  const formData = reactive({
    username: '',
    password: ''
  })

  const rules = computed<FormRules>(() => ({
    username: [{ required: true, message: t('login.placeholder.username'), trigger: 'blur' }],
    password: [{ required: true, message: t('login.placeholder.password'), trigger: 'blur' }]
  }))

  const loading = ref(false)
  const lostVisible = ref(false)
  onBeforeUnmount(() => {
    formData.password = ''
  })

  // 登录
  const handleSubmit = async () => {
    if (loading.value || !formRef.value) return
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

      const response = await fetchLogin({
        userName: username,
        password
      })

      const { token, mfaChallenge } = response

      if (mfaChallenge) {
        pendingMfa.value = response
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
</style>
