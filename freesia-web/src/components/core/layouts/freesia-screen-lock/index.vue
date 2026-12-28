<!-- 锁屏 -->
<template>
  <div class="layout-lock-screen">
    <!-- 锁屏弹窗 -->
    <div>
      <ElDialog
        v-model="visible"
        width="min(370px, 94vw)"
        :close-on-click-modal="false"
        :close-on-press-escape="false"
        :before-close="() => !submitting && (visible = false)"
        @opened="lockInputRef?.focus()"
        @closed="releaseLockForm"
      >
        <div class="flex-c flex-col">
          <ElAvatar :size="64" :src="userAvatar" :alt="userInfo.userName"
            ><span>{{ avatarInitial }}</span></ElAvatar
          >
          <div class="mt-7.5 mb-3.5 text-base font-medium">{{ userInfo.userName }}</div>
          <ElForm
            ref="formRef"
            :model="formData"
            :rules="activeRules"
            :validate-on-rule-change="false"
            class="w-[90%]"
            @submit.prevent="handleLock"
          >
            <ElFormItem prop="password">
              <ElInput
                v-model="formData.password"
                type="password"
                :placeholder="$t('lockScreen.lock.inputPlaceholder')"
                :show-password="true"
                autocomplete="new-password"
                ref="lockInputRef"
                class="w-full mt-9"
              >
                <template #suffix>
                  <ElIcon class="c-p" @click="handleLock">
                    <Lock />
                  </ElIcon>
                </template>
              </ElInput>
            </ElFormItem>
            <ElButton
              :loading="submitting"
              type="primary"
              class="w-full mt-0.5"
              @click="handleLock"
              v-ripple
            >
              {{ $t('lockScreen.lock.btnText') }}
            </ElButton>
          </ElForm>
        </div>
      </ElDialog>
    </div>

    <!-- 解锁界面 -->
    <div v-if="isLock" class="unlock-content">
      <div class="flex-c flex-col w-80 max-w-full">
        <ElAvatar class="mt-5" :size="64" :src="userAvatar" :alt="userInfo.userName"
          ><span>{{ avatarInitial }}</span></ElAvatar
        >
        <div class="mt-3 mb-3.5 text-base font-medium">
          {{ userInfo.userName }}
        </div>
        <ElForm
          ref="unlockFormRef"
          :model="unlockForm"
          :rules="rules"
          :validate-on-rule-change="false"
          class="w-full !px-2.5"
          @submit.prevent="handleUnlock"
        >
          <ElFormItem prop="password">
            <ElInput
              v-model="unlockForm.password"
              type="password"
              :placeholder="$t('lockScreen.unlock.inputPlaceholder')"
              :show-password="true"
              autocomplete="new-password"
              ref="unlockInputRef"
              class="mt-5"
            >
              <template #suffix>
                <ElIcon class="c-p" @click="handleUnlock">
                  <Unlock />
                </ElIcon>
              </template>
            </ElInput>
          </ElFormItem>

          <ElButton
            :loading="submitting"
            type="primary"
            class="w-full mt-2"
            @click="handleUnlock"
            v-ripple
          >
            {{ $t('lockScreen.unlock.btnText') }}
          </ElButton>
          <div class="w-full text-center">
            <ElButton
              text
              class="mt-2.5 !text-g-600 hover:!text-theme hover:!bg-transparent"
              @click="toLogin"
            >
              {{ $t('lockScreen.unlock.backBtnText') }}
            </ElButton>
          </div>
        </ElForm>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { useAccountAvatar } from '@/hooks/core/useAvatarImage'
  import { logger } from '@/utils/sys/logger'
  import { Lock, Unlock } from '@element-plus/icons-vue'
  import type { FormInstance, FormRules, InputInstance } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { useUserStore } from '@/store/modules/user'
  import { mittBus } from '@/utils/sys'

  // 国际化
  const { t } = useI18n()

  // Store
  const userStore = useUserStore()
  const { info: userInfo, isLock } = storeToRefs(userStore)

  // 响应式数据
  const visible = ref(false)
  const { userAvatar, avatarInitial } = useAccountAvatar(() =>
    visible.value || isLock.value ? userInfo.value : undefined
  )
  const submitting = ref(false)
  const lockInputRef = ref<InputInstance>()
  const unlockInputRef = ref<InputInstance>()

  // 表单相关
  const formRef = ref<FormInstance>()
  const unlockFormRef = ref<FormInstance>()

  const formData = reactive({
    password: ''
  })

  const unlockForm = reactive({
    password: ''
  })

  // 表单验证规则
  const rules = computed<FormRules>(() => ({
    password: [
      {
        required: true,
        message: t('lockScreen.lock.required'),
        trigger: 'blur'
      }
    ]
  }))
  const activeRules = useOverlayRules(() => visible.value, rules)

  // 事件处理函数
  const handleKeydown = (event: KeyboardEvent) => {
    if (!isLock.value && event.altKey && event.key.toLowerCase() === '¬') {
      event.preventDefault()
      visible.value = true
    }
  }

  function releaseLockForm() {
    if (visible.value) return
    formData.password = ''
    formRef.value?.clearValidate()
    if (isLock.value) unlockInputRef.value?.focus()
  }

  const handleLock = async () => {
    if (!visible.value || isLock.value || !formRef.value || submitting.value) return
    submitting.value = true
    try {
      if (!(await formRef.value.validate().catch(() => false))) return
      await userStore.lockScreen(formData.password)
      visible.value = false
    } catch {
      logger.error('lockStore')
      ElMessage.error(t('lockScreen.failed'))
    } finally {
      submitting.value = false
    }
  }

  const handleUnlock = async (event: Event) => {
    if (!unlockFormRef.value || submitting.value) return
    const visibleAction = event.isTrusted && document.visibilityState === 'visible'
    submitting.value = true
    try {
      if (!(await unlockFormRef.value.validate().catch(() => false))) return
      const unlocked = await userStore.unlockScreen(unlockForm.password)
      unlockForm.password = ''
      if (unlocked) {
        if (visibleAction && document.visibilityState === 'visible') mittBus.emit('screenUnlocked')
      } else if (isLock.value) {
        const input = unlockInputRef.value?.$el
        input?.classList.add('shake-animation')
        setTimeout(() => input?.classList.remove('shake-animation'), 300)
        ElMessage.error(t('lockScreen.pwdError'))
      }
    } catch {
      logger.error('lockStore')
      ElMessage.error(t('lockScreen.failed'))
    } finally {
      submitting.value = false
    }
  }

  const toLogin = () => {
    userStore.logOut()
  }

  const openLockScreen = () => {
    if (!isLock.value) visible.value = true
  }

  watch(isLock, async (locked) => {
    if (!locked) return
    visible.value = false
    await nextTick()
    unlockInputRef.value?.focus()
  })

  onMounted(() => {
    mittBus.on('openLockScreen', openLockScreen)
    document.addEventListener('keydown', handleKeydown)
    if (isLock.value) unlockInputRef.value?.focus()
  })

  onUnmounted(() => {
    mittBus.off('openLockScreen', openLockScreen)
    document.removeEventListener('keydown', handleKeydown)
  })
</script>

<style lang="scss" scoped>
  .layout-lock-screen :deep(.el-dialog) {
    border-radius: 10px;
  }

  .unlock-content {
    position: fixed;
    inset: 0;
    z-index: 2500;
    display: flex;
    align-items: center;
    justify-content: center;
    overflow: auto;
    background-color: #fff;
    background-image: url('@imgs/lock/bg_light.webp');
    background-size: cover;
    transition: transform 0.3s ease-in-out;
  }

  .dark {
    .unlock-content {
      background-image: url('@imgs/lock/bg_dark.webp');
    }
  }

  @keyframes shake {
    0%,
    100% {
      transform: translateX(0);
    }

    10%,
    30%,
    50%,
    70%,
    90% {
      transform: translateX(-10px);
    }

    20%,
    40%,
    60%,
    80% {
      transform: translateX(10px);
    }
  }

  .shake-animation {
    animation: shake 0.5s ease-in-out;
  }
</style>
