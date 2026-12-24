<template>
  <LogTable
    kind="api"
    :search-component="ApiLogSearch"
    :list="fetchApiLogList"
    :detail="fetchApiLogDetail"
    :event-columns="columns"
    :event-fields="[
      'requestMethod',
      'requestUri',
      'httpStatus',
      'businessCode',
      'costTimeMs',
      'requestSize',
      'responseSize'
    ]"
    time-field="apiTime"
    :hero="{ title: 'requestUri', prefix: 'requestMethod' }"
  />
</template>
<script setup lang="ts">
  import LogTable from '../components/LogTable.vue'
  import ApiLogSearch from '../modules/api-log-search.vue'
  import { fetchApiLogList, fetchApiLogDetail, type LogRecord } from '@/api/log'
  import type { ColumnOption } from '@/types/component'
  import { ElTag } from 'element-plus'
  import { formatFallback, formatCostTime, getHttpStatusTagType } from '../utils'
  defineOptions({ name: 'ApiLog' })
  const columns: ColumnOption<LogRecord>[] = [
    {
      prop: 'requestMethod',
      label: 'pages.system.log.api.columns.requestMethod',
      minWidth: 100,
      formatter: (row) =>
        !formatFallback(row.requestMethod)
          ? ''
          : h(ElTag, { effect: 'plain' }, () => formatFallback(row.requestMethod))
    },
    {
      prop: 'requestUri',
      label: 'pages.system.log.api.columns.requestUri',
      minWidth: 300,
      showOverflowTooltip: false
    },
    {
      prop: 'httpStatus',
      label: 'pages.system.log.api.columns.httpStatus',
      minWidth: 110,
      formatter: (row) =>
        !formatFallback(row.httpStatus)
          ? ''
          : h(ElTag, { type: getHttpStatusTagType(row.httpStatus as number) }, () =>
              formatFallback(row.httpStatus)
            )
    },
    { prop: 'businessCode', label: 'pages.system.log.api.columns.businessCode', minWidth: 110 },
    {
      prop: 'costTimeMs',
      sortable: true,
      label: 'pages.system.log.common.columns.costTime',
      minWidth: 105,
      formatter: (row) => formatCostTime(row.costTimeMs as number)
    }
  ]
</script>
