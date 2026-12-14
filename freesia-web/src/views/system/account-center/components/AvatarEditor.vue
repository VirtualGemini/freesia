<script setup lang="ts">
  import { onBeforeUnmount, onMounted, ref, computed } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useWindowSize } from '@vueuse/core'
  import { useI18n } from 'vue-i18n'
  import { avatarAvailable, isAvatarPath, saveAvatar } from '@/api/profile'
  import { captureSession, isSameSession } from '@/utils/http/browser-session'
  import { logger } from '@/utils/sys/logger'
  import FreesiaCutterImg from '@/components/core/media/freesia-cutter-img/index.vue'

  const emit = defineEmits<{ saved: [path: string] }>()
  const { t } = useI18n()
  const { width } = useWindowSize()
  const box = computed(() => Math.min(440, Math.max(240, width.value - 72)))
  const available = ref(false)
  const saving = ref(false)
  const visible = ref(false)
  const pending = ref<Blob>()
  const owner = captureSession()
  let mounted = true
  let availabilityVersion = 0
  async function refresh() {
    if (!owner || !mounted || !isSameSession(owner)) return
    const version = ++availabilityVersion
    const ready = await avatarAvailable().catch(() => false)
    if (version === availabilityVersion && mounted && isSameSession(owner)) available.value = ready
  }
  onMounted(() => {
    void refresh()
    window.addEventListener('focus', refresh)
  })
  onBeforeUnmount(() => {
    mounted = false
    window.removeEventListener('focus', refresh)
  })
  async function upload(image: Blob) {
    if (!owner || !mounted || !isSameSession(owner) || saving.value) return
    if (image.size >= 2 * 1024 * 1024) {
      ElMessage.error(t('pages.system.accountCenter.messages.imageSizeLimit'))
      return
    }
    saving.value = true
    pending.value = image
    try {
      const path = await saveAvatar(image)
      if (!mounted || !isSameSession(owner)) return
      if (!isAvatarPath(path)) {
        logger.error('invalidAvatarPath')
        ElMessage.error(t('httpMsg.saveUnknown'))
        return
      }
      pending.value = undefined
      emit('saved', path)
      visible.value = false
      ElMessage.success(t('pages.system.accountCenter.messages.avatarUploadSuccess'))
    } catch {
      // Keep the crop for an explicit retry; the request already reported the failure.
    } finally {
      saving.value = false
      // The default can change while uploading, including between a failed save and a retry.
      void refresh()
    }
  }
</script>
<template>
  <ElButton v-if="available" plain class="mt-4" @click="visible = true">{{
    t('pages.system.fileManage.editAvatar')
  }}</ElButton>
  <ElDialog
    v-model="visible"
    append-to-body
    destroy-on-close
    :width="box + 48"
    :title="t('pages.system.fileManage.editAvatar')"
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    :show-close="!saving"
    @closed="pending = undefined"
  >
    <FreesiaCutterImg
      class="freesia-avatar-cutter"
      :box-width="box"
      :box-height="box"
      :cut-width="200"
      :cut-height="200"
      :size-change="false"
      :original-graph="false"
      :show-preview="false"
      :saving="saving"
      :confirm-label="t('pages.system.fileManage.crop')"
      :choose-label="t('pages.system.fileManage.choose')"
      :clear-label="t('pages.system.fileManage.clear')"
      @cleared="pending = undefined"
      @chosen="pending = undefined"
      @cropped="upload"
    />
    <ElButton v-if="pending && !saving" class="mt-4" @click="upload(pending)">{{
      t('pages.system.fileManage.retryAvatar')
    }}</ElButton>
  </ElDialog>
</template>

<style scoped lang="scss">
  .freesia-avatar-cutter {
    :deep(.dockMain) {
      top: calc(100% + 8px);
      bottom: auto;
      display: flex;
      flex-wrap: wrap;
      row-gap: 4px;
      align-items: center;
    }

    // 窄屏下旋转滑杆会独占一行，工具栏最多三行。
    :deep(.i-dialog-footer) {
      margin-top: 86px !important;
    }
  }
</style>
