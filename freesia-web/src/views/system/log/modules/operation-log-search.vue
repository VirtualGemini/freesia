<template>
  <FreesiaSearchBar
    ref="searchBarRef"
    v-model="formData"
    :items="formItems"
    @reset="handleReset"
    @search="handleSearch"
  />
</template>

<script setup lang="ts">
  import { useLogOptions } from './filter-options'
  import { pickerInstant } from '@/utils/time'
  import type { OperationLogQuery } from '@/api/log'
  import { LOG_RESULT_OPTIONS, OPERATION_TYPE_OPTIONS } from '../constants'

  type OperationLogSearchForm = {
    moduleName?: string
    operationType?: string
    username?: string
    result?: 0 | 1
    traceId?: string
    sessionId?: string
    accountId?: string
    targetType?: string
    targetId?: string
    outcomeCode?: string
    clientIp?: string
    operationTimeRange?: [string, string]
    recordTimeRange?: [string, string]
  }

  interface Props {
    modelValue: OperationLogSearchForm
  }

  interface Emits {
    (e: 'update:modelValue', value: OperationLogSearchForm): void
    (e: 'search', params: OperationLogQuery): void
    (e: 'reset'): void
  }

  const props = defineProps<Props>()
  const emit = defineEmits<Emits>()

  const { select, loadOptions } = useLogOptions('operation')
  defineExpose({ loadOptions })
  const searchBarRef = ref()
  const formData = computed({
    get: () => props.modelValue,
    set: (value) => emit('update:modelValue', value)
  })

  const formItems = computed(() => [
    {
      label: 'pages.system.log.operation.search.moduleName',
      key: 'moduleName',
      type: 'select',
      props: select('modules')
    },
    {
      label: 'pages.system.log.operation.search.operationType',
      key: 'operationType',
      type: 'select',
      props: { options: OPERATION_TYPE_OPTIONS, clearable: true }
    },
    {
      label: 'pages.system.log.common.search.username',
      key: 'username',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.common.search.result',
      key: 'result',
      type: 'select',
      props: { options: LOG_RESULT_OPTIONS, clearable: true }
    },
    {
      label: 'pages.system.log.common.search.traceId',
      key: 'traceId',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.common.search.sessionId',
      key: 'sessionId',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.common.search.accountId',
      key: 'accountId',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.operation.search.targetType',
      key: 'targetType',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.operation.search.targetId',
      key: 'targetId',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.operation.search.outcomeCode',
      key: 'outcomeCode',
      type: 'select',
      props: select('outcomeCodes')
    },
    {
      label: 'pages.system.log.common.search.clientIp',
      key: 'clientIp',
      type: 'input',
      clearable: true
    },
    {
      label: 'pages.system.log.operation.search.operationTimeRange',
      key: 'operationTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.system.log.common.search.placeholders.startTime',
        endPlaceholder: 'pages.system.log.common.search.placeholders.endTime',
        rangeSeparator: 'pages.system.log.common.search.rangeSeparator'
      }
    },
    {
      label: 'pages.system.log.common.search.recordTimeRange',
      key: 'recordTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.system.log.common.search.placeholders.startTime',
        endPlaceholder: 'pages.system.log.common.search.placeholders.endTime',
        rangeSeparator: 'pages.system.log.common.search.rangeSeparator'
      }
    }
  ])

  function handleReset() {
    emit('reset')
  }

  async function handleSearch(params: OperationLogSearchForm) {
    await searchBarRef.value.validate()
    emit('search', {
      moduleName: params.moduleName,
      operationType: params.operationType,
      username: params.username,
      result: params.result,
      traceId: params.traceId,
      sessionId: params.sessionId,
      accountId: params.accountId,
      targetType: params.targetType,
      targetId: params.targetId,
      outcomeCode: params.outcomeCode,
      clientIp: params.clientIp,
      operationTimeStart: pickerInstant(params.operationTimeRange?.[0]),
      operationTimeEnd: pickerInstant(params.operationTimeRange?.[1]),
      createTimeStart: pickerInstant(params.recordTimeRange?.[0]),
      createTimeEnd: pickerInstant(params.recordTimeRange?.[1])
    })
  }
</script>
