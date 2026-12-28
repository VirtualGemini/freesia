<template>
  <div class="detail-list">
    <div
      v-for="row in fields"
      :key="row.label"
      class="detail-field"
      :class="{ 'detail-field--full': row.full, 'detail-field--id': row.id }"
    >
      <span class="detail-label">{{ row.label }}</span>
      <span
        v-if="row.value == null || (typeof row.value === 'string' && !row.value.trim())"
        class="detail-value"
      />
      <ElScrollbar v-else-if="row.code" max-height="240px">
        <pre class="detail-value detail-code">{{ row.value }}</pre>
      </ElScrollbar>
      <ElTag v-else-if="row.tag" class="detail-tag" :type="row.tag" effect="plain">{{
        row.value
      }}</ElTag>
      <div v-else-if="row.copyable" class="detail-id">
        <span class="detail-value">{{ row.value }}</span>
        <ElButton
          link
          type="primary"
          :aria-label="t('common.copyField', { field: row.label })"
          @click="copy(row.value)"
        >
          <FreesiaSvgIcon icon="ri:file-copy-line" />
        </ElButton>
      </div>
      <span v-else class="detail-value" :class="{ 'detail-value--long': row.full }">{{
        row.value
      }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { ElMessage, type TagProps } from 'element-plus'
  import { useI18n } from 'vue-i18n'

  defineProps<{
    fields: {
      label: string
      value: string | number | null
      full?: boolean
      id?: boolean
      code?: boolean
      tag?: TagProps['type']
      copyable?: boolean
    }[]
  }>()
  const { t } = useI18n()

  async function copy(value: string | number) {
    try {
      await navigator.clipboard.writeText(String(value))
      ElMessage.success(t('common.copied'))
    } catch {
      ElMessage.warning(t('common.copyFailed'))
    }
  }
</script>

<style scoped>
  .detail-id {
    display: flex;
    gap: 8px;
    align-items: center;
  }

  .detail-list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    column-gap: 28px;
  }

  .detail-field {
    display: flex;
    flex-direction: column;
    gap: 6px;
    min-width: 0;
    padding: 13px 0;
    border-bottom: 1px solid var(--el-border-color-lighter);
  }

  .detail-field--full {
    grid-column: 1 / -1;
  }

  .detail-label {
    font-size: 12px;
    line-height: 18px;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
  }

  .detail-value {
    min-width: 0;
    min-height: 1lh;
    line-height: 22px;
    color: var(--freesia-text-color);
    word-break: break-word;
    overflow-wrap: anywhere;
  }

  .detail-field--id .detail-value {
    font-size: var(--el-font-size-base);
  }

  .detail-value--long {
    white-space: pre-wrap;
  }

  .detail-code {
    padding: 10px 12px;
    margin: 0;
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-size: 12px;
    line-height: 1.5;
    white-space: pre-wrap;
    background: var(--el-fill-color-light);
    border: 1px solid var(--el-border-color-lighter);
    border-radius: var(--el-border-radius-base);
  }

  .detail-tag {
    align-self: flex-start;
    max-width: 100%;
    height: auto;
    min-height: 24px;
  }

  .detail-tag :deep(.el-tag__content) {
    line-height: 18px;
    overflow-wrap: anywhere;
    white-space: normal;
  }

  @media (width <= 640px) {
    .detail-list {
      grid-template-columns: 1fr;
    }
  }
</style>
