<template>
  <ElTag v-if="result" class="mail-result" effect="plain" :type="tone">
    {{
      result === 'SMTP_ACCEPTED'
        ? t('mail.record.smtpAccepted')
        : label(target ? 'targetResult' : 'result', result)
    }}
  </ElTag>
</template>

<script setup lang="ts">
  import type { MailExecutionResult, MailTarget } from '@/api/mailRecord'
  import { useI18n } from 'vue-i18n'
  import { resultTone, useMailLabels } from './presentation'

  const props = defineProps<{
    result: MailExecutionResult | MailTarget['result']
    target?: boolean
  }>()
  const { t } = useI18n()
  const { label } = useMailLabels()
  const tone = computed(() => {
    const result = props.result
    if (result === 'RCPT_REJECTED' || result === 'NOT_ACCEPTED') return 'danger'
    if (result === 'RCPT_GRANTED') return 'warning'
    return resultTone(result)
  })
</script>

<style scoped>
  .mail-result {
    max-width: 100%;
    height: auto;
    min-height: 24px;
  }

  .mail-result :deep(.el-tag__content) {
    line-height: 18px;
    overflow-wrap: anywhere;
    white-space: normal;
  }
</style>
