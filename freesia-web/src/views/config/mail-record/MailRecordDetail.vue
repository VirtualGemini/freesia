<template>
  <FreesiaDetailDrawer
    v-if="record"
    v-model:visible="visible"
    :title="t('mail.record.detail')"
    :hero-title="label('purpose', record.purpose)"
    :hero-subtitle="[record.accountName, time(record.createdAt)].filter(Boolean).join(' · ')"
    first-tab="basic"
    @closed="$emit('closed')"
  >
    <template #status><MailResultTag :result="record.result" /></template>
    <ElTabPane name="basic" :label="t('mail.record.basic')">
      <h2 class="section-title">{{ t('mail.record.sending') }}</h2>
      <FreesiaDetailFields :fields="sendingFields" />
      <h2 class="section-title">{{ t('mail.record.identifiers') }}</h2>
      <FreesiaDetailFields
        :fields="[
          { label: t('mail.record.id'), value: record.id, full: true, id: true, copyable: true },
          accountField(record.accountId, true)
        ]"
      />
    </ElTabPane>
    <ElTabPane name="targets" :label="t('mail.record.targets')" lazy>
      <MailTargetList :targets="record.targets" />
    </ElTabPane>
    <ElTabPane name="attempts" :label="t('mail.record.attempts')" lazy>
      <ElEmpty
        v-if="!record.attempts.length"
        :image-size="60"
        :description="t('mail.record.noAttempts')"
      />
      <ElTimeline v-else class="attempts">
        <ElTimelineItem
          v-for="(attempt, index) in record.attempts"
          :key="index"
          :type="resultTone(attempt.result)"
        >
          <details :open="index === record.attempts.length - 1 || isFailure(attempt.result)">
            <summary>
              <span class="attempt-heading">
                <strong>{{ t('mail.record.attempt', { number: index + 1 }) }}</strong>
                <MailResultTag :result="attempt.result" />
                <span class="attempt-time">{{ time(attempt.startedAt) }}</span>
              </span>
              <span class="attempt-account">{{ attempt.accountName ?? '—' }}</span>
              <span
                v-if="attempt.safeReason && attempt.safeReason !== 'ACCEPTED'"
                class="attempt-reason"
                >{{ label('reason', attempt.safeReason) }}</span
              >
              <FreesiaSvgIcon class="toggle" icon="ri:arrow-right-s-line" />
            </summary>
            <FreesiaDetailFields
              class="attempt-fields"
              :fields="[
                accountField(attempt.accountId),
                { label: t('mail.record.finishedAt'), value: time(attempt.finishedAt) }
              ]"
            />
            <details class="attempt-targets">
              <summary>
                {{ t('mail.record.targets') }} ({{ attempt.targets.length }})
                <FreesiaSvgIcon class="toggle" icon="ri:arrow-right-s-line" />
              </summary>
              <MailTargetList :targets="attempt.targets" />
            </details>
          </details>
        </ElTimelineItem>
      </ElTimeline>
    </ElTabPane>
  </FreesiaDetailDrawer>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import type { MailExecutionResult, MailRecordDetail } from '@/api/mailRecord'
  import FreesiaDetailDrawer from '@/components/core/layouts/freesia-detail-drawer/index.vue'
  import FreesiaDetailFields from '@/components/core/layouts/freesia-detail-drawer/FreesiaDetailFields.vue'
  import MailResultTag from './MailResultTag.vue'
  import MailTargetList from './MailTargetList.vue'
  import { resultTone, useMailLabels } from './presentation'

  const visible = defineModel<boolean>('visible', { required: true })
  const props = defineProps<{ record?: MailRecordDetail }>()
  defineEmits<{ closed: [] }>()
  const { t } = useI18n()
  const { label, time, confirmation } = useMailLabels()
  const sendingFields = computed(() => {
    const record = props.record
    if (!record) return []
    const language =
      record.language === 'zh'
        ? t('mail.record.chinese')
        : record.language === 'en'
          ? t('mail.record.english')
          : t('common.status.unknown')
    return [
      { label: t('mail.record.account'), value: record.accountName },
      { label: t('mail.record.language'), value: language },
      { label: t('mail.record.acceptance'), value: label('acceptance', record.acceptance) },
      { label: t('mail.record.recordConfirmed'), value: confirmation(record.recordConfirmed) },
      { label: t('mail.record.createdAt'), value: time(record.createdAt) },
      { label: t('mail.record.finishedAt'), value: time(record.finishedAt) },
      {
        label: t('mail.record.attemptCount'),
        value: record.attemptCount ?? t('common.status.unknown'),
        full: true
      }
    ]
  })

  function accountField(value: string | null, full = false) {
    return { label: t('mail.record.accountId'), value, full, id: true, copyable: true }
  }

  function isFailure(result: MailExecutionResult) {
    return (
      result === 'NOT_ACCEPTED_TEMPORARY' ||
      result === 'NOT_ACCEPTED_PERMANENT' ||
      result === 'INTERRUPTED'
    )
  }
</script>

<style scoped>
  .section-title {
    margin: 22px 0 0;
    font-size: 16px;
    font-weight: 600;
    line-height: 24px;
    color: var(--freesia-text-color);
  }

  .attempts {
    padding: 22px 0 0 6px;
    overflow-wrap: anywhere;
  }

  summary {
    position: relative;
    padding-right: 24px;
    line-height: 22px;
    color: var(--freesia-text-color);
    list-style: none;
    cursor: pointer;
  }

  summary::-webkit-details-marker {
    display: none;
  }

  .toggle {
    position: absolute;
    top: 3px;
    right: 0;
    font-size: 18px;
    color: var(--el-text-color-secondary);
  }

  details[open] > summary .toggle {
    transform: rotate(90deg);
  }

  .attempt-heading {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
  }

  .attempt-time,
  .attempt-reason {
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
  }

  .attempt-time {
    font-size: 12px;
  }

  .attempt-account,
  .attempt-reason {
    display: block;
    margin-top: 4px;
  }

  @media (width > 640px) {
    .attempt-fields {
      grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
    }
  }

  .attempt-targets {
    margin-top: 12px;
  }
</style>
