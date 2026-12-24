<template>
  <ElButton @click="open" v-ripple>{{ label('action') }}</ElButton>
  <ElDialog
    v-model="visible"
    :title="t('pages.system.log.archive.title', { kind: t(`menus.log.${kind}`) })"
    width="min(500px, 92vw)"
    align-center
    append-to-body
    destroy-on-close
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    :before-close="() => !saving && (visible = false)"
    @closed="releaseForm"
  >
    <ElForm label-position="top" :inert="saving || undefined" :aria-busy="saving">
      <ElFormItem :label="label('recordDate')">
        <ElDatePicker
          v-model="range"
          type="datetimerange"
          popper-class="freesia-archive-date-popper"
          :popper-options="popperOptions"
          value-format="YYYY-MM-DDTHH:mm:ss"
          :default-time="defaultTime"
          :start-placeholder="t('pages.system.log.common.search.placeholders.startTime')"
          :end-placeholder="t('pages.system.log.common.search.placeholders.endTime')"
          :disabled-date="disableDate"
          :range-separator="t('pages.system.log.common.search.rangeSeparator')"
          style="width: 100%"
        />
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="saving" @click="visible = false">{{ t('common.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="saving || !range" :aria-busy="saving" @click="submit">{{
        t('common.confirmAction')
      }}</ElButton>
    </template>
  </ElDialog>
</template>
<script setup lang="ts">
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { deviceTimeZone, displayCalendarDate, previousDisplayMonth } from '@/utils/time'
  import type { LogKind } from '@/api/log'
  import { previewArchive, createArchive } from '@/api/log-archive'
  const { kind } = defineProps<{ kind: LogKind }>()
  const { t } = useI18n()
  const label = (key: string) => t(`pages.system.log.archive.${key}`)
  const visible = ref(false)
  const saving = ref(false)
  const range = ref<[string, string] | null>(null)
  const defaultTime: [Date, Date] = [new Date(2000, 0, 1), new Date(2000, 0, 1, 23, 59, 59)]
  const popperOptions = {
    modifiers: [{ name: 'preventOverflow', options: { altAxis: true, padding: 12, tether: false } }]
  }
  let requestId = 0
  let today = 0
  function releaseForm() {
    if (!visible.value) range.value = null
  }
  function disableDate(day: Date) {
    const value = Date.UTC(day.getFullYear(), day.getMonth(), day.getDate())
    return value >= today
  }
  function open() {
    const now = new Date()
    today = Date.parse(displayCalendarDate(now))
    range.value = previousDisplayMonth(now)
    visible.value = true
  }
  function period([from, to]: [string, string]) {
    return { kind, from, to, deviceTimeZone: deviceTimeZone() }
  }
  async function submit() {
    if (!visible.value || saving.value || !range.value) return
    const id = ++requestId
    const selection = period(range.value)
    saving.value = true
    try {
      const result = await previewArchive(selection)
      if (!visible.value || id !== requestId) return
      if (!result.configured) return ElMessage.warning(label('notConfigured'))
      if (!result.destination) return ElMessage.warning(label('unavailable'))
      if (!result.count) return ElMessage.warning(label('empty'))
      if (result.busy) return ElMessage.warning(label('busy'))
      await createArchive({ ...selection, configId: result.destination.id })
      if (id !== requestId) return
      visible.value = false
      ElMessage.success(label('queued'))
    } catch {
      // The HTTP client reports errors. Keep the selected range for retry.
    } finally {
      saving.value = false
    }
  }
  onDeactivated(() => {
    visible.value = false
    requestId++
  })
</script>
<style lang="scss">
  .freesia-archive-date-popper {
    .el-popper__arrow {
      display: none;
    }

    .el-date-range-picker {
      display: flex;
      flex-direction: column;
      max-width: calc(100vw - 26px);
      max-height: calc(100dvh - 26px);
    }

    .el-picker-panel__body-wrapper {
      overflow: auto;
      overscroll-behavior: contain;
    }

    .el-time-panel {
      top: 100%;
      right: 0;
      left: auto;
    }

    @media (width <= 640px) {
      .el-date-range-picker__time-header > span:not(.el-date-range-picker__editors-wrap) {
        display: none;
      }
    }

    .el-picker-panel__footer {
      flex-shrink: 0;
    }
  }
</style>
