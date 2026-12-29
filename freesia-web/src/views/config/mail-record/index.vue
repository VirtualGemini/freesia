<template>
  <div class="freesia-full-height">
    <template v-if="canQuery">
      <FreesiaSearchBar
        v-show="showSearchBar"
        v-model="searchForm"
        :items="searchItems"
        @search="handleSearch"
        @reset="resetSearchParams"
      />
      <ElCard
        class="freesia-table-card"
        :style="{ 'margin-top': canQuery && showSearchBar ? '12px' : '0' }"
      >
        <FreesiaTableHeader
          v-model:columns="columnChecks"
          v-model:showSearchBar="showSearchBar"
          :loading="loading"
          @refresh="refreshData"
        />
        <FreesiaTable
          row-key="id"
          :loading="loading"
          :data="data"
          :columns="displayColumns"
          :pagination="error ? undefined : pagination"
          @sort-change="page.reset"
          @pagination:size-change="handleSizeChange"
          @pagination:current-change="handleCurrentChange"
        />
      </ElCard>
      <MailRecordDetailDrawer
        v-model:visible="detailVisible"
        :record="detail"
        @closed="clearClosedDetail"
      />
    </template>
    <ElEmpty v-else :description="t('httpMsg.forbidden')" />
  </div>
</template>

<script setup lang="ts">
  import { adjacentPages } from '@/utils/table/adjacent-pages'
  import { fitTextColumn } from '@/utils/table/column-width'
  import { ElTag } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import type { ButtonMoreItem } from '@/components/core/forms/freesia-button-more/index.vue'
  import { operationColumn } from '@/components/core/forms/freesia-button-more/operation-column'
  import { viewAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTable } from '@/hooks/core/useTable'
  import { useAccountStore } from '@/store/modules/user'
  import {
    fetchMailRecordGet,
    fetchMailRecordPage,
    mailPurposes,
    mailResults,
    type MailRecord,
    type MailRecordDetail,
    type MailRecordQuery
  } from '@/api/mailRecord'
  import MailRecordDetailDrawer from './MailRecordDetail.vue'
  import { instant, mailTimeRange, resultTone, useMailLabels } from './presentation'

  defineOptions({ name: 'MailRecord' })
  const { hasAuth } = useAuth()
  const { t } = useI18n()
  const { time, label, confirmation } = useMailLabels()
  const user = useAccountStore()
  const active = ref(false)
  const canQuery = computed(() => hasAuth('system:mail-record:query'))
  const owner = computed(() => (active.value && canQuery.value ? user.info.accountId : undefined))
  const showSearchBar = useSearchBarVisibility()
  const detailVisible = ref(false)
  const detail = ref<MailRecordDetail>()
  let detailVersion = 0
  interface SearchForm extends Pick<MailRecordQuery, 'accountId' | 'purpose' | 'result'> {
    timeRange?: [string, string]
  }
  const searchForm = ref<SearchForm>({})

  const page = adjacentPages(async (params: MailRecordQuery) => {
    const result = await fetchMailRecordPage(params)
    return { ...result, current: result.page }
  }, 'page')
  const {
    columns,
    columnChecks,
    data,
    error,
    loading,
    pagination,
    getData,
    replaceSearchParams,
    resetSearchParams,
    handleSizeChange,
    handleCurrentChange,
    refreshData,
    cancelRequest,
    clearData
  } = useTable({
    core: {
      apiFn: page,
      immediate: false,
      apiParams: { page: 1, size: 20 },
      paginationKey: { current: 'page', size: 'size' },
      columnsFactory: () => [
        { type: 'globalIndex', label: 'table.column.index', width: 70 },
        {
          prop: 'createdAt',
          label: 'mail.record.createdAt',
          minWidth: 170,
          sortable: true,
          sortBy: (row: MailRecord) => Date.parse(row.createdAt),
          formatter: (row: MailRecord) => time(row.createdAt)
        },
        {
          prop: 'purpose',
          label: 'mail.record.purpose',
          minWidth: 170,
          formatter: (row: MailRecord) => label('purpose', row.purpose)
        },
        {
          prop: 'accountName',
          label: 'mail.record.account',
          minWidth: 145,
          showOverflowTooltip: true,
          formatter: (row: MailRecord) => row.accountName ?? ''
        },
        {
          prop: 'acceptance',
          label: 'mail.record.acceptance',
          minWidth: 128,
          formatter: (row: MailRecord) => label('acceptance', row.acceptance)
        },
        {
          prop: 'result',
          label: 'mail.record.result',
          minWidth: 196,
          formatter: (row: MailRecord) =>
            h(ElTag, { type: resultTone(row.result) }, () => label('result', row.result))
        },
        {
          prop: 'recordConfirmed',
          label: 'mail.record.recordConfirmed',
          minWidth: 132,
          formatter: (row: MailRecord) => confirmation(row.recordConfirmed)
        },
        {
          prop: 'attemptCount',
          label: 'mail.record.attemptCount',
          minWidth: 110,
          sortable: true,
          sortBy: (row: MailRecord) => row.attemptCount ?? -1,
          formatter: (row: MailRecord) => row.attemptCount ?? ''
        },
        {
          prop: 'targets',
          label: 'mail.record.targets',
          minWidth: 120,
          sortable: true,
          sortBy: 'targets.length',
          formatter: (row: MailRecord) => row.targets.length
        },
        operationColumn('pages.config.mailAccount.columns.operation', buildActionList)
      ]
    }
  })
  const displayColumns = computed(() => fitTextColumn(columns.value, 'accountName', data.value))

  function buildActionList(row: MailRecord): ButtonMoreItem[] {
    return [{ ...viewAction, label: 'mail.record.sendDetails', onSelect: () => openDetail(row.id) }]
  }

  const searchItems = computed(() => {
    // A records-only viewer must never enumerate account configuration, including deleted accounts.
    const accounts = new Map<string, string>()
    for (const row of data.value) {
      if (row.accountId) accounts.set(row.accountId, row.accountName ?? row.accountId)
    }
    return [
      {
        key: 'timeRange',
        label: 'mail.record.timeRange',
        type: 'datetimerange',
        props: mailTimeRange
      },
      {
        key: 'purpose',
        label: 'mail.record.purpose',
        type: 'select',
        props: {
          clearable: true,
          options: mailPurposes.map((value) => ({ value, label: `mail.purpose.${value}` }))
        }
      },
      {
        key: 'accountId',
        label: 'mail.record.account',
        type: 'select',
        props: {
          clearable: true,
          filterable: true,
          allowCreate: true,
          defaultFirstOption: true,
          placeholder: t('mail.record.accountHint'),
          options: [...accounts].map(([value, label]) => ({ value, label }))
        }
      },
      {
        key: 'result',
        label: 'mail.record.result',
        type: 'select',
        props: {
          clearable: true,
          options: mailResults.map((value) => ({ value, label: `mail.result.${value}` }))
        }
      }
    ]
  })
  function handleSearch(form: SearchForm) {
    if (!owner.value) return
    replaceSearchParams({
      from: instant(form.timeRange?.[0]),
      to: instant(form.timeRange?.[1]),
      purpose: form.purpose,
      accountId: form.accountId,
      result: form.result
    })
    void getData()
  }
  async function openDetail(id: string) {
    if (!owner.value) return
    const current = ++detailVersion
    try {
      const response = await fetchMailRecordGet(id)
      if (current !== detailVersion || !owner.value) return
      detail.value = response
      detailVisible.value = true
    } catch {
      /* The server error is displayed; never open a detail from the page summary or cache. */
    }
  }
  async function clearClosedDetail() {
    // ElDrawer emits closed before updating its model. Keep the record through the exit transition.
    await nextTick()
    if (!detailVisible.value) detail.value = undefined
  }
  watch(
    owner,
    (id) => {
      detailVersion++
      page.reset()
      cancelRequest()
      clearData()
      detailVisible.value = false
      detail.value = undefined
      if (id) void refreshData()
    },
    { flush: 'sync' }
  )
  onMounted(() => {
    active.value = true
  })
  onActivated(() => {
    active.value = true
  })
  onDeactivated(() => {
    active.value = false
  })
  onBeforeUnmount(() => {
    active.value = false
  })
</script>
