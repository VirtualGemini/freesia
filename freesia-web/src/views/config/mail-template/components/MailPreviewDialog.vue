<template>
  <ElDialog
    v-model="innerVisible"
    :width="dialogWidth"
    align-center
    class="mail-preview-dialog"
    :class="{ 'mail-preview-dialog--devices': editorWidth === undefined }"
    append-to-body
    @closed="viewport = 'desktop'"
  >
    <template #header="{ titleId, titleClass }">
      <span :id="titleId" :class="titleClass">{{
        t('pages.config.mailTemplate.preview.title')
      }}</span>
      <MailViewportSwitch
        :widths="PAPER_WIDTHS"
        v-if="editorWidth === undefined"
        v-model="viewport"
        class="mail-preview__devices"
      />
    </template>

    <div ref="stage" class="mail-preview">
      <div
        class="mail-preview__client"
        :style="{ '--mail-paper-width': clientWidth, '--stage-width': width || clientWidth }"
      >
        <div class="mail-preview__meta">
          <div class="mail-preview__subject">{{ example?.subject ?? '' }}</div>
          <div class="mail-preview__row">
            <span class="mail-preview__label">{{
              t('pages.config.mailTemplate.preview.from')
            }}</span>
            <span class="mail-preview__value">{{
              brandText('product', undefined, example?.language)
            }}</span>
          </div>
          <div class="mail-preview__row">
            <span class="mail-preview__label">{{ t('pages.config.mailTemplate.preview.to') }}</span>
            <span class="mail-preview__value">{{ metadata.previewSample.username }}</span>
          </div>
        </div>
        <!-- Only a pre-projected document is admitted. Sandbox and CSP are additional barriers. -->
        <iframe
          class="mail-preview__body"
          :srcdoc="example.document"
          v-if="example"
          sandbox=""
          referrerpolicy="no-referrer"
          :title="t('pages.config.mailTemplate.preview.title')"
        ></iframe>
      </div>
    </div>

    <template #footer>
      <ElButton @click="innerVisible = false">{{
        t('pages.config.mailTemplate.preview.close')
      }}</ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import { brandText } from '@/config/product'
  import { computed, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useElementSize } from '@vueuse/core'
  import { PAPER_WIDTHS, type MailViewport } from '../editor-constants'
  import MailViewportSwitch from '@/components/core/base/ViewportSwitch.vue'
  import type { DisplayExample } from '../metadata'
  import type { MailTemplateMetadata } from '@/api/mailTemplate'

  const props = defineProps<{
    visible: boolean
    metadata: MailTemplateMetadata
    example: DisplayExample | null
    editorWidth?: number
  }>()
  const emit = defineEmits<{ 'update:visible': [value: boolean] }>()

  const { t } = useI18n()
  const viewport = ref<MailViewport>('desktop')
  const stage = ref<HTMLElement>()
  const { width } = useElementSize(stage)
  // Include both borders so the sandbox itself receives the editor's exact paper width.
  const clientWidth = computed(() => (props.editorWidth ?? PAPER_WIDTHS[viewport.value]) + 2)

  const innerVisible = computed({
    get: () => props.visible,
    set: (value: boolean) => emit('update:visible', value)
  })

  const dialogWidth = computed(() => {
    const paper = Math.max(PAPER_WIDTHS.mobile, props.editorWidth ?? PAPER_WIDTHS.desktop)
    return `min(100vw - 24px, ${paper + 2}px + 2 * var(--el-dialog-padding-primary))`
  })
</script>

<style scoped lang="scss">
  @use './paper-motion' as paper;

  // Animate a single width so the sandbox and its fit scale stay in sync on narrow screens.
  @property --mail-paper-width {
    syntax: '<number>';
    inherits: false;
    initial-value: 0;
  }

  :global(.mail-preview-dialog--devices) {
    --device-row: 24px;
  }

  :global(.mail-preview-dialog--devices .el-dialog__header.show-close) {
    padding: 0;
  }

  :global(.mail-preview-dialog--devices .el-dialog__title) {
    display: block;
    padding-right: 32px;
  }

  .mail-preview__devices {
    width: fit-content;
    margin: 8px auto 0;
  }

  .mail-preview {
    display: flex;
    justify-content: center;
    height: clamp(240px, 100dvh - 212px - var(--device-row, 0px), 580px);
    overflow: hidden;
  }

  @media (height <= 460px) {
    :global(.mail-preview-dialog .el-dialog__body) {
      padding-block: 8px !important;
    }

    .mail-preview {
      height: max(120px, 100dvh - 180px - var(--device-row, 0px));
    }
  }

  .mail-preview__client {
    --preview-scale: min(1, var(--stage-width) / var(--mail-paper-width));

    box-sizing: border-box;
    display: flex;
    flex: none;
    flex-direction: column;
    width: calc(var(--mail-paper-width) * 1px);
    height: calc(100% / var(--preview-scale));
    overflow: hidden;
    border: 1px solid var(--el-border-color);
    border-radius: 8px;
    transform: scale(var(--preview-scale));
    transform-origin: top center;

    @media (prefers-reduced-motion: no-preference) {
      transition: --mail-paper-width paper.$resize;
    }
  }

  .mail-preview__meta {
    max-height: 50%;
    padding: 14px 16px;
    overflow-y: auto;
    background: var(--el-fill-color-lighter);
    border-bottom: 1px solid var(--el-border-color);
  }

  .mail-preview__subject {
    min-height: 1lh;
    margin-bottom: 8px;
    font-size: 16px;
    font-weight: 600;
    color: var(--el-text-color-primary);
    word-break: break-word;
  }

  .mail-preview__row {
    display: flex;
    gap: 8px;
    font-size: 13px;
    line-height: 1.8;
  }

  .mail-preview__label {
    flex-shrink: 0;
    width: 52px;
    color: var(--el-text-color-secondary);
  }

  .mail-preview__value {
    color: var(--el-text-color-regular);
    word-break: break-word;
  }

  .mail-preview__body {
    display: block;
    flex: 1;
    width: 100%;
    min-height: 0;
    background: #f3f4f6;
    border: 0;
  }
</style>
