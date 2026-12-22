<template>
  <LogTable
    kind="login"
    :search-component="LoginLogSearch"
    :list="fetchLoginLogList"
    :detail="fetchLoginLogDetail"
    :delete-logs="fetchDeleteLoginLogs"
    :clean="fetchCleanLoginLogs"
    :event-columns="columns"
    :event-fields="['eventType', 'loginMethod', 'stage', 'outcomeCode']"
    time-field="eventTime"
    :hero="{ title: 'eventType' }"
  />
</template>
<script setup lang="ts">
  import LogTable from '../components/LogTable.vue'
  import LoginLogSearch from '../modules/login-log-search.vue'
  import {
    fetchLoginLogList,
    fetchLoginLogDetail,
    fetchDeleteLoginLogs,
    fetchCleanLoginLogs,
    type LogRecord
  } from '@/api/log'
  import type { ColumnOption } from '@/types/component'
  import { ElTag } from 'element-plus'
  import { formatClient, formatFallback, stageTagType } from '../utils'
  import { useI18n } from 'vue-i18n'
  const { t, te } = useI18n()
  function client(value: unknown) {
    return formatClient(value, t('pages.system.log.common.unknown'))
  }
  function label(group: string, value: unknown) {
    const key = `pages.system.log.login.${group}.${value}`
    return te(key) ? t(key) : formatFallback(value)
  }
  defineOptions({ name: 'LoginLog' })
  const columns: ColumnOption<LogRecord>[] = [
    {
      prop: 'eventType',
      label: 'pages.system.log.login.columns.eventType',
      minWidth: 125,
      formatter: (row) => label('eventTypes', row.eventType)
    },
    {
      prop: 'loginMethod',
      label: 'pages.system.log.login.columns.loginMethod',
      minWidth: 165,
      formatter: (row) => label('methods', row.loginMethod)
    },
    {
      prop: 'stage',
      label: 'pages.system.log.login.detail.stage',
      minWidth: 130,
      formatter: (row) =>
        h(ElTag, { effect: 'plain', type: stageTagType(row.stage), class: 'log-action-tag' }, () =>
          formatFallback(row.stage)
        )
    },
    { prop: 'outcomeCode', label: 'pages.system.log.login.detail.outcomeCode', minWidth: 160 },
    {
      prop: 'browser',
      label: 'pages.system.log.login.columns.browserOs',
      minWidth: 170,
      formatter: (row) => `${client(row.browser)} / ${client(row.os)}`
    }
  ]
</script>
