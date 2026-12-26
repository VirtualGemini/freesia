<template>
  <div v-if="canQuery" class="user-page freesia-full-height">
    <AccountSearch
      v-show="showSearchBar"
      v-model="searchForm"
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
      >
        <template #left>
          <ElSpace wrap>
            <ElButton v-if="hasAuth('system:account:create')" @click="showDialog('add')" v-ripple>
              {{ t('pages.system.account.actions.addAccount') }}
            </ElButton>
            <ElButton
              v-if="hasAuth('system:account:disable')"
              class="freesia-batch-disable"
              type="warning"
              plain
              :disabled="selectedRows.length === 0 || preparingLifecycle"
              @click="openLifecycle('disable', selectedRows)"
              v-ripple
            >
              {{ t('pages.system.account.lifecycle.batchDisable') }}
            </ElButton>
            <ElButton
              v-if="hasAuth('system:account:delete')"
              class="freesia-batch-delete"
              type="danger"
              plain
              :disabled="selectedRows.length === 0 || preparingLifecycle"
              @click="openLifecycle('delete', selectedRows)"
              v-ripple
            >
              {{ t('common.batchDelete') }}
            </ElButton>
          </ElSpace>
        </template>
      </FreesiaTableHeader>

      <FreesiaTable
        ref="freesiaTableRef"
        :loading="loading || loadingDetail"
        :data="data"
        :columns="columns"
        :pagination="pagination"
        @selection-change="handleSelectionChange"
        @pagination:size-change="handleSizeChange"
        @pagination:current-change="handleCurrentChange"
      />

      <AccountDialog
        v-model:visible="dialogVisible"
        :type="dialogType"
        :account-data="currentAccountData"
        :submitting="savingAccount"
        @submit="handleDialogSubmit"
        @closed="currentAccountData = {}"
      />
      <AccountLifecycleDialog
        v-model="lifecycleVisible"
        :action="lifecycleAction"
        :accounts="lifecycleTargets"
        :initial-preview="lifecyclePreview"
        :batch="lifecycleBatch"
        @completed="handleLifecycleCompleted"
      />
      <AccountDetailDrawer
        v-model:visible="detailVisible"
        :detail="currentAccountDetail"
        @closed="releaseDetail"
      />
      <AccountEditDrawer
        v-model:visible="editVisible"
        :detail="currentAccountDetail"
        @closed="releaseDetail"
        @saved="handleAccountSaved"
      />
    </ElCard>
  </div>
</template>

<script setup lang="ts">
  import { useOverlayPreparation } from '@/hooks/core/useOverlayPreparation'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import { refreshDynamicNavigation } from '@/router/guards/beforeEach'
  import { useRouter } from 'vue-router'
  import { getActiveStatusConfig } from './active-status'
  import type { ButtonMoreItem } from '@/components/core/forms/freesia-button-more/index.vue'
  import { operationColumn } from '@/components/core/forms/freesia-button-more/operation-column'
  import {
    viewAction,
    editAction,
    deleteAction
  } from '@/components/core/forms/freesia-button-more/row-actions'
  import { useTable } from '@/hooks/core/useTable'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import {
    fetchCreateAccount,
    fetchAccountDeletionPreview,
    fetchAccountStatusPreview,
    fetchGetAccountDetailCard,
    fetchGetAccountList,
    fetchUpdateAccount,
    type AccountDeletionPreview,
    type AccountStatusPreview
  } from '@/api/system-manage'
  import AccountSearch from './modules/user-search.vue'
  import AccountDialog from './modules/user-dialog.vue'
  import AccountDetailDrawer from './modules/account-detail-drawer.vue'
  import AccountEditDrawer from './modules/account-edit-drawer.vue'
  import AccountLifecycleDialog from './modules/account-lifecycle-dialog.vue'
  import FreesiaOverflowTooltip from '@/components/core/base/freesia-overflow-tooltip/index.vue'
  import FreesiaAccountAvatar from '@/components/core/media/freesia-account-avatar/index.vue'
  import { ElTag } from 'element-plus'
  import { useAccountStore } from '@/store/modules/user'
  import { DialogType } from '@/types'
  import { useI18n } from 'vue-i18n'
  import { HttpError } from '@/utils/http/error'
  import { logger } from '@/utils/sys/logger'
  import { formatDisplayTime } from '@/utils/time'

  defineOptions({ name: 'Account' })

  type AccountListItem = Api.SystemManage.AccountListItem

  const { hasAuth } = useAuth()
  const router = useRouter()
  const canQuery = computed(() => hasAuth('system:account:query'))
  const account = useAccountStore()
  const canOpenEditor = (row: AccountListItem) => {
    if (row.protectedAccount) {
      return account.activeUserId === row.accountId && hasAuth('system:account:update')
    }
    return [
      'system:account:update',
      'system:account:assign-role',
      'system:account:transfer',
      'system:account:enable',
      'system:account:disable',
      'system:account:reset-password',
      'system:account:manage-security-email',
      'system:account:reset-totp',
      'system:account:disable-email-mfa'
    ].some(hasAuth)
  }
  const { t } = useI18n()

  const dialogType = ref<DialogType>('add')
  const dialogVisible = ref(false)
  const { pending: savingAccount, submit: saveForm } = useFormSubmission(dialogVisible)
  const currentAccountData = ref<Partial<AccountListItem>>({})
  const detailVisible = ref(false)
  const editVisible = ref(false)
  const currentAccountDetail = ref<Api.SystemManage.AccountDetailCard>()
  const freesiaTableRef = ref()
  const selectedRows = ref<AccountListItem[]>([])
  const showSearchBar = useSearchBarVisibility()
  const lifecycleVisible = ref(false)
  const lifecycleAction = ref<'disable' | 'delete'>('disable')
  const lifecycleTargets = ref<AccountListItem[]>([])
  const lifecyclePreview = ref<AccountDeletionPreview | AccountStatusPreview>()
  const lifecycleBatch = ref(true)
  const { preparing, prepare, cancel } = useOverlayPreparation<'detail' | 'edit' | 'lifecycle'>()
  const preparingLifecycle = computed(() => preparing.value === 'lifecycle')

  const searchForm = ref({
    username: undefined,
    email: undefined,
    remark: undefined,
    status: undefined,
    activeStatus: undefined,
    createTimeRange: undefined as [string, string] | undefined,
    updateTimeRange: undefined as [string, string] | undefined
  })

  const ACCOUNT_STATUS_CONFIG = {
    '1': { type: 'success' as const, textKey: 'pages.system.account.status.enabled' },
    '2': { type: 'info' as const, textKey: 'pages.system.account.status.disabled' },
    '3': { type: 'warning' as const, textKey: 'pages.system.account.status.abnormal' }
  } as const

  const getAccountStatusConfig = (status: string) =>
    ACCOUNT_STATUS_CONFIG[status as keyof typeof ACCOUNT_STATUS_CONFIG] || {
      type: 'info' as const,
      textKey: 'common.status.unknown'
    }

  const canBatch = computed(
    () => hasAuth('system:account:delete') || hasAuth('system:account:disable')
  )
  const {
    resetColumns,
    columns,
    columnChecks,
    data,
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
      immediate: canQuery.value,
      apiFn: fetchGetAccountList,
      apiParams: {
        current: 1,
        size: 20,
        ...searchForm.value
      },
      columnsFactory: () => [
        ...(canBatch.value
          ? [
              {
                type: 'selection' as const,
                width: 52,
                selectable: (row: AccountListItem) => !row.protectedAccount
              }
            ]
          : []),
        { type: 'index', minWidth: 96, label: t('table.column.index') },
        {
          prop: 'accountInfo',
          label: 'pages.system.account.columns.accountInfo',
          minWidth: 400,
          showOverflowTooltip: false,
          formatter: (row: AccountListItem) =>
            h('div', { class: 'user flex-c' }, [
              h(FreesiaAccountAvatar, {
                class: 'size-9.5 rounded-md',
                path: row.avatar,
                label: row.nickname || row.username
              }),
              h('div', { class: 'ml-2 min-w-0' }, [
                h(FreesiaOverflowTooltip, { class: 'user-name', text: row.username }),
                row.email?.trim()
                  ? h(FreesiaOverflowTooltip, { class: 'email', text: row.email })
                  : null
              ])
            ])
        },
        {
          prop: 'status',
          label: 'pages.system.account.columns.accountStatus',
          minWidth: 150,
          formatter: (row: AccountListItem) => {
            if (!row.status) return ''
            const statusConfig = getAccountStatusConfig(row.status)
            return h(ElTag, { type: statusConfig.type }, () => t(statusConfig.textKey))
          }
        },
        {
          prop: 'activeStatus',
          label: 'pages.system.account.columns.activeStatus',
          minWidth: 150,
          formatter: (row: AccountListItem) => {
            if (!row.activeStatus) return ''
            const activeConfig = getActiveStatusConfig(row.activeStatus)
            return h(ElTag, { type: activeConfig.type, effect: 'plain' }, () =>
              t(activeConfig.textKey)
            )
          }
        },
        {
          prop: 'remark',
          label: 'pages.system.account.columns.remark',
          minWidth: 260,
          showOverflowTooltip: true,
          formatter: (row: AccountListItem) => row.remark ?? ''
        },
        {
          prop: 'createTime',
          label: 'pages.system.account.columns.createTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: AccountListItem) => formatDisplayTime(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.system.account.columns.updateTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: AccountListItem) => formatDisplayTime(row.updateTime)
        },
        operationColumn('pages.system.account.columns.operation', buildActionList)
      ]
    }
  })
  watch(canBatch, () => {
    selectedRows.value = []
    resetColumns?.()
  })

  function buildActionList(row: AccountListItem): ButtonMoreItem[] {
    const items: ButtonMoreItem[] = [
      {
        ...viewAction,
        label: 'pages.system.account.detailCard.title',
        auth: 'system:account:query',
        onSelect: () => openDrawer(row, 'detail')
      }
    ]
    if (canOpenEditor(row)) {
      items.push({
        ...editAction,
        label: 'pages.system.account.editDrawer.title',
        onSelect: () => openDrawer(row, 'edit')
      })
    }
    if (!row.protectedAccount) {
      items.push({
        ...deleteAction,
        label: 'pages.system.account.lifecycle.delete',
        auth: 'system:account:delete',
        onSelect: () => deleteAccount(row)
      })
    }
    return items
  }

  // Keep the filter/page UI, not presence data, while a cached work tab is inactive.
  const loadingDetail = computed(() => preparing.value === 'detail' || preparing.value === 'edit')
  function closeEditors() {
    cancel()
    dialogVisible.value = false
    editVisible.value = false
    detailVisible.value = false
  }
  watch(canQuery, (allowed) => {
    if (!allowed) {
      closeEditors()
      currentAccountDetail.value = undefined
      currentAccountData.value = {}
    }
  })
  let reentering = false
  onDeactivated(() => {
    closeEditors()
    reentering = true
    cancelRequest()
    clearData()
  })
  onActivated(() => {
    if (!reentering) return
    reentering = false
    if (canQuery.value) void refreshData()
  })

  const handleSearch = (params: Api.SystemManage.AccountSearchParams) => {
    replaceSearchParams(params)
    getData(undefined, { operationLogQuery: true })
  }

  const showDialog = (type: DialogType, row?: AccountListItem): void => {
    cancel()
    dialogType.value = type
    currentAccountData.value = row || {}
    dialogVisible.value = true
  }

  const openDrawer = (row: AccountListItem, mode: 'detail' | 'edit') =>
    prepare(mode, async (current) => {
      try {
        const detail = await fetchGetAccountDetailCard(row.accountId)
        if (!current() || !canQuery.value || (mode === 'edit' && !canOpenEditor(row))) return
        currentAccountDetail.value = detail
        if (mode === 'edit') editVisible.value = true
        else detailVisible.value = true
      } catch (error) {
        if (!(error instanceof HttpError)) {
          logger.error('accountDetail', error)
        }
      }
    })

  const openLifecycle = async (
    action: 'disable' | 'delete',
    accounts: AccountListItem[],
    batch = true
  ) => {
    if (accounts.length === 0 || preparingLifecycle.value || lifecycleVisible.value) return
    const selected = [...accounts]
    await prepare('lifecycle', async (current) => {
      try {
        const ids = selected.map((account) => account.accountId)
        const preview =
          action === 'delete'
            ? await fetchAccountDeletionPreview(ids)
            : await fetchAccountStatusPreview(ids, action)
        if (
          !current() ||
          !canQuery.value ||
          !hasAuth(action === 'delete' ? 'system:account:delete' : 'system:account:disable')
        )
          return
        if (!batch && 'blockedAccounts' in preview && preview.blockedAccounts.length) {
          ElMessage.warning(t('pages.system.account.lifecycle.disableBeforeDelete'))
          return
        }
        // Open with a complete authoritative snapshot, never an empty dialog that grows later.
        lifecycleAction.value = action
        lifecycleTargets.value = selected
        lifecyclePreview.value = preview
        lifecycleBatch.value = batch
        lifecycleVisible.value = true
      } catch (failure) {
        if (!current()) return
        ElMessage.error(
          failure instanceof HttpError
            ? failure.message
            : t('pages.system.account.lifecycle.previewFailed')
        )
      }
    })
  }

  const deleteAccount = (account: AccountListItem) => {
    if (account.protectedAccount) return
    if (account.status !== '2') {
      ElMessage.warning(t('pages.system.account.lifecycle.disableBeforeDelete'))
      return
    }
    void openLifecycle('delete', [account], false)
  }

  const handleLifecycleCompleted = async () => {
    freesiaTableRef.value?.elTableRef?.clearSelection()
    selectedRows.value = []
    await refreshData()
  }

  function releaseDetail() {
    if (!detailVisible.value && !editVisible.value) currentAccountDetail.value = undefined
  }

  const handleAccountSaved = async () => {
    if (currentAccountDetail.value?.account.accountId === account.activeUserId) {
      await refreshDynamicNavigation(router)
    }
    if (canQuery.value) await refreshData()
  }

  const handleDialogSubmit = (payload: Api.SystemManage.AccountSaveCommand) =>
    saveForm(async (current) => {
      if (
        !canQuery.value ||
        !hasAuth(dialogType.value === 'add' ? 'system:account:create' : 'system:account:update')
      )
        return
      try {
        if (dialogType.value === 'add') {
          await fetchCreateAccount(payload)
          if (!current()) return
          ElMessage.success(t('pages.system.account.messages.createSuccess'))
        } else if (currentAccountData.value.accountId) {
          await fetchUpdateAccount(currentAccountData.value.accountId, payload)
          if (!current()) return
          ElMessage.success(t('pages.system.account.messages.updateSuccess'))
        }
        dialogVisible.value = false
        // currentAccountData 在 @closed 事件中清空，避免关闭动画期间表单闪烁
        refreshData()
      } catch (error) {
        if (!(error instanceof HttpError)) {
          logger.error('accountSave', error)
        }
      }
    })

  const handleSelectionChange = (selection: AccountListItem[]): void => {
    selectedRows.value = selection
  }
</script>

<style scoped>
  .user {
    align-items: center;
    min-width: 0;
    min-height: 3em;
  }

  .user-name,
  .email {
    margin: 0;
    line-height: 1.5;
  }

  .user-name {
    color: var(--el-text-color-primary);
  }

  .email {
    color: var(--el-text-color-secondary);
    word-break: break-all;
  }

  @media (width <= 768px) {
    .user-name,
    .email {
      white-space: normal;
    }
  }
</style>
