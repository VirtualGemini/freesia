<template>
  <ElEmpty v-if="!targets.length" :image-size="60" :description="t('mail.record.noTargets')" />
  <ul v-else class="mail-targets">
    <li v-for="target in targets" :key="target.code">
      <ElTag size="small" effect="plain" type="info">{{ label('role', target.role) }}</ElTag>
      <div class="recipient">
        <span>{{ target.address }}</span>
        <span class="target-code">{{ target.code }}</span>
      </div>
      <MailResultTag :result="target.result" target />
    </li>
  </ul>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import type { MailTarget } from '@/api/mailRecord'
  import MailResultTag from './MailResultTag.vue'
  import { useMailLabels } from './presentation'

  defineProps<{ targets: MailTarget[] }>()
  const { t } = useI18n()
  const { label } = useMailLabels()
</script>

<style scoped>
  .mail-targets {
    padding: 0;
    margin: 0;
    list-style: none;
  }

  .mail-targets li {
    display: flex;
    flex-wrap: wrap;
    gap: 8px 12px;
    align-items: center;
    padding: 13px 0;
    border-bottom: 1px solid var(--el-border-color-lighter);
  }

  .recipient {
    display: flex;
    flex: 1 1 150px;
    flex-direction: column;
    min-width: 0;
    line-height: 22px;
    color: var(--freesia-text-color);
    overflow-wrap: anywhere;
  }

  .target-code {
    font-size: 12px;
    line-height: 18px;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
  }
</style>
