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
          <ElSpace wrap>
            <ElButton
              v-if="canQuery && canDelete"
              class="freesia-batch-delete"
              type="danger"
              plain
              :disabled="loading || busy || !selectedRows.length"
              @click="remove(selectedRows)"
              v-ripple
            >
              {{ t('common.batchDelete') }}
            </ElButton>
            <ElButton
              v-if="canClean"
              class="freesia-batch-clean"
              type="warning"
              plain
              :disabled="loading || busy"
              @click="remove()"
              v-ripple
            >
              {{ t('pages.system.log.common.actions.clean') }}
            </ElButton>
          </ElSpace>
        </template>
      </FreesiaTableHeader>
      <FreesiaTable
        v-if="canQuery"
        ref="freesiaTableRef"
        fit-content-columns
        :class="{ 'is-awaiting-rows': loading && !data.length }"
        :loading="loading"
        :data="data"
        :columns="columns"
        :pagination="pagination"
        @selection-change="handleSelectionChange"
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
  import { confirmAction } from '@/utils/ui/confirm'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { viewAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTable } from '@/hooks/core/useTable'
  import { ElMessage, ElTag } from 'element-plus'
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
    deleteLogs: (ids: string[]) => Promise<number>
    clean: () => Promise<number>
    eventColumns: ColumnOption<LogRecord>[]
    eventFields: string[]
    timeField: string
    hero: { title: string; prefix?: string }
  }>()
  const { kind } = props
  const { hasAuth } = useAuth()
  const { t, te } = useI18n()
  const route = useRoute()
  const router = useRouter()
  const canQuery = computed(() => hasAuth(`system:log:${kind}:query`))
  const canDelete = computed(() => hasAuth(`system:log:${kind}:delete`))
  const canClean = computed(() => hasAuth(`system:log:${kind}:clean`))
  const freesiaTableRef = ref()
  const searchBar = ref<{ loadOptions?: () => Promise<void> }>()
  const searchForm = ref<BaseLogQuery>({})
  const showSearchBar = ref(false)
  const selectedRows = ref<LogRecord[]>([])
  const detailVisible = ref(false)
  const currentRecord = ref<LogDetail>()
  const busy = ref(false)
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
        { type: 'selection', width: 52 },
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
    const items: ButtonMoreItem[] = [
      {
        ...viewAction,
        label: 'pages.system.log.common.actions.detail',
        onSelect: () => showDetail(row)
      }
    ]
    if (canDelete.value) {
      items.push({
        ...deleteAction,
        label: 'pages.system.log.common.actions.delete',
        onSelect: () => remove([row])
      })
    }
    return items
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
  function handleSelectionChange(selection: LogRecord[]) {
    selectedRows.value = selection
  }
  function clearSelection() {
    freesiaTableRef.value?.elTableRef?.clearSelection()
    selectedRows.value = []
  }
  watch(loading, (pending) => {
    if (pending) clearSelection()
  })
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
  async function showDetail(row: LogRecord) {
    const id = ++detailRequest
    const record = await props.detail(row.id).catch(() => undefined)
    if (record && id === detailRequest) {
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
  async function remove(rows?: LogRecord[]) {
    if (busy.value || loading.value) return
    const ids = rows?.map((row) => row.id)
    if (ids ? !canDelete.value || !ids.length : !canClean.value) return
    busy.value = true
    try {
      const confirmed = await confirmAction(
        t(`pages.system.log.${kind}.messages.${ids ? 'confirmDelete' : 'confirmClean'}`, {
          count: ids?.length ?? 0
        }),
        t(
          ids
            ? 'pages.system.log.common.messages.deleteTitle'
            : 'pages.system.log.common.messages.cleanTitle'
        ),
        {
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          type: 'warning'
        }
      ).then(
        () => true,
        () => false
      )
      if (!confirmed) return
      try {
        const count = await (ids ? props.deleteLogs(ids) : props.clean())
        ElMessage.success(t('pages.system.log.common.messages.removed', { count }))
      } catch {
        // The HTTP client already presents the localized error. Reconcile stale selections below.
      }
      clearSelection()
      await refresh()
    } finally {
      busy.value = false
    }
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
  watch(canQuery, (allowed) => {
    if (allowed) {
      if (!inactive) enter()
      return
    }
    cancelRequest()
    clearData()
    clearSelection()
    previousLink = ''
    showSearchBar.value = false
    detailRequest++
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
    detailVisible.value = false
    currentRecord.value = undefined
    clearSelection()
  }
  onDeactivated(leave)
  onBeforeUnmount(leave)
</script>

<style lang="scss" scoped>
  // Keep the loading overlay visible while the table sizes columns against the first rows.
  .is-awaiting-rows :deep(.el-table__inner-wrapper) {
    visibility: hidden;
  }

  :deep(.el-tag.log-action-tag) {
    align-items: center;
    justify-content: center;
    min-height: 30px;
    line-height: 20px;

    .el-tag__content {
      line-height: inherit;
    }
  }
</style>
