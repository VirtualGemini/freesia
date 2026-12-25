<template>
  <div class="freesia-full-height">
    <FreesiaSearchBar
      v-if="canQuery"
      v-show="showSearchBar"
      v-model="searchForm"
      :items="searchItems"
      @search="search"
      @reset="resetSearchParams"
    />
    <ElCard
      class="freesia-table-card"
      :style="{ 'margin-top': canQuery && showSearchBar ? '12px' : '0' }"
    >
      <FreesiaTableHeader
        v-model:columns="columnChecks"
        :show-search-bar="canQuery ? showSearchBar : undefined"
        @update:show-search-bar="showSearchBar = $event"
        :loading="loading"
        @refresh="refreshData"
      />
      <FreesiaTable
        v-if="canQuery"
        row-key="id"
        fit-content-columns
        :loading="loading"
        :data="data"
        :columns="columns"
        :pagination="error ? undefined : pagination"
        @pagination:size-change="handleSizeChange"
        @pagination:current-change="handleCurrentChange"
      />
    </ElCard>
    <FreesiaDetailDrawer
      v-if="detail && canQuery"
      v-model:visible="visible"
      :title="label('detail')"
      :hero-title="kindName(detail.job)"
      :hero-subtitle="period(detail.job)"
      first-tab="overview"
    >
      <template #status
        ><ElTag :type="colors[detail.job.state]">{{ label(detail.job.state) }}</ElTag></template
      >
      <ElTabPane name="overview" :label="t('pages.system.log.common.sections.overview')">
        <FreesiaDetailFields :fields="fields" />
        <ElSpace v-if="downloadable" wrap class="mt-4">
          <ElButton
            v-for="volume in parts"
            :key="volume.part"
            :disabled="!!pending"
            @click="download(detail.job, volume.part)"
          >
            <FreesiaSvgIcon icon="ri:download-2-line" class="mr-1" />{{
              t(`${prefix}part`, { part: volume.part, size: formatBytes(volume.sizeBytes) })
            }}
          </ElButton>
        </ElSpace>
      </ElTabPane>
    </FreesiaDetailDrawer>
  </div>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { ElTag, ElMessage } from 'element-plus'
  import { useTable } from '@/hooks/core/useTable'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { formatDisplayTime, pickerInstant } from '@/utils/time'
  import { formatBytes } from '../utils'
  import { downloadFile } from '../../file-manage/download'
  import {
    fetchArchives,
    fetchArchive,
    downloadArchive,
    retryArchive,
    type ArchiveJob,
    type ArchiveFilter,
    type ArchiveDetail
  } from '@/api/log-archive'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { viewAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import FreesiaDetailDrawer from '@/components/core/layouts/freesia-detail-drawer/index.vue'
  import FreesiaDetailFields from '@/components/core/layouts/freesia-detail-drawer/FreesiaDetailFields.vue'

  defineOptions({ name: 'LogArchive' })
  const { t } = useI18n()
  const { hasAuth } = useAuth()
  const router = useRouter()
  const prefix = 'pages.system.log.archive.'
  const label = (key: string) => t(prefix + key)
  const canQuery = computed(() => hasAuth('system:log:archive:query'))
  const showSearchBar = useSearchBarVisibility()
  type SearchForm = ArchiveFilter & { range?: string[]; created?: string[] }
  const searchForm = ref<SearchForm>({})
  const colors = { QUEUED: 'info', RUNNING: 'primary', DONE: 'success', FAILED: 'danger' } as const
  const select = (key: string, values: string[], path = prefix) => ({
    key,
    label: prefix + key,
    type: 'select',
    props: { clearable: true, options: values.map((value) => ({ value, label: path + value })) }
  })
  const dates = (key: string) => ({
    key,
    label: prefix + key,
    type: 'datetimerange',
    props: {
      style: { width: '100%' },
      clearable: true,
      valueFormat: 'x',
      rangeSeparator: 'pages.system.log.common.search.rangeSeparator',
      startPlaceholder: 'pages.system.log.common.search.placeholders.startTime',
      endPlaceholder: 'pages.system.log.common.search.placeholders.endTime'
    }
  })
  const searchItems = [
    { key: 'id', label: prefix + 'id', type: 'input', props: { clearable: true } },
    select('kind', ['login', 'operation', 'api'], 'menus.log.'),
    select('mode', ['MANUAL', 'AUTO']),
    select('state', Object.keys(colors)),
    dates('range'),
    dates('created')
  ]
  const kindName = (row: ArchiveJob) => t(`menus.log.${row.kind}`)
  const mode = (row: ArchiveJob) => label(row.actorId ? 'MANUAL' : 'AUTO')
  const creator = (row: ArchiveJob) => row.username || label('system')
  const period = (row: ArchiveJob) =>
    `${formatDisplayTime(row.startAt)} – ${formatDisplayTime(Date.parse(row.endAt) - 1)}`
  const finished = (row: ArchiveJob) => (row.finishedAt ? formatDisplayTime(row.finishedAt) : '')
  const detail = ref<ArchiveDetail>()
  const visible = ref(false)
  const pending = ref('')
  const parts = computed(() => detail.value?.volumes.filter((item) => item.valid) ?? [])
  const downloadable = computed(
    () =>
      hasAuth('system:log:archive:download') &&
      detail.value &&
      ['DONE', 'FAILED'].includes(detail.value.job.state) &&
      parts.value.length > 0
  )
  const fields = computed(() => {
    const row = detail.value?.job
    if (!row) return []
    return [
      { label: label('id'), value: row.id, id: true, copyable: true, full: true },
      { label: label('mode'), value: mode(row) },
      { label: label('creator'), value: creator(row) },
      { label: label('destination'), value: row.configName },
      { label: label('size'), value: formatBytes(row.sizeBytes) },
      { label: label('progress'), value: `${row.processed} / ${row.expected}` },
      { label: label('volumes'), value: parts.value.length },
      { label: label('created'), value: formatDisplayTime(row.createdAt) },
      { label: label('started'), value: formatDisplayTime(row.startedAt) },
      { label: label('finished'), value: finished(row) },
      { label: label('retryAt'), value: formatDisplayTime(row.retryAt) },
      { label: label('retryCount'), value: row.retryCount },
      ...(row.failure ? [{ label: label('reason'), value: label(row.failure), full: true }] : [])
    ]
  })
  const {
    columns,
    columnChecks,
    data,
    loading,
    pagination,
    error,
    getData,
    fetchData,
    refreshData,
    clearData,
    cancelRequest,
    replaceSearchParams,
    resetSearchParams,
    handleSizeChange,
    handleCurrentChange
  } = useTable({
    core: {
      apiFn: fetchArchives,
      immediate: false,
      apiParams: { current: 1, size: 20 },
      columnsFactory: () => [
        { prop: 'id', label: prefix + 'id', minWidth: 210, showOverflowTooltip: true },
        { prop: 'kind', label: prefix + 'kind', minWidth: 120, formatter: kindName },
        { prop: 'mode', label: prefix + 'mode', minWidth: 115, formatter: mode },
        {
          prop: 'state',
          label: prefix + 'state',
          minWidth: 110,
          formatter: (row: ArchiveJob) =>
            h(ElTag, { type: colors[row.state], effect: 'plain' }, () => label(row.state))
        },
        { prop: 'startAt', label: prefix + 'range', minWidth: 335, formatter: period },
        { prop: 'processed', label: prefix + 'rows', sortable: true, minWidth: 120 },
        {
          prop: 'sizeBytes',
          label: prefix + 'size',
          minWidth: 120,
          sortable: true,
          formatter: (row: ArchiveJob) => formatBytes(row.sizeBytes)
        },
        {
          prop: 'configName',
          label: prefix + 'destination',
          minWidth: 155,
          showOverflowTooltip: true
        },
        { prop: 'username', label: prefix + 'creator', minWidth: 130, formatter: creator },
        {
          prop: 'createdAt',
          label: prefix + 'created',
          minWidth: 185,
          sortable: true,
          sortBy: (row: ArchiveJob) => Date.parse(row.createdAt),
          formatter: (row: ArchiveJob) => formatDisplayTime(row.createdAt)
        },
        {
          prop: 'finishedAt',
          label: prefix + 'finished',
          minWidth: 185,
          sortable: true,
          sortBy: (row: ArchiveJob) => (row.finishedAt ? Date.parse(row.finishedAt) : 0),
          formatter: finished
        },
        {
          prop: 'operation',
          label: 'pages.system.log.common.columns.operation',
          fixed: 'right',
          width: 120,
          formatter: (row: ArchiveJob) => h(FreesiaButtonMore, { list: actions(row) })
        }
      ]
    }
  })
  function search({ id, kind, mode, state, range, created }: SearchForm) {
    replaceSearchParams({
      id: id?.trim() || undefined,
      kind: kind || undefined,
      mode: mode || undefined,
      state: state || undefined,
      start: pickerInstant(range?.[0]),
      end: pickerInstant(range?.[1]),
      createdStart: pickerInstant(created?.[0]),
      createdEnd: pickerInstant(created?.[1])
    })
    void getData()
  }
  function actions(row: ArchiveJob) {
    const items: ButtonMoreItem[] = [
      {
        ...viewAction,
        label: prefix + 'detail',
        onSelect: () => show(row)
      },
      {
        key: 'operations',
        auth: 'system:log:operation:query',
        label: prefix + 'operations',
        icon: 'ri:history-line',
        onSelect: () =>
          router.push({
            path: '/log/operation',
            query: { targetType: 'LOG_ARCHIVE', targetId: row.id }
          })
      }
    ]
    if (row.state === 'DONE')
      items.push({
        key: 'download',
        auth: 'system:log:archive:download',
        label: prefix + 'download',
        icon: 'ri:download-2-line',
        onSelect: () => show(row, true)
      })
    if (row.state === 'FAILED' && hasAuth(`system:log:${row.kind}:archive`))
      items.push({
        key: 'retry',
        auth: 'system:log:archive:retry',
        label: prefix + 'retry',
        icon: 'ri:refresh-line',
        onSelect: () => retry(row)
      })
    return items
  }
  let epoch = 0
  async function run(row: ArchiveJob, action: (active: () => boolean) => Promise<void>) {
    if (pending.value || !canQuery.value) return
    const current = epoch
    pending.value = row.id
    try {
      await action(() => current === epoch && canQuery.value)
    } catch {
      /* HTTP errors are localized by the shared handler. */
    } finally {
      if (current === epoch) pending.value = ''
    }
  }
  async function savePart(id: string, part: number, active: () => boolean) {
    const blob = await downloadArchive(id, part)
    if (active()) downloadFile(blob, `${id}-${part}.zip`)
  }
  function download(row: ArchiveJob, part: number) {
    return run(row, (active) => savePart(row.id, part, active))
  }
  function show(row: ArchiveJob, save = false) {
    return run(row, async (active) => {
      const result = await fetchArchive(row.id)
      if (!active()) return
      detail.value = result
      if (save && downloadable.value && parts.value.length === 1)
        await savePart(row.id, parts.value[0].part, active)
      else visible.value = true
    })
  }
  function retry(row: ArchiveJob) {
    return run(row, async (active) => {
      await retryArchive(row.id)
      if (active()) {
        ElMessage.success(label('queued'))
        await fetchData()
      }
    })
  }
  let inactive = false
  function leave() {
    epoch++
    inactive = true
    pending.value = ''
    visible.value = false
    detail.value = undefined
    cancelRequest()
  }
  watch(
    canQuery,
    (allowed) => {
      if (allowed && !inactive) void fetchData()
      else if (!allowed) {
        leave()
        inactive = false
        clearData()
      }
    },
    { immediate: true }
  )
  onDeactivated(leave)
  onBeforeUnmount(leave)
  onActivated(() => {
    if (inactive && canQuery.value) void fetchData()
    inactive = false
  })
</script>
