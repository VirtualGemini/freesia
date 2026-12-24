<template>
  <div class="freesia-full-height">
    <component
      v-if="canQuery"
      :is="searchComponent"
      ref="searchBar"
      v-show="showSearchBar"
      v-model="searchForm"
      @search="handleSearch"
      @reset="resetSearch"
    />
    <ElCard class="freesia-table-card" :style="{ 'margin-top': showSearchBar ? '12px' : '0' }">
      <FreesiaTableHeader
        v-model:columns="columnChecks"
        :show-search-bar="canQuery ? showSearchBar : undefined"
        @update:show-search-bar="showSearchBar = $event"
        :loading="loading"
        @refresh="refresh"
      >
        <template #left>
          <ArchiveDialog v-if="canQuery && hasAuth(`system:log:${kind}:archive`)" :kind="kind" />
        </template>
      </FreesiaTableHeader>
      <FreesiaTable
        v-if="canQuery"
        fit-content-columns
        :loading="loading"
        :data="data"
        :columns="columns"
        :pagination="pagination"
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
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { viewAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTable } from '@/hooks/core/useTable'
  import { ElTag } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import type { ColumnOption } from '@/types/component'
  import {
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
    getLogResultTagType,
    getResultLabelKey,
    formatCostTime,
    formatBytes
  } from '../utils'
  import { formatDisplayTime } from '@/utils/time'
  import { adjacentPages, linkedQuery } from '../log-query'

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
  const canQuery = computed(() => hasAuth(`system:log:${kind}:query`))
  const searchBar = ref<{ loadOptions?: () => Promise<void> }>()
  const searchForm = ref<BaseLogQuery>({})
  const showSearchBar = ref(false)
  const detailVisible = ref(false)
  const currentRecord = ref<LogDetail>()
  let detailRequest = 0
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
      apiFn: adjacentPages<BaseLogQuery, LogRecord>(props.list),
      apiParams: { current: 1, size: 20 },
      immediate: false,
      columnsFactory: () => [
        { type: 'index', label: 'table.column.index', width: 72 },
        {
          prop: 'username',
          label: 'pages.system.log.common.columns.account',
          minWidth: 195,
          formatter: (row: LogRecord) =>
            h(AccountCell, { username: row.username, accountId: row.accountId })
        },
        ...props.eventColumns,
        {
          prop: 'result',
          label: 'pages.system.log.common.columns.result',
          minWidth: 100,
          formatter: (row: LogRecord) =>
            h(ElTag, { type: getLogResultTagType(row.result) }, () =>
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
          formatter: (row: LogRecord) =>
            h(LocationCell, {
              countryName: row.countryName,
              provinceName: row.provinceName,
              cityName: row.cityName
            })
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
        {
          prop: 'operation',
          label: 'pages.system.log.common.columns.operation',
          fixed: 'right',
          width: 120,
          formatter: (row: LogRecord) => h(FreesiaButtonMore, { list: buildActionList(row) })
        }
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

  const detailTabs = ['overview', 'identity', 'environment', 'audit'].map((name) => ({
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
  function clientLabel(value: unknown) {
    return formatClient(value, t('pages.system.log.common.unknown'))
  }
  const formats: Record<string, DetailField['formatter']> = {
    eventType: loginTitle,
    browser: (row) => clientLabel(row?.browser),
    os: (row) => clientLabel(row?.os),
    deviceType: (row) => clientLabel(row?.deviceType),
    loginMethod: (row) => enumText('methods', row?.loginMethod),
    operationType: (row) => enumText('types', row?.operationType),
    costTimeMs: (row) => formatCostTime(row?.costTimeMs as number),
    requestSize: (row) => formatBytes(row?.requestSize as number),
    responseSize: (row) => formatBytes(row?.responseSize as number),
    location: (row) =>
      [row?.countryName, row?.provinceName, row?.cityName]
        .filter((value) => value && value !== 'unknown')
        .join(' / ') || t('pages.system.log.common.unknown')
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
  const detailFields = [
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
  ]
  function handleSearch(params: BaseLogQuery) {
    replaceSearchParams(params)
    return getData(undefined, { operationLogQuery: true })
  }
  function resetSearch() {
    searchForm.value = {}
    replaceSearchParams({})
    if (Object.keys(linkedQuery(route.query)).length) {
      return router.replace({ path: route.path })
    }
    return getData()
  }
  let pendingDetail: string | undefined
  async function showDetail(recordId: string, open = true) {
    if (open) pendingDetail = recordId
    const id = ++detailRequest
    const record = await props.detail(recordId).catch(() => undefined)
    if (id !== detailRequest) return
    pendingDetail = undefined
    if (record && (open || detailVisible.value)) {
      currentRecord.value = record
      detailVisible.value = true
    }
  }
  async function refresh() {
    if (!canQuery.value) return
    void searchBar.value?.loadOptions?.()
    const result = await fetchData()
    if (!result || result.total == null) return
    const last = Math.max(1, Math.ceil(result.total / pagination.size))
    if (pagination.current > last) await handleCurrentChange(last)
  }
  let previousLink = ''
  let inactive = false
  function enter() {
    if (!canQuery.value || route.path !== `/log/${kind}`) return
    const query = linkedQuery(route.query)
    const link = JSON.stringify(query)
    if (link !== previousLink) {
      previousLink = link
      searchForm.value = query
      showSearchBar.value = Object.keys(query).length > 0
      replaceSearchParams(query)
      void getData()
    } else void refresh()
  }
  watch(locale, () => {
    if (inactive || !canQuery.value || route.path !== `/log/${kind}`) return
    void fetchData()
    if (pendingDetail) void showDetail(pendingDetail)
    else if (detailVisible.value && currentRecord.value)
      void showDetail(currentRecord.value.id, false)
  })
  watch(canQuery, (allowed) => {
    if (allowed) {
      if (!inactive) enter()
      return
    }
    cancelRequest()
    clearData()
    previousLink = ''
    showSearchBar.value = false
    detailRequest++
    pendingDetail = undefined
    detailVisible.value = false
    currentRecord.value = undefined
  })
  onMounted(enter)
  onActivated(() => {
    if (inactive) {
      inactive = false
      enter()
    }
  })
  watch(
    () => route.fullPath,
    () => {
      if (!inactive) enter()
    }
  )
  function leave() {
    inactive = true
    detailRequest++
    pendingDetail = undefined
    detailVisible.value = false
    currentRecord.value = undefined
  }
  onDeactivated(leave)
  onBeforeUnmount(leave)
</script>
