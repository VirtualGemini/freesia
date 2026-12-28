<template>
  <div class="brand-art" :class="{ night }">
    <slot />
    <button
      v-if="editable"
      type="button"
      class="image-edit-trigger"
      aria-haspopup="dialog"
      :aria-label="title"
      :disabled="disabled"
      @click="visible = true"
    >
      <FreesiaSvgIcon icon="ri:edit-line" />
    </button>
  </div>
  <ElDialog
    v-if="editable"
    v-model="visible"
    :title="title"
    class="brand-image-dialog"
    width="312px"
    append-to-body
    destroy-on-close
    align-center
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    @closed="reset"
  >
    <input
      ref="input"
      hidden
      type="file"
      accept="image/png,image/webp,image/svg+xml"
      :disabled="busy"
      @change="select"
    />
    <div class="image-editor" :style="{ '--box': box + 'px' }">
      <div
        class="image-stage"
        :class="{ night }"
        :aria-busy="decoding"
        @dragover.prevent
        @drop.prevent="choose($event.dataTransfer?.files[0])"
      >
        <FreesiaCutterImg
          v-if="candidate"
          :key="candidate"
          ref="cutter"
          :img-url="candidate"
          :box-width="box"
          :box-height="box"
          canvas-only
          cover
          :tool="false"
          :original-graph="false"
          :show-preview="false"
          @preview="crop = $event"
          @error="invalid"
        />
        <button
          type="button"
          class="choose-image"
          :class="{ filled: candidate }"
          :aria-label="t('brand.upload')"
          :disabled="busy"
          @click="input?.click()"
        >
          <FreesiaSvgIcon icon="ri:image-add-line" class="text-3xl" />
        </button>
      </div>
      <figure class="flex flex-col items-center gap-3">
        <div class="image-preview" :class="{ night }">
          <img v-if="crop" :src="crop" :alt="title" class="size-full object-contain" />
          <slot v-else />
        </div>
        <figcaption class="text-sm text-g-600">{{ t('brand.preview') }}</figcaption>
      </figure>
    </div>
    <template #footer>
      <ElButton @click="visible = false">{{ t('common.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="busy || !crop" @click="confirm">
        {{ t('common.confirmAction') }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import FreesiaCutterImg from '@/components/core/media/freesia-cutter-img/index.vue'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { rasterize } from './image'

  const props = defineProps<{ field: string; editable: boolean; disabled: boolean }>()
  const model = defineModel<string>({ required: true })
  const { t } = useI18n()
  const title = computed(() => t('brand.' + props.field))
  const cutter = ref<InstanceType<typeof FreesiaCutterImg>>()
  const crop = ref('')
  const { width } = useViewportSize()
  // Outer margins, dialog padding and the gap between two square panes.
  const box = computed(() => Math.min(128, Math.floor((width.value - 24 - 32 - 24) / 2)))
  const night = computed(() => props.field.startsWith('dark'))
  const input = ref<HTMLInputElement>()
  const visible = ref(false)
  const decoding = ref(false)
  const busy = computed(() => decoding.value || props.disabled)
  const candidate = ref('')

  function select() {
    const element = input.value
    if (!element) return
    const file = element.files?.[0]
    element.value = ''
    void choose(file)
  }

  async function choose(file?: File) {
    if (!file || busy.value || !visible.value) return
    const element = input.value
    decoding.value = true
    try {
      const png = await rasterize(file)
      if (element?.isConnected && visible.value && !props.disabled && png !== candidate.value) {
        crop.value = ''
        candidate.value = png
      }
    } catch {
      if (element?.isConnected && visible.value) ElMessage.warning(t('brand.invalidImage'))
    } finally {
      decoding.value = false
    }
  }

  function reset() {
    crop.value = ''
    candidate.value = ''
  }

  function invalid() {
    reset()
    ElMessage.warning(t('brand.invalidImage'))
  }

  function confirm() {
    if (busy.value || !crop.value) return
    const png = cutter.value?.snapshot()
    if (!png) return
    model.value = png
    visible.value = false
  }
</script>

<style scoped lang="scss">
  @use '@/components/core/media/image-edit-trigger' as *;

  .image-edit-trigger {
    @include image-edit-trigger;
  }

  :global(.brand-image-dialog.el-dialog) {
    max-width: 312px;
  }

  :global(.brand-image-dialog .el-dialog__body) {
    padding: 0 !important;
  }

  .brand-art,
  .image-preview,
  .image-stage {
    position: relative;
    width: var(--box, 96px);
    aspect-ratio: 1;
    background: #f7f8fa;
    border-radius: var(--el-border-radius-base);

    &.night {
      background: #20212a;
    }
  }

  .brand-art {
    padding: 8px;
  }

  .image-editor {
    display: flex;
    gap: 24px;
    align-items: flex-start;
    justify-content: center;
  }

  .image-preview {
    overflow: hidden;
  }

  .image-stage :deep(.toolBox) {
    background: transparent;
  }

  .choose-image {
    position: absolute;
    inset: 0;
    display: grid;
    place-items: center;
    padding: 0;
    color: var(--el-text-color-secondary);
    cursor: pointer;
    background: var(--el-fill-color-lighter);
    border: 1px dashed var(--el-border-color);
    border-radius: var(--el-border-radius-base);

    &:enabled:is(:hover, :focus-visible) {
      color: var(--el-color-primary);
      border-color: currentcolor;
    }

    &.filled {
      inset: auto 4px 4px auto;
      z-index: 101;
      width: 28px;
      height: 28px;
      color: #fff;
      background: rgb(0 0 0 / 45%);
      border: 0;
      border-radius: 50%;

      :deep(.freesia-svg-icon) {
        font-size: 18px;
      }
    }
  }
</style>
