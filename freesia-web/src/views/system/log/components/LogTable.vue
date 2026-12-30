<template>
  <div class="freesia-full-height">
    <component
      v-if="canQuery"
      :is="searchComponent"
      :select="filterSelect"
      v-show="showSearchBar"
      v-model="searchForm"
      @search="handleSearch"
      @reset="resetSearch"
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
        @refresh="refresh"
      >
        <template #left>
          <ArchiveDialog v-if="canQuery && hasAuth(logPermissions[kind].archive)" :kind="kind" />
        </template>
      </FreesiaTableHeader>
      <FreesiaTable
        v-if="canQuery"
        fit-content-columns
        :loading="loading"
        :data="data"
        :columns="columns"
        :pagination="pagination"
        @sort-change="page.reset"
        @pagination:size-change="handleSizeChange"
        @pagination:current-change="handleCurrentChange"
      />
    </ElCard>
    <LogDetailDrawer
      v-if="canQuery"
      v-model:visible="detailVisible"
      :title="`pages.system.log.${kind}.detail.title`"
      :record="currentRecord"
      :fields="detailFields"
      :tabs="detailTabs"
      :hero-title-prop="hero.title"
      :hero-title-prefix-prop="hero.prefix"
      :hero-title-formatter="kind === 'login' ? loginTitle : undefined"
    />
  </div>
</template>

<script setup lang="ts">
  import type { ButtonMoreItem } from '@/components/core/forms/freesia-button-more/index.vue'
  import { operationColumn } from '@/components/core/forms/freesia-button-more/operation-column'
  import { viewAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { logPermissions } from '../constants'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTable } from '@/hooks/core/useTable'
  import { ElTag } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import type { ColumnOption } from '@/types/component'
  import {
    fetchApiLogHttpStatuses,
    fetchLogOptions,
    type LogKind,
    type BaseLogQuery,
    type LogRecord,
    type LogDetail,
    type LogPage
  } from '@/api/log'
  import type { Component } from 'vue'
  import LogDetailDrawer, { type DetailField } from './LogDetailDrawer.vue'
  import ArchiveDialog from './ArchiveDialog.vue'
  import AccountCell from './AccountCell.vue'
  import LocationCell from './LocationCell.vue'
  import {
    formatFallback,
    formatClient,
    logLocation,
    getLogResultTagType,
    getResultLabelKey,
    formatCostTime,
    formatBytes
  } from '../utils'
  import { formatDisplayTime } from '@/utils/time'
  import { adjacentPages } from '@/utils/table/adjacent-pages'
  import { linkedQuery } from '../log-query'
  import { useLogOptions } from '../modules/filter-options'

  const props = defineProps<{
    kind: LogKind
    searchComponent: Component
    list: (query: BaseLogQuery) => Promise<LogPage<LogRecord>>
    detail: (id: string) => Promise<LogDetail>
    eventColumns: ColumnOption<LogRecord>[]
    eventFields: string[]
    timeField: string
    hero: { title: string; prefix?: string }
  }>()
  const { kind } = props
  const { hasAuth } = useAuth()
  const { t, te, locale } = useI18n()
  const route = useRoute()
  const router = useRouter()
  const canQuery = computed(() => hasAuth(logPermissions[kind].query))
  const searchForm = ref<BaseLogQuery>({})
  const showSearchBar = useSearchBarVisibility()
  const active = ref(false)
  const canLoad = computed(() => active.value && canQuery.value && route.path === `/log/${kind}`)
  const { select: filterSelect, refresh: refreshOptions } = useLogOptions(
    canLoad,
    showSearchBar,
    async () =>
      kind === 'api' ? { httpStatuses: await fetchApiLogHttpStatuses() } : fetchLogOptions(kind)
  )
  const detailVisible = ref(false)
  const currentRecord = ref<LogDetail>()
  let detailRequest = 0
  const page = adjacentPages(props.list)
  const {
    columns,
    columnChecks,
    data,
    loading,
    pagination,
    clearData,
    cancelRequest,
    fetchData,
    getData,
    replaceSearchParams,
    handleSizeChange,
    handleCurrentChange
  } = useTable({
    core: {
      apiFn: page,
      apiParams: { current: 1, size: 20 },
      immediate: false,
      columnsFactory: () => [
        { type: 'index', label: 'table.column.index', width: 72 },
        {
          prop: 'username',
          label: 'pages.system.log.common.columns.account',
          minWidth: 195,
          formatter: (row: LogRecord) =>
            h(AccountCell, { username: actorName(row), accountId: row.accountId })
        },
        ...props.eventColumns,
        {
          prop: 'result',
          label: 'pages.system.log.common.columns.result',
          minWidth: 100,
          formatter: (row: LogRecord) =>
            row.result == null
              ? ''
              : h(ElTag, { type: getLogResultTagType(row.result) }, () =>
                  t(getResultLabelKey(row.result))
                )
        },
        {
          prop: props.timeField,
          sortable: true,
          label: `pages.system.log.${kind}.columns.${props.timeField}`,
          minWidth: 185,
          formatter: (row: LogRecord) => formatDisplayTime(row[props.timeField] as string)
        },
        {
          prop: 'clientIp',
          label: 'pages.system.log.common.columns.clientIp',
          minWidth: 180,
          formatter: (row: LogRecord) => formatFallback(row.clientIp)
        },
        {
          prop: 'location',
          label: 'pages.system.log.common.columns.location',
          minWidth: 200,
          formatter: (row: LogRecord) => h(LocationCell, { row })
        },
        {
          prop: 'isp',
          label: 'pages.system.log.common.columns.isp',
          minWidth: 120,
          formatter: (row: LogRecord) => formatFallback(row.isp)
        },
        {
          prop: 'traceId',
          label: 'pages.system.log.common.columns.traceId',
          minWidth: 220,
          showOverflowTooltip: false
        },
        {
          prop: 'createTime',
          sortable: true,
          label: 'pages.system.log.common.columns.createTime',
          minWidth: 185,
          formatter: (row: LogRecord) => formatDisplayTime(row.createTime)
        },
        operationColumn('pages.system.log.common.columns.operation', buildActionList)
      ]
    }
  })
  function buildActionList(row: LogRecord): ButtonMoreItem[] {
    return [
      {
        ...viewAction,
        label: 'pages.system.log.common.actions.detail',
        onSelect: () => showDetail(row.id)
      }
    ]
  }

  const detailTabs = ['overview', 'context', 'identity', 'environment', 'audit'].map((name) => ({
    name,
    label: `pages.system.log.common.sections.${name}`
  }))
  function enumText(group: string, value: unknown) {
    const key = `pages.system.log.${kind}.${group}.${value}`
    return te(key) ? t(key) : formatFallback(value)
  }
  function loginTitle(row?: Record<string, unknown>) {
    return enumText('eventTypes', row?.eventType)
  }
  function actorName(row?: Record<string, unknown>) {
    return row?.systemActor === true
      ? t('pages.system.log.archive.system')
      : formatFallback(row?.username)
  }
  const formats: Record<string, DetailField['formatter']> = {
    eventType: loginTitle,
    username: actorName,
    browser: (row) => formatClient(row?.browser),
    os: (row) => formatClient(row?.os),
    deviceType: (row) => formatClient(row?.deviceType),
    loginMethod: (row) => enumText('methods', row?.loginMethod),
    operationType: (row) => enumText('types', row?.operationType),
    costTimeMs: (row) => formatCostTime(row?.costTimeMs as number),
    requestSize: (row) => formatBytes(row?.requestSize as number),
    responseSize: (row) => formatBytes(row?.responseSize as number),
    location: (row) => logLocation(row, locale.value)
  }
  function fields(section: string, names: string[], area = 'common'): DetailField[] {
    return names.map((prop) => ({
      prop,
      section,
      label: `pages.system.log.${area}.detail.${prop === 'id' ? 'logId' : prop}`,
      formatter: formats[prop],
      time: prop === props.timeField || prop === 'createTime',
      code: prop === 'userAgent',
      full: ['requestUri', 'actionName', 'sessionId', 'userAgent'].includes(prop)
    }))
  }
  function contextFields(): DetailField[] {
    const row = currentRecord.value
    const context = row?.operationContext
    if (kind !== 'operation' || row?.targetType !== 'LOG_ARCHIVE' || !context) return []
    const {
      logKind,
      mode,
      startAt,
      endAt,
      storageName,
      processedRecords,
      expectedRecords,
      part,
      records,
      failureReason
    } = context
    if (
      !['LOGIN', 'OPERATION', 'API'].includes(logKind) ||
      !['AUTO', 'MANUAL'].includes(mode) ||
      !Number.isSafeInteger(processedRecords) ||
      !Number.isSafeInteger(expectedRecords) ||
      !(Date.parse(startAt) < Date.parse(endAt))
    )
      return []
    const prefix = 'pages.system.log.archive.'
    const field = (prop: string, formatter: () => string, full = false): DetailField => ({
      section: 'context',
      prop,
      label: prefix + prop,
      formatter,
      full
    })
    const result = [
      field('kind', () => t(`menus.log.${logKind.toLowerCase()}`)),
      field('mode', () => t(prefix + mode)),
      field(
        'range',
        () => `${formatDisplayTime(startAt)} – ${formatDisplayTime(Date.parse(endAt) - 1)}`,
        true
      ),
      field('progress', () => `${processedRecords} / ${expectedRecords}`)
    ]
    if (typeof storageName === 'string') result.push(field('destination', () => storageName))
    if (Number.isSafeInteger(part) && Number.isSafeInteger(records)) {
      result.push(
        field('partNumber', () => String(part)),
        field('partRecords', () => String(records))
      )
    }
    if (failureReason && ['DISABLED', 'WRITE', 'CORRUPT'].includes(failureReason)) {
      result.push(field('reason', () => t(prefix + failureReason), true))
    }
    return result
  }
  const detailFields = computed(() => [
    ...contextFields(),
    ...fields('overview', [...props.eventFields, props.timeField], kind),
    ...fields('identity', ['accountId', 'username', 'organizationId', 'sessionId']),
    ...fields('environment', [
      'clientIp',
      'location',
      'isp',
      'deviceType',
      'browser',
      'os',
      'userAgent'
    ]),
    ...fields('audit', ['id', 'traceId', 'createTime'])
  ])
  function handleSearch(params: BaseLogQuery) {
    replaceSearchParams(params)
    return getData(undefined, { operationLogQuery: true })
  }
  function resetSearch() {
    searchForm.value = {}
    replaceSearchParams({})
    if (Object.keys(linkedQuery(route.query, kind)).length) {
      return router.replace({ path: route.path })
    }
    return getData()
  }
  async function showDetail(recordId: string) {
    const id = ++detailRequest
    const record = await props.detail(recordId).catch(() => undefined)
    if (id !== detailRequest) return
    if (record) {
      currentRecord.value = record
      detailVisible.value = true
    }
  }
  async function refresh() {
    if (!canLoad.value) return
    void refreshOptions()
    const result = await fetchData()
    if (!result || result.total == null) return
    const last = Math.max(1, Math.ceil(result.total / pagination.size))
    if (pagination.current > last) await handleCurrentChange(last)
  }
  let previousLink = ''
  function enter() {
    if (!canLoad.value) return
    const query = linkedQuery(route.query, kind)
    const link = JSON.stringify(query)
    if (link !== previousLink) {
      previousLink = link
      searchForm.value = query
      if (Object.keys(query).length) showSearchBar.value = true
      replaceSearchParams(query)
      void getData()
    } else void refresh()
  }
  watch(canQuery, (allowed) => {
    if (allowed) return enter()
    page.reset()
    cancelRequest()
    clearData()
    previousLink = ''
    showSearchBar.value = false
    detailRequest++
    detailVisible.value = false
    currentRecord.value = undefined
  })
  function activate() {
    if (active.value) return
    active.value = true
    enter()
  }
  onMounted(activate)
  onActivated(activate)
  watch(() => route.fullPath, enter)
  function leave() {
    active.value = false
    detailRequest++
    detailVisible.value = false
    currentRecord.value = undefined
  }
  onDeactivated(leave)
  onBeforeUnmount(leave)
</script>
