<template>
  <LogTable
    kind="operation"
    :search-component="OperationLogSearch"
    :list="fetchOperationLogList"
    :detail="fetchOperationLogDetail"
    :delete-logs="fetchDeleteOperationLogs"
    :clean="fetchCleanOperationLogs"
    :event-columns="columns"
    :event-fields="[
      'moduleName',
      'actionName',
      'operationType',
      'targetType',
      'targetId',
      'outcomeCode',
      'correlationId'
    ]"
    time-field="operationTime"
    :hero="{ title: 'actionName' }"
  />
</template>
<script setup lang="ts">
  import LogTable from '../components/LogTable.vue'
  import OperationLogSearch from '../modules/operation-log-search.vue'
  import {
    fetchOperationLogList,
    fetchOperationLogDetail,
    fetchDeleteOperationLogs,
    fetchCleanOperationLogs,
    type LogRecord
  } from '@/api/log'
  import type { ColumnOption } from '@/types/component'
  import { ElTag } from 'element-plus'
  import { formatFallback } from '../utils'
  import { useI18n } from 'vue-i18n'
  const { t, te } = useI18n()
  function label(group: string, value: unknown) {
    const key = `pages.system.log.operation.${group}.${value}`
    return te(key) ? t(key) : formatFallback(value)
  }
  defineOptions({ name: 'OperationLog' })
  const columns: ColumnOption<LogRecord>[] = [
    { prop: 'moduleName', label: 'pages.system.log.operation.columns.moduleName', minWidth: 140 },
    {
      prop: 'actionName',
      label: 'pages.system.log.operation.columns.actionName',
      minWidth: 270,
      formatter: (row) => h(ElTag, { effect: 'plain' }, () => formatFallback(row.actionName))
    },
    {
      prop: 'operationType',
      label: 'pages.system.log.operation.columns.operationType',
      minWidth: 130,
      formatter: (row) => label('types', row.operationType)
    },
    { prop: 'targetType', label: 'pages.system.log.operation.detail.targetType', minWidth: 145 },
    {
      prop: 'targetId',
      label: 'pages.system.log.operation.detail.targetId',
      minWidth: 205,
      showOverflowTooltip: true
    },
    { prop: 'outcomeCode', label: 'pages.system.log.operation.detail.outcomeCode', minWidth: 120 }
  ]
</script>
