<!-- 授权页：已登录账号卡片守卫，挂载时若已登录则替换路由内容 -->
<template>
  <template v-if="!preview && showLoggedInCard">
    <h3 class="title">{{ $t('login.loggedIn.title') }}</h3>
    <p class="sub-title">{{ $t('login.loggedIn.subTitle') }}</p>
    <div style="margin-top: 25px">
      <FreesiaLoggedInCard
        :user-info="accountInfo"
        :selected="accountSelected"
        @select="accountSelected = !accountSelected"
        @logout="handleLogout"
      />
    </div>
    <div style="margin-top: 30px">
      <ElButton class="w-full custom-height" type="primary" @click="handleContinue" v-ripple>
        {{ $t('login.loggedIn.continueBtn') }}
      </ElButton>
    </div>
  </template>
  <slot v-else />
</template>

<script setup lang="ts">
  import { confirmAction } from '@/utils/ui/confirm'
  import { useI18n } from 'vue-i18n'
  import { ElMessage } from 'element-plus'
  import { useAccountStore } from '@/store/modules/user'

  defineOptions({ name: 'AuthLoggedInGuard' })
  defineProps<{ preview?: boolean }>()

  const { t } = useI18n()
  const router = useRouter()
  const route = useRoute()
  const accountStore = useAccountStore()
  const { getAccountInfo: accountInfo } = storeToRefs(accountStore)

  const showLoggedInCard = computed(
    () => accountStore.isLogin && !!accountStore.accessToken && !accountStore.isPostLoginNavigating
  )
  const accountSelected = ref(false)

  const handleContinue = () => {
    if (!accountSelected.value) {
      ElMessage.warning(t('login.loggedIn.selectTip'))
      return
    }
    const redirect = route.query.redirect as string | undefined
    router.push(redirect || '/')
  }

  const handleLogout = () => {
    confirmAction(t('common.logOutTips'), t('common.tips'), {
      confirmButtonText: t('common.confirm'),
      cancelButtonText: t('common.cancel'),
      customClass: 'login-out-dialog'
    })
      .then(() => {
        accountStore.logOut()
      })
      .catch(() => {})
  }
</script>

<style scoped>
  @reference '@styles/core/tailwind.css';

  .title {
    @apply text-g-900 text-4xl font-semibold max-md:text-3xl max-sm:pt-10;
  }

  .sub-title {
    @apply mt-[10px] text-g-600 text-sm;
  }

  .custom-height {
    @apply !h-[40px];
  }
</style>
