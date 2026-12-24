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
          @change="estimate"
        />
      </ElFormItem>
      <p v-if="loading" role="status">{{ t('common.loading') }}</p>
      <template v-else-if="preview?.destination">
        <ElDescriptions :column="1" label-width="120px">
          <ElDescriptionsItem :label="label('destination')">
            {{ preview.destination.name }}
          </ElDescriptionsItem>
          <ElDescriptionsItem :label="label('count')">
            {{ preview.count }}
          </ElDescriptionsItem>
        </ElDescriptions>
        <p v-if="preview.busy || !preview.count">{{ label(preview.busy ? 'busy' : 'empty') }}</p>
      </template>
      <p v-else-if="preview?.configured">{{ label('unavailable') }}</p>
      <ElButton v-else-if="range && !preview" link type="primary" @click="estimate">{{
        label('reload')
      }}</ElButton>
    </ElForm>
    <template #footer>
      <ElButton :disabled="saving" @click="visible = false">{{ t('common.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="!canConfirm" :aria-busy="saving" @click="submit">{{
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
  import { previewArchive, createArchive, type ArchivePreview } from '@/api/log-archive'
  const { kind } = defineProps<{ kind: LogKind }>()
  const { t } = useI18n()
  const label = (key: string) => t(`pages.system.log.archive.${key}`)
  const visible = ref(false)
  const loading = ref(false)
  const saving = ref(false)
  const range = ref<[string, string] | null>(null)
  const defaultTime: [Date, Date] = [new Date(2000, 0, 1), new Date(2000, 0, 1, 23, 59, 59)]
  const preview = ref<ArchivePreview>()
  const popperOptions = {
    modifiers: [{ name: 'preventOverflow', options: { altAxis: true, padding: 12, tether: false } }]
  }
  const canConfirm = computed(() => {
    const result = preview.value
    if (saving.value || loading.value || !range.value || !result) return false
    return !result.configured || (!!result.destination && !result.busy && result.count > 0)
  })
  let requestId = 0
  let today = 0
  watch(
    visible,
    (open) => {
      if (!open) requestId++
    },
    { flush: 'sync' }
  )
  function releaseForm() {
    if (visible.value) return
    range.value = null
    preview.value = undefined
    loading.value = false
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
    void estimate()
  }
  function period([from, to]: [string, string]) {
    return { kind, from, to, deviceTimeZone: deviceTimeZone() }
  }
  async function estimate() {
    const id = ++requestId
    preview.value = undefined
    loading.value = !!range.value
    if (!range.value) return
    const result = await previewArchive(period(range.value)).catch(() => undefined)
    if (requestId === id) {
      preview.value = result
      loading.value = false
    }
  }
  async function submit() {
    if (!visible.value || !canConfirm.value || !range.value || !preview.value) return
    if (!preview.value.configured) return ElMessage.warning(label('notConfigured'))
    if (!preview.value.destination) return
    saving.value = true
    try {
      await createArchive({ ...period(range.value), configId: preview.value.destination.id })
      visible.value = false
      ElMessage.success(label('queued'))
    } catch {
      if (visible.value) void estimate()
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
