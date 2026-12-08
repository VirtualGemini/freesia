<template>
  <ElDialog
    v-model="innerVisible"
    :title="t('pages.config.mailTemplate.preview.title')"
    :width="dialogWidth"
    align-center
    class="mail-preview-dialog"
    append-to-body
  >
    <div class="mail-preview">
      <div class="mail-preview__client">
        <div class="mail-preview__meta">
          <div class="mail-preview__subject">{{ example?.subject || '—' }}</div>
          <div class="mail-preview__row">
            <span class="mail-preview__label">{{
              t('pages.config.mailTemplate.preview.from')
            }}</span>
            <span class="mail-preview__value">{{ metadata.previewSample.appName }}</span>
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
          title="mail-preview"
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
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useWindowSize } from '@vueuse/core'
  import type { DisplayExample } from '../metadata'
  import type { MailTemplateMetadata } from '@/api/mailTemplate'

  const props = defineProps<{
    visible: boolean
    metadata: MailTemplateMetadata
    example: DisplayExample | null
  }>()
  const emit = defineEmits<{ 'update:visible': [value: boolean] }>()

  const { t } = useI18n()
  const { width } = useWindowSize()

  const innerVisible = computed({
    get: () => props.visible,
    set: (value: boolean) => emit('update:visible', value)
  })

  const dialogWidth = computed(() => (width.value <= 640 ? 'calc(100vw - 24px)' : '760px'))
</script>

<style scoped lang="scss">
  .mail-preview {
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .mail-preview__client {
    overflow: hidden;
    border: 1px solid var(--el-border-color);
    border-radius: 8px;
  }

  .mail-preview__meta {
    padding: 14px 16px;
    background: var(--el-fill-color-lighter);
    border-bottom: 1px solid var(--el-border-color);
  }

  .mail-preview__subject {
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
    width: 100%;
    height: 460px;
    background: #f3f4f6;
    border: 0;
  }

  @media (width <= 640px) {
    .mail-preview__body {
      height: 60vh;
    }
  }
</style>
