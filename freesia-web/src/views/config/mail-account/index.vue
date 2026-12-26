<template>
  <div class="freesia-full-height">
    <FreesiaSearchBar
      v-if="canQuery"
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
        :show-search-bar="canQuery ? showSearchBar : undefined"
        @update:show-search-bar="showSearchBar = $event"
        :loading="loading"
        @refresh="refreshAccounts"
      >
        <template #left>
          <ElSpace wrap>
            <ElButton
              v-if="hasAuth('system:mail-account:create')"
              @click="openAccount('create')"
              v-ripple
            >
              {{ t('pages.config.mailAccount.actions.add') }}
            </ElButton>
            <ElButton
              v-if="canQuery && hasAuth('system:mail-account:delete')"
              class="freesia-batch-delete"
              type="danger"
              plain
              :disabled="selectedRows.length === 0"
              @click="handleBatchDelete"
              v-ripple
            >
              {{ t('common.batchDelete') }}
            </ElButton>
          </ElSpace>
        </template>
      </FreesiaTableHeader>

      <FreesiaTable
        v-if="canQuery"
        row-key="id"
        :loading="loading"
        :data="data"
        :columns="displayColumns"
        :pagination="error ? undefined : pagination"
        @selection-change="handleSelectionChange"
        @pagination:size-change="handleSizeChange"
        @pagination:current-change="handleCurrentChange"
      />
    </ElCard>

    <MailAccountFormDialog
      v-model:visible="dialogVisible"
      :dialog-mode="dialogMode"
      :detail="editDetail"
      :group-options="formGroups"
      :providers="formProviders"
      @saved="refreshAccounts"
      @closed="releaseForm"
    />
  </div>
</template>

<script setup lang="ts">
  import { fitTextColumn } from '@/utils/table/column-width'
  import { confirmAction } from '@/utils/ui/confirm'
  import { useI18n } from 'vue-i18n'
  import { ElMessage, ElMessageBox, ElSwitch, ElTag } from 'element-plus'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTable } from '@/hooks/core/useTable'
  import { useAccountStore } from '@/store/modules/user'
  import { isHttpError } from '@/utils/http/error'
  import { logger } from '@/utils/sys/logger'
  import type { ButtonMoreItem } from '@/components/core/forms/freesia-button-more/index.vue'
  import { operationColumn } from '@/components/core/forms/freesia-button-more/operation-column'
  import { editAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import MailAccountFormDialog from './components/MailAccountFormDialog.vue'
  import { isMailAddress, stripAddressSpaces } from './form'
  import { instant, mailTimeRange, useMailLabels } from '../mail-record/presentation'
  import {
    fetchMailAccountDelete,
    fetchMailAccountDeleteBatch,
    fetchMailAccountGet,
    fetchMailAccountPage,
    fetchMailAccountProviders,
    fetchMailAccountTest,
    fetchMailAccountUpdateEnabled,
    fetchMailGroupList,
    fetchMailGroupOptions,
    type MailAccount,
    type MailAccountQuery,
    type MailGroupOption,
    type MailProvider
  } from '@/api/mail'

  defineOptions({ name: 'MailAccount' })
  type DialogMode = 'create' | 'edit'
  interface SearchForm
    extends Pick<MailAccountQuery, 'name' | 'groupId' | 'healthStatus' | 'enabled'> {
    createTimeRange?: [string, string]
    updateTimeRange?: [string, string]
  }
  const { hasAuth } = useAuth()
  const { t, locale } = useI18n()
  const { time, label, testResult, testFailure } = useMailLabels()
  const user = useAccountStore()
  const active = ref(false)
  const owner = computed(() => (active.value ? user.info.accountId : undefined))
  const canQuery = computed(() => hasAuth('system:mail-account:query'))
  const searchForm = ref<SearchForm>({})
  const showSearchBar = useSearchBarVisibility()
  const selectedRows = ref<MailAccount[]>([])
  const searchGroups = ref<MailGroupOption[]>([])
  function releaseForm() {
    if (dialogVisible.value) return
    editDetail.value = undefined
    formGroups.value = []
    formProviders.value = []
  }
  const dialogVisible = ref(false)
  const dialogMode = ref<DialogMode>('create')
  const editDetail = ref<MailAccount>()
  const formGroups = ref<MailGroupOption[]>([])
  const formProviders = ref<MailProvider[]>([])
  const pendingSwitches = reactive(new Set<string>())
  let openVersion = 0
  let viewVersion = 0
  let groupOptionsVersion = 0
  let testPending = false
  let deletePending = false

  async function page(params: MailAccountQuery) {
    const result = await fetchMailAccountPage(params)
    return { ...result, current: result.page }
  }
  const canBatch = computed(() => hasAuth('system:mail-account:delete'))
  const {
    resetColumns,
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
    refreshRemove,
    cancelRequest,
    clearData
  } = useTable({
    core: {
      apiFn: page,
      immediate: false,
      apiParams: { page: 1, size: 20 },
      paginationKey: { current: 'page', size: 'size' },
      columnsFactory: () => [
        ...(canBatch.value ? [{ type: 'selection' as const, width: 52 }] : []),
        { type: 'index', label: 'table.column.index', minWidth: 70 },
        {
          prop: 'name',
          label: 'pages.config.mailAccount.columns.name',
          minWidth: 240,
          showOverflowTooltip: true
        },
        {
          prop: 'username',
          label: 'pages.config.mailAccount.columns.username',
          minWidth: 190,
          showOverflowTooltip: true
        },
        {
          prop: 'groupName',
          label: 'pages.config.mailAccount.columns.group',
          minWidth: 120,
          showOverflowTooltip: true
        },
        {
          prop: 'priority',
          sortable: true,
          label: 'mail.account.priority',
          minWidth: 90,
          align: 'center'
        },
        {
          prop: 'healthStatus',
          label: 'pages.config.mailAccount.columns.healthStatus',
          minWidth: 130,
          align: 'center',
          formatter: (row: MailAccount) =>
            h(ElTag, { type: row.healthStatus === 'NORMAL' ? 'success' : 'warning' }, () =>
              label('health', row.healthStatus)
            )
        },
        {
          prop: 'failCount',
          sortable: true,
          label: 'mail.account.failCount',
          minWidth: 110,
          align: 'center'
        },
        {
          prop: 'nextRetryTime',
          label: 'mail.account.nextRetry',
          minWidth: 170,
          sortable: true,
          sortBy: (row: MailAccount) =>
            row.nextRetryTime ? Date.parse(row.nextRetryTime) : -Infinity,
          formatter: (row: MailAccount) => time(row.nextRetryTime)
        },
        {
          prop: 'enabled',
          label: 'pages.config.mailAccount.columns.enabled',
          minWidth: 100,
          formatter: (row: MailAccount) =>
            h(ElSwitch, {
              modelValue: row.enabled === 1,
              disabled: !hasAuth('system:mail-account:enable') || pendingSwitches.has(row.id),
              'onUpdate:modelValue': (val: string | number | boolean) =>
                handleEnabledChange(row, val === true)
            })
        },
        {
          prop: 'createTime',
          label: 'pages.config.mailAccount.columns.createTime',
          minWidth: 180,
          sortable: true,
          sortBy: (row: MailAccount) => Date.parse(row.createTime),
          formatter: (row: MailAccount) => time(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.config.mailAccount.columns.updateTime',
          minWidth: 180,
          sortable: true,
          sortBy: (row: MailAccount) => Date.parse(row.updateTime),
          formatter: (row: MailAccount) => time(row.updateTime)
        },
        operationColumn('pages.config.mailAccount.columns.operation', buildActionList, {
          available: () =>
            [
              'system:mail-account:update',
              'system:mail-account:test',
              'system:mail-account:delete'
            ].some(hasAuth)
        })
      ]
    }
  })
  const displayColumns = computed(() => fitTextColumn(columns.value, 'username', data.value))

  watch(canBatch, () => {
    selectedRows.value = []
    resetColumns?.()
  })

  const searchItems = computed(() => {
    const groups = new Map(data.value.map((row) => [row.groupId, row.groupName]))
    if (hasAuth('system:mail-group:query'))
      searchGroups.value.forEach((g) => groups.set(g.id, g.name))
    return [
      {
        label: 'pages.config.mailAccount.search.name',
        key: 'name',
        type: 'input',
        props: { clearable: true }
      },
      {
        label: 'pages.config.mailAccount.search.group',
        key: 'groupId',
        type: 'select',
        props: {
          clearable: true,
          filterable: true,
          allowCreate: true,
          defaultFirstOption: true,
          options: [...groups].map(([value, label]) => ({ value, label })),
          onVisibleChange: (open: boolean) => {
            if (open) void loadSearchGroups()
          }
        }
      },
      {
        label: 'pages.config.mailAccount.search.healthStatus',
        key: 'healthStatus',
        type: 'select',
        props: {
          clearable: true,
          options: ['NORMAL', 'AVOIDED', 'TRIAL'].map((value) => ({
            value,
            label: `mail.health.${value}`
          }))
        }
      },
      {
        label: 'pages.config.mailAccount.search.enabled',
        key: 'enabled',
        type: 'select',
        props: {
          clearable: true,
          options: [
            { label: 'common.status.enabled', value: 1 },
            { label: 'common.status.disabled', value: 0 }
          ]
        }
      },
      {
        label: 'pages.config.mailAccount.search.createTimeRange',
        key: 'createTimeRange',
        type: 'datetimerange',
        props: mailTimeRange
      },
      {
        label: 'pages.config.mailAccount.search.updateTimeRange',
        key: 'updateTimeRange',
        type: 'datetimerange',
        props: mailTimeRange
      }
    ]
  })

  function handleSearch(params: SearchForm) {
    if (!owner.value || !canQuery.value) return
    replaceSearchParams({
      name: params.name,
      groupId: params.groupId,
      healthStatus: params.healthStatus,
      enabled: params.enabled,
      createTimeStart: instant(params.createTimeRange?.[0]),
      createTimeEnd: instant(params.createTimeRange?.[1]),
      updateTimeStart: instant(params.updateTimeRange?.[0]),
      updateTimeEnd: instant(params.updateTimeRange?.[1])
    })
    void getData()
  }
  function refreshAccounts() {
    if (owner.value && canQuery.value) void refreshData()
  }
  function handleSelectionChange(rows: MailAccount[]) {
    selectedRows.value = rows
  }
  async function loadSearchGroups() {
    const current = ++groupOptionsVersion
    if (!owner.value || !canQuery.value || !hasAuth('system:mail-group:query')) return
    try {
      const list = await fetchMailGroupList()
      if (current === groupOptionsVersion && hasAuth('system:mail-group:query'))
        searchGroups.value = list.map(({ id, name, active }) => ({ id, name, active }))
    } catch {
      if (current === groupOptionsVersion) searchGroups.value = []
    }
  }

  function buildActionList(row: MailAccount): ButtonMoreItem[] {
    return [
      {
        ...editAction,
        label: 'pages.config.mailAccount.actions.edit',
        auth: 'system:mail-account:update',
        onSelect: () => openAccount('edit', row)
      },
      {
        key: 'test',
        label: 'pages.config.mailAccount.actions.test',
        icon: 'ri:send-ins-line',
        auth: 'system:mail-account:test',
        onSelect: () => handleTest(row)
      },
      {
        ...deleteAction,
        label: 'pages.config.mailAccount.actions.delete',
        auth: 'system:mail-account:delete',
        onSelect: () => deleteRows([row], false)
      }
    ]
  }

  async function openAccount(mode: DialogMode, row?: MailAccount) {
    const operation = mode === 'create' ? 'create' : 'update'
    const allowed = () =>
      owner.value &&
      hasAuth(
        operation === 'create' ? 'system:mail-account:create' : 'system:mail-account:update'
      ) &&
      (!row || canQuery.value)
    if (!allowed() || dialogVisible.value) return
    const current = ++openVersion
    try {
      const [groups, providers, detail] = await Promise.all([
        fetchMailGroupOptions(operation),
        fetchMailAccountProviders(),
        row ? fetchMailAccountGet(row.id) : undefined
      ])
      if (current !== openVersion || !allowed()) return
      dialogMode.value = mode
      formGroups.value = groups
      formProviders.value = providers
      editDetail.value = detail
      dialogVisible.value = true
    } catch {
      /* The HTTP layer presents the server error. No stale form is opened. */
    }
  }

  function canAct(permission: string, version = viewVersion) {
    return !!owner.value && canQuery.value && viewVersion === version && hasAuth(permission)
  }
  async function handleEnabledChange(row: MailAccount, enabled: boolean) {
    if (!canAct('system:mail-account:enable') || pendingSwitches.has(row.id)) return
    const version = viewVersion
    pendingSwitches.add(row.id)
    try {
      await fetchMailAccountUpdateEnabled(row.id, enabled ? 1 : 0)
      if (!canAct('system:mail-account:enable', version)) return
      row.enabled = enabled ? 1 : 0
      ElMessage.success(
        t(`pages.config.mailAccount.messages.${enabled ? 'enabledSuccess' : 'disabledSuccess'}`)
      )
      refreshAccounts()
    } catch {
      /* Keep the original switch value. */
    } finally {
      pendingSwitches.delete(row.id)
    }
  }

  async function handleTest(row: MailAccount) {
    if (testPending || !canAct('system:mail-account:test')) return
    testPending = true
    const current = viewVersion
    const language = locale.value
    let sending: ReturnType<typeof ElMessage> | undefined
    try {
      if (language !== 'zh' && language !== 'en') return
      const { value } = await ElMessageBox.prompt(
        t('pages.config.mailAccount.messages.testPromptPlaceholder'),
        t('pages.config.mailAccount.messages.testPromptTitle'),
        {
          closeOnClickModal: false,
          closeOnPressEscape: false,
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          inputValue: row.fromAddress,
          inputValidator: isMailAddress,
          inputErrorMessage: t('pages.config.mailAccount.messages.testEmailInvalid')
        }
      )
      if (!canAct('system:mail-account:test', current)) return
      sending = ElMessage({
        message: t('pages.config.mailAccount.messages.testSending'),
        type: 'info',
        duration: 0
      })
      const facts = await fetchMailAccountTest(row.id, stripAddressSpaces(value), language)
      if (!canAct('system:mail-account:test', current)) return
      if (facts.recordConfirmed !== true) logger.error('mailTestRecordUnconfirmed')
      if (facts.auditConfirmed !== true) logger.error('mailTestAuditUnconfirmed')
      const { success, message } = testResult(facts)
      if (success) ElMessage.success(message)
      else ElMessage.warning(message)
    } catch (failure) {
      if (!canAct('system:mail-account:test', current) || !isHttpError(failure)) return
      ElMessage(testFailure(failure))
    } finally {
      sending?.close()
      testPending = false
    }
  }

  function handleBatchDelete() {
    return deleteRows([...selectedRows.value], true)
  }
  async function deleteRows(rows: MailAccount[], batch: boolean) {
    if (deletePending || !rows.length || !canAct('system:mail-account:delete')) return
    const current = viewVersion
    deletePending = true
    try {
      await confirmAction(
        batch
          ? t('common.batchDeleteConfirm', { count: rows.length })
          : t('pages.config.mailAccount.messages.confirmDelete', { name: rows[0].name }),
        t(batch ? 'common.batchDeleteTitle' : 'pages.config.mailAccount.messages.deleteTitle'),
        {
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          type: 'warning'
        }
      )
      if (!canAct('system:mail-account:delete', current)) return
      if (batch) await fetchMailAccountDeleteBatch(rows.map((row) => row.id))
      else await fetchMailAccountDelete(rows[0].id)
      if (!canAct('system:mail-account:delete', current)) return
      ElMessage.success(
        t(batch ? 'common.batchDeleteSuccess' : 'pages.config.mailAccount.messages.deleteSuccess')
      )
      selectedRows.value = []
      void refreshRemove()
    } catch {
      /* Canceled or rejected; no optimistic deletion/replay. */
    } finally {
      deletePending = false
    }
  }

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
  watch(
    [owner, canQuery],
    () => {
      viewVersion++
      openVersion++
      groupOptionsVersion++
      cancelRequest()
      clearData()
      selectedRows.value = []
      searchGroups.value = []
      dialogVisible.value = false
      editDetail.value = undefined
      formProviders.value = []
      formGroups.value = []
      refreshAccounts()
    },
    { flush: 'sync' }
  )
</script>
