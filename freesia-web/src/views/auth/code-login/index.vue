<!-- 验证码登录页：选择登录方式 -->
<template>
  <div class="flex w-full h-screen">
    <LoginLeftView />

    <div class="relative flex-1">
      <AuthTopBar />

      <div class="auth-right-wrap">
        <div class="form">
          <AuthLoggedInGuard>
            <h3 class="title">{{ $t('login.channel.title') }}</h3>
            <p class="sub-title">{{ $t('login.channel.subTitle') }}</p>

            <div class="mt-7.5 flex flex-col gap-3">
              <span v-if="loadingConfig" role="status">{{ $t('common.loading') }}</span>
              <ElButton v-else-if="configFailed" link type="primary" @click="loadConfig">
                {{ $t('login.accessRetry') }}
              </ElButton>
              <p
                v-else-if="!config?.loginMethods.includes('email_code')"
                class="text-sm text-g-600"
                >{{ $t('login.noChannel') }}</p
              >
              <div v-else class="channel-card" @click="selectChannel('email')">
                <div class="channel-icon channel-icon--bare">
                  <img
                    :src="emailIcon"
                    :alt="$t('login.channel.email')"
                    style="width: 24px; height: 24px"
                  />
                </div>
                <div class="channel-text">
                  <div class="channel-title">{{ $t('login.channel.email') }}</div>
                </div>
                <FreesiaSvgIcon icon="ri:arrow-right-s-line" class="channel-arrow" />
              </div>
            </div>

            <div class="mt-7.5 text-sm text-g-600">
              <RouterLink class="text-theme" :to="{ name: 'Login' }">{{
                $t('login.passwordLogin')
              }}</RouterLink>
            </div>
          </AuthLoggedInGuard>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import gmailCleanerDarkIcon from '@/assets/images/svg/gmail-cleaner.svg'
  import gmailCleanerLightIcon from '@/assets/images/svg/gmail-cleaner-light.svg'
  import { useSettingStore } from '@/store/modules/setting'
  import { grantAuthRouteAccess } from '../shared/routeAccess'
  import { useAccessConfig } from '../shared/useAccessConfig'

  defineOptions({ name: 'CodeLogin' })

  const settingStore = useSettingStore()
  const { isDark } = storeToRefs(settingStore)
  const router = useRouter()
  const route = useRoute()

  const { config, loadingConfig, configFailed, loadConfig } = useAccessConfig()

  const emailIcon = computed(() => (isDark.value ? gmailCleanerLightIcon : gmailCleanerDarkIcon))

  const selectChannel = (next: Api.Auth.LoginCodeChannel) => {
    grantAuthRouteAccess('CodeLoginVerify')
    router.push({
      name: 'CodeLoginVerify',
      query: { channel: next, ...(route.query.redirect ? { redirect: route.query.redirect } : {}) }
    })
  }
</script>

<style scoped>
  @import '../login/style.css';
</style>
