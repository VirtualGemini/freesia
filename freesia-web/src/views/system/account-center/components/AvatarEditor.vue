<script setup lang="ts">
  import { onBeforeUnmount, onMounted, ref, computed } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { useI18n } from 'vue-i18n'
  import { avatarAvailable, isAvatarPath, saveAvatar } from '@/api/profile'
  import { captureSession, isSameSession } from '@/utils/http/browser-session'
  import { logger } from '@/utils/sys/logger'
  import FreesiaCutterImg from '@/components/core/media/freesia-cutter-img/index.vue'

  const props = defineProps<{ accountId?: string; disabled?: boolean }>()
  const emit = defineEmits<{ saved: [path: string] }>()
  const { t } = useI18n()
  const { width } = useViewportSize()
  const showPreview = computed(() => width.value > 640)
  // Mobile dialogs use 12px outer margins and 16px of padding on each side.
  const box = computed(() => (showPreview.value ? 400 : width.value - 56))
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
  function resetEditor() {
    if (visible.value) return
    pending.value = undefined
    saving.value = false
  }
  async function upload(image: Blob) {
    if (!owner || !mounted || !isSameSession(owner) || saving.value || props.disabled) return
    const target = props.accountId
    if (image.size >= 2 * 1024 * 1024) {
      ElMessage.error(t('pages.system.accountCenter.messages.imageSizeLimit'))
      return
    }
    saving.value = true
    pending.value = image
    try {
      const path = await saveAvatar(image, target)
      if (!mounted || !isSameSession(owner)) return
      if (target !== props.accountId) return
      if (!isAvatarPath(path, target)) {
        logger.error('invalidAvatarPath')
        ElMessage.error(t('httpMsg.saveUnknown'))
        return
      }
      emit('saved', path)
      visible.value = false
      ElMessage.success(t('pages.system.accountCenter.messages.avatarUploadSuccess'))
    } catch {
      // Keep the crop for an explicit retry; the request already reported the failure.
    } finally {
      if (visible.value) saving.value = false
      // The default can change while uploading, including between a failed save and a retry.
      void refresh()
    }
  }
</script>
<template>
  <button
    v-if="available"
    type="button"
    class="avatar-edit-trigger"
    :class="{ 'avatar-edit-trigger--compact': accountId }"
    :aria-label="t('pages.system.fileManage.editAvatar')"
    aria-haspopup="dialog"
    :disabled="disabled || saving"
    @click="visible = true"
  >
    <FreesiaSvgIcon icon="ri:edit-line" />
  </button>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="visible"
    append-to-body
    destroy-on-close
    align-center
    class="avatar-editor-dialog"
    width="584px"
    :title="t('pages.system.fileManage.editAvatar')"
    :before-close="() => !saving && (visible = false)"
    @closed="resetEditor"
  >
    <FreesiaCutterImg
      class="freesia-avatar-cutter"
      :box-width="box"
      :box-height="box"
      cover
      :tool="false"
      :original-graph="false"
      :show-preview="showPreview"
      :preview-title="t('pages.system.fileManage.avatarPreview')"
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
  .avatar-edit-trigger {
    position: absolute;
    inset: 0;
    z-index: 1;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 0;
    font-size: 24px;
    color: #fff;
    cursor: pointer;
    background: rgb(0 0 0 / 18%);
    border: 0;
    border-radius: 50%;
    opacity: 0;
    transition: opacity 0.18s ease;

    &--compact {
      font-size: 22px;
      background: rgb(0 0 0 / 35%);
    }

    &:enabled:is(:hover, :focus-visible, :active) {
      opacity: 1;

      // Hide the fallback initial under the pencil without fading a saved photo.
      & + :deep(.avatar-edit-image) {
        color: transparent;
      }
    }

    &:focus-visible {
      outline: 2px solid var(--el-color-primary);
      outline-offset: 3px;
    }

    &:disabled {
      cursor: not-allowed;
    }
  }

  :global(.avatar-editor-dialog .el-dialog__body) {
    padding: 0 !important;
  }

  .freesia-avatar-cutter {
    column-gap: 24px;
    justify-content: center;

    :deep(.preview-container) {
      display: flex;
      flex-direction: column-reverse;
      gap: 12px;
      align-items: center;
      justify-content: center;
      height: 400px;

      .title {
        font-size: 14px;
        color: var(--el-text-color-secondary);
      }

      .preview-box {
        width: 128px;
        height: 128px;
        overflow: hidden;
        border-radius: 50%;

        .preview-img {
          object-fit: cover;
        }
      }
    }
  }
</style>
