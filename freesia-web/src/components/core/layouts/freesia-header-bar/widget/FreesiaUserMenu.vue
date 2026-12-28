<!-- 用户菜单 -->
<template>
  <ElPopover
    ref="userMenuPopover"
    placement="bottom-end"
    :width="240"
    :hide-after="300"
    enterable
    :offset="10"
    trigger="hover"
    :show-arrow="false"
    popper-class="user-menu-popover"
    popper-style="padding: 5px 16px;"
  >
    <template #reference>
      <ElAvatar
        class="size-8.5 mr-5 c-p rounded-full max-sm:w-6.5 max-sm:h-6.5 max-sm:mr-[16px]"
        :src="userAvatar"
        ><span>{{ avatarInitial }}</span></ElAvatar
      >
    </template>
    <template #default>
      <div class="pt-3">
        <div class="flex-c pb-1 px-0">
          <ElAvatar
            class="w-10 h-10 mr-3 ml-0 overflow-hidden rounded-full float-left"
            :src="userAvatar"
            ><span>{{ avatarInitial }}</span></ElAvatar
          >
          <div class="w-[calc(100%-60px)] h-full">
            <span class="block text-sm font-medium text-g-800 truncate">{{
              userInfo.userName
            }}</span>
            <span class="block mt-0.5 text-xs text-g-500 truncate">{{ userInfo.email }}</span>
          </div>
        </div>
        <ul v-spring="'.btn-item'" class="py-4 mt-3 border-t border-g-300/80">
          <li class="btn-item" @click="goPage('/system/account-center')">
            <FreesiaSvgIcon icon="ri:user-3-line" />
            <span>{{ $t('menus.accountCenter.title') }}</span>
          </li>
          <li v-if="WEB_LINKS.DOCS" class="btn-item" @click="toDocs()">
            <FreesiaSvgIcon icon="ri:book-2-line" />
            <span>{{ $t('topBar.user.docs') }}</span>
          </li>
          <li v-if="WEB_LINKS.GITHUB" class="btn-item" @click="toGithub()">
            <FreesiaSvgIcon icon="ri:git-repository-line" />
            <span>{{ $t('brand.repository') }}</span>
          </li>
          <li class="btn-item" @click="lockScreen()">
            <FreesiaSvgIcon icon="ri:lock-line" />
            <span>{{ $t('topBar.user.lockScreen') }}</span>
          </li>
          <div class="w-full h-px my-2 bg-g-300/80"></div>
          <div class="log-out c-p" @click="loginOut">
            {{ $t('topBar.user.logout') }}
          </div>
        </ul>
      </div>
    </template>
  </ElPopover>
</template>

<script setup lang="ts">
  import { confirmAction } from '@/utils/ui/confirm'
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { useAccountAvatar } from '@/hooks/core/useAvatarImage'
  import { useI18n } from 'vue-i18n'
  import { useRouter } from 'vue-router'
  import { useUserStore } from '@/store/modules/user'
  import { WEB_LINKS } from '@/utils/constants'
  import { mittBus } from '@/utils/sys'

  defineOptions({ name: 'FreesiaUserMenu' })

  const router = useRouter()
  const { t } = useI18n()
  const userStore = useUserStore()

  const { getUserInfo: userInfo } = storeToRefs(userStore)
  const userMenuPopover = ref()
  const { userAvatar, avatarInitial } = useAccountAvatar(() => userInfo.value)

  /**
   * 页面跳转
   * @param {string} path - 目标路径
   */
  const goPage = (path: string): void => {
    router.push(path)
  }

  /**
   * 打开文档页面
   */
  const toDocs = (): void => {
    window.open(WEB_LINKS.DOCS, '_blank', 'noopener,noreferrer')
  }

  /**
   * 打开 GitHub 页面
   */
  const toGithub = (): void => {
    window.open(WEB_LINKS.GITHUB, '_blank', 'noopener,noreferrer')
  }

  /**
   * 打开锁屏功能
   */
  const lockScreen = (): void => {
    mittBus.emit('openLockScreen')
  }

  /**
   * 用户登出确认
   */
  const loginOut = (): void => {
    closeUserMenu()
    setTimeout(() => {
      confirmAction(t('common.logOutTips'), t('common.tips'), {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        customClass: 'login-out-dialog'
      }).then(
        () => userStore.logOut(),
        () => {}
      )
    }, 200)
  }

  /**
   * 关闭用户菜单弹出层
   */
  const closeUserMenu = (): void => {
    setTimeout(() => {
      userMenuPopover.value.hide()
    }, 100)
  }
</script>

<style scoped>
  @reference '@styles/core/tailwind.css';

  @layer components {
    .btn-item {
      @apply flex items-center p-2 mb-3 select-none rounded-md cursor-pointer last:mb-0;

      span {
        @apply text-sm;
      }

      .freesia-svg-icon {
        @apply mr-2 text-base;
      }
    }
  }

  .log-out {
    @apply py-1.5
    mt-5
    text-xs
    text-center
    border
    border-g-400
    rounded-md
    transition-all
    duration-200
    hover:shadow-xl;
  }
</style>

<style>
  /* Keep the avatar and its teleported menu connected across the popover offset. */
  .user-menu-popover[data-popper-placement^='bottom']::before {
    position: absolute;
    inset: -11px 0 100% auto;
    width: 48px;
    content: '';
  }
</style>
