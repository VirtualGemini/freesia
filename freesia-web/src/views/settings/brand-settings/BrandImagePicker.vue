<template>
  <div class="brand-art" :class="{ illustration, night }">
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
    :width="illustration ? 'min(856px, 94vw)' : 'min(584px, 94vw)'"
    append-to-body
    destroy-on-close
    align-center
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    @closed="candidate = ''"
  >
    <input
      ref="input"
      hidden
      type="file"
      accept="image/png,image/webp,image/svg+xml"
      :disabled="busy"
      @change="select"
    />
    <div class="image-editor" :class="{ illustration }">
      <button
        type="button"
        class="image-stage"
        :class="{ filled: candidate, night: candidate && night }"
        :aria-label="t('brand.upload')"
        :disabled="busy"
        :aria-busy="decoding"
        @click="input?.click()"
        @dragover.prevent
        @drop.prevent="choose($event.dataTransfer?.files[0])"
      >
        <img v-if="candidate" :src="candidate" :alt="title" class="size-full object-contain" />
        <FreesiaSvgIcon icon="ri:image-add-line" class="text-3xl" />
      </button>
      <figure class="flex flex-col items-center gap-3">
        <div class="image-preview" :class="{ illustration, night }">
          <img v-if="candidate" :src="candidate" :alt="title" class="size-full object-contain" />
          <slot v-else />
        </div>
        <figcaption class="text-sm text-g-600">{{ t('brand.preview') }}</figcaption>
      </figure>
    </div>
    <template #footer>
      <ElButton @click="visible = false">{{ t('common.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="busy || !candidate" @click="confirm">
        {{ t('common.confirmAction') }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { rasterize } from './image'

  const props = defineProps<{ field: string; editable: boolean; disabled: boolean }>()
  const model = defineModel<string>({ required: true })
  const { t } = useI18n()
  const title = computed(() => t('brand.' + props.field))
  const illustration = computed(
    () => props.field === 'illustration' || props.field === 'darkIllustration'
  )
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
      if (element?.isConnected && visible.value && !props.disabled) candidate.value = png
    } catch {
      if (element?.isConnected && visible.value) ElMessage.warning(t('brand.invalidImage'))
    } finally {
      decoding.value = false
    }
  }

  function confirm() {
    if (busy.value || !candidate.value) return
    model.value = candidate.value
    visible.value = false
  }
</script>

<style scoped lang="scss">
  @use '@/components/core/media/image-edit-trigger' as *;

  .image-edit-trigger {
    @include image-edit-trigger;
  }

  .brand-art,
  .image-preview,
  .image-stage {
    position: relative;
    display: grid;
    grid-template: minmax(0, 1fr) / minmax(0, 1fr);
    place-items: center;
    padding: 8px;
    background: #f7f8fa;
    border-radius: var(--el-border-radius-base);

    &.night {
      background: #20212a;
    }
  }

  .brand-art {
    width: 96px;
    height: 68px;
  }

  .image-editor {
    display: grid;
    grid-template-columns: minmax(0, 400px) 128px;
    gap: 24px;
    align-items: center;
    justify-content: center;

    &.illustration {
      grid-template-columns: repeat(2, minmax(0, 400px));
      align-items: start;
    }
  }

  .image-stage,
  .brand-art.illustration,
  .image-preview.illustration {
    height: min(400px, 48dvh);
  }

  .image-stage {
    color: var(--el-text-color-secondary);
    cursor: pointer;
    background: var(--el-fill-color-lighter);
    border: 1px dashed var(--el-border-color);

    &:enabled:is(:hover, :focus-visible) {
      color: var(--el-color-primary);
      border-color: currentcolor;
    }

    &.filled :deep(.freesia-svg-icon) {
      position: absolute;
      right: 10px;
      bottom: 10px;
      padding: 6px;
      font-size: 40px;
      color: #fff;
      background: rgb(0 0 0 / 35%);
      border-radius: 50%;
      opacity: 0;
      transition: opacity 0.18s ease;
    }

    &:is(:hover, :focus-visible) :deep(.freesia-svg-icon) {
      opacity: 1;
    }
  }

  .image-preview {
    width: 128px;
    aspect-ratio: 1;
  }

  .brand-art.illustration,
  .image-preview.illustration {
    width: 100%;
    aspect-ratio: auto;
  }

  @media (width <= 640px) {
    .image-editor,
    .image-editor.illustration {
      grid-template-columns: minmax(0, 1fr);
      gap: 12px;
    }

    .image-stage,
    .brand-art.illustration,
    .image-preview.illustration {
      height: clamp(100px, 50dvh - 120px, 300px);
    }

    .image-preview {
      width: 88px;
    }
  }
</style>
