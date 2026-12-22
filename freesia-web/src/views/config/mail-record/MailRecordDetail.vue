<template>
  <ElDrawer
    v-model="visible"
    :title="t('mail.record.detail')"
    :size="drawerSize"
    append-to-body
    destroy-on-close
    @closed="emit('closed')"
  >
    <ElScrollbar v-if="record">
      <ElDescriptions :column="width <= 640 ? 1 : 2" border>
        <ElDescriptionsItem :label="t('mail.record.id')" :span="2">{{
          record.id
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.purpose')">{{
          label('purpose', record.purpose)
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.language')">{{
          record.language === 'zh'
            ? t('mail.record.chinese')
            : record.language === 'en'
              ? t('mail.record.english')
              : t('common.status.unknown')
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.createdAt')">{{
          time(record.createdAt)
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.finishedAt')">{{
          time(record.finishedAt)
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.acceptance')">{{
          label('acceptance', record.acceptance)
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.result')"
          ><ElTag :type="resultTone(record.result)">{{
            label('result', record.result)
          }}</ElTag></ElDescriptionsItem
        >
        <ElDescriptionsItem :label="t('mail.record.recordConfirmed')">{{
          confirmation(record.recordConfirmed)
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.attemptCount')">{{
          record.attemptCount ?? t('common.status.unknown')
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.account')">{{
          record.accountName ?? '—'
        }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('mail.record.accountId')">{{
          record.accountId ?? '—'
        }}</ElDescriptionsItem>
      </ElDescriptions>
      <ElDivider content-position="left">{{ t('mail.record.targets') }}</ElDivider>
      <TargetList :targets="record.targets" />
      <ElDivider content-position="left">{{ t('mail.record.attempts') }}</ElDivider>
      <ElEmpty
        v-if="!record.attempts.length"
        :image-size="60"
        :description="t('mail.record.noAttempts')"
      />
      <ElTimeline v-else class="attempts">
        <ElTimelineItem
          v-for="(attempt, index) in record.attempts"
          :key="index"
          :timestamp="time(attempt.startedAt)"
          placement="top"
        >
          <ElDescriptions :column="width <= 640 ? 1 : 2" border>
            <ElDescriptionsItem :label="t('mail.record.account')">{{
              attempt.accountName ?? '—'
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('mail.record.accountId')">{{
              attempt.accountId ?? '—'
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('mail.record.startedAt')">{{
              time(attempt.startedAt)
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('mail.record.finishedAt')">{{
              time(attempt.finishedAt)
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('mail.record.result')">{{
              label('result', attempt.result)
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('mail.record.reason')">{{
              attempt.safeReason ? label('reason', attempt.safeReason) : '—'
            }}</ElDescriptionsItem>
          </ElDescriptions>
          <TargetList :targets="attempt.targets" />
        </ElTimelineItem>
      </ElTimeline>
    </ElScrollbar>
  </ElDrawer>
</template>

<script setup lang="ts">
  import { useWindowSize } from '@vueuse/core'
  import { useI18n } from 'vue-i18n'
  import { ElTag } from 'element-plus'
  import type { PropType } from 'vue'
  import type { MailRecordDetail, MailTarget } from '@/api/mailRecord'
  import { resultTone, useMailLabels } from './presentation'

  const visible = defineModel<boolean>('visible', { required: true })
  defineProps<{ record?: MailRecordDetail }>()
  const emit = defineEmits<{ closed: [] }>()
  const { t } = useI18n()
  const { label, time, confirmation } = useMailLabels()
  const { width } = useWindowSize()
  const drawerSize = computed(() =>
    width.value <= 640 ? '100%' : width.value <= 960 ? '86%' : '760px'
  )
  const TargetList = defineComponent({
    props: { targets: { type: Array as PropType<MailTarget[]>, required: true } },
    setup(props) {
      return () =>
        h(
          'ul',
          { class: 'mail-targets' },
          props.targets.map((target) =>
            h('li', { key: target.code }, [
              h(ElTag, { size: 'small', effect: 'plain' }, () => label('role', target.role)),
              h('code', target.code),
              h('span', target.address),
              h('span', label('targetResult', target.result))
            ])
          )
        )
    }
  })
</script>

<style scoped>
  .attempts {
    padding-inline-start: 6px;
  }

  .mail-targets {
    padding: 0;
    margin: 8px 0;
    list-style: none;
  }

  .mail-targets :deep(li) {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 12px;
    align-items: center;
    padding: 4px 0;
    overflow-wrap: anywhere;
  }
</style>
