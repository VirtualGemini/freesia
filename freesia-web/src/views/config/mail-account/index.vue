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

    <ElCard class="freesia-table-card" :style="{ 'margin-top': showSearchBar ? '12px' : '0' }">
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
            <ElButton v-if="canOpenGroups" @click="groupDialogVisible = true" v-ripple>
              {{ t('pages.config.mailAccount.actions.group') }}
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
        :columns="columns"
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
    />
    <MailGroupDialog v-model:visible="groupDialogVisible" @changed="handleGroupChanged" />
  </div>
</template>

<style scoped>
  .mail-account-operation-buttons :deep(> *:last-child) {
    margin-right: 0;
  }
</style>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import {
    ElDropdown,
    ElDropdownItem,
    ElDropdownMenu,
    ElMessage,
    ElMessageBox,
    ElSwitch,
    ElTag
  } from 'element-plus'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTable } from '@/hooks/core/useTable'
  import { useAccountStore } from '@/store/modules/user'
  import { isHttpError } from '@/utils/http/error'
  import FreesiaButtonTable from '@/components/core/forms/freesia-button-table/index.vue'
  import MailAccountFormDialog from './components/MailAccountFormDialog.vue'
  import MailGroupDialog from './components/MailGroupDialog.vue'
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
  const { time, label, testResult } = useMailLabels()
  const user = useAccountStore()
  const active = ref(false)
  const owner = computed(() => (active.value ? user.info.accountId : undefined))
  const canQuery = computed(() => hasAuth('system:mail-account:query'))
  const canOpenGroups = computed(
    () => hasAuth('system:mail-group:query') || hasAuth('system:mail-group:create')
  )
  const searchForm = ref<SearchForm>({})
  const showSearchBar = ref(false)
  const selectedRows = ref<MailAccount[]>([])
  const searchGroups = ref<MailGroupOption[]>([])
  const dialogVisible = ref(false)
  const dialogMode = ref<DialogMode>('create')
  const groupDialogVisible = ref(false)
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
        { type: 'selection', width: 52 },
        { type: 'index', label: 'table.column.index', minWidth: 70 },
        {
          prop: 'name',
          label: 'pages.config.mailAccount.columns.name',
          minWidth: 160,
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
        { prop: 'priority', label: 'mail.account.priority', minWidth: 90, align: 'center' },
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
        { prop: 'failCount', label: 'mail.account.failCount', minWidth: 110, align: 'center' },
        {
          prop: 'nextRetryTime',
          label: 'mail.account.nextRetry',
          minWidth: 170,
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
          formatter: (row: MailAccount) => time(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.config.mailAccount.columns.updateTime',
          minWidth: 180,
          formatter: (row: MailAccount) => time(row.updateTime)
        },
        {
          prop: 'operation',
          label: 'pages.config.mailAccount.columns.operation',
          width: 168,
          fixed: 'right',
          align: 'left',
          formatter: renderOperationButtons
        }
      ]
    }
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
  function handleGroupChanged() {
    groupOptionsVersion++
    searchGroups.value = []
    refreshAccounts()
  }

  function renderOperationButtons(row: MailAccount) {
    return h('div', { class: 'mail-account-operation-buttons flex items-center' }, [
      hasAuth('system:mail-account:update')
        ? h(FreesiaButtonTable, { type: 'edit', onClick: () => openAccount('edit', row) })
        : null,
      hasAuth('system:mail-account:delete')
        ? h(FreesiaButtonTable, { type: 'delete', onClick: () => deleteRows([row], false) })
        : null,
      hasAuth('system:mail-account:test')
        ? h(
            ElDropdown,
            { trigger: 'click' },
            {
              default: () => h(FreesiaButtonTable, { type: 'more' }),
              dropdown: () =>
                h(ElDropdownMenu, {}, () =>
                  h(ElDropdownItem, { onClick: () => handleTest(row) }, () =>
                    t('pages.config.mailAccount.actions.test')
                  )
                )
            }
          )
        : null
    ])
  }

  async function openAccount(mode: DialogMode, row?: MailAccount) {
    const operation = mode === 'create' ? 'create' : 'update'
    const allowed = () =>
      owner.value && hasAuth(`system:mail-account:${operation}`) && (!row || canQuery.value)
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

  function canAct(action: string, version = viewVersion) {
    return (
      !!owner.value &&
      canQuery.value &&
      viewVersion === version &&
      hasAuth(`system:mail-account:${action}`)
    )
  }
  async function handleEnabledChange(row: MailAccount, enabled: boolean) {
    if (!canAct('enable') || pendingSwitches.has(row.id)) return
    const version = viewVersion
    pendingSwitches.add(row.id)
    try {
      await fetchMailAccountUpdateEnabled(row.id, enabled ? 1 : 0)
      if (!canAct('enable', version)) return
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
    if (testPending || !canAct('test')) return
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
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          inputValue: row.fromAddress,
          inputValidator: isMailAddress,
          inputErrorMessage: t('pages.config.mailAccount.messages.testEmailInvalid')
        }
      )
      if (!canAct('test', current)) return
      sending = ElMessage({
        message: t('pages.config.mailAccount.messages.testSending'),
        type: 'info',
        duration: 0
      })
      const facts = await fetchMailAccountTest(row.id, stripAddressSpaces(value), language)
      if (!canAct('test', current)) return
      ElMessage({
        message: testResult(facts),
        duration: 9000,
        showClose: true,
        type:
          facts.acceptance === 'ACCEPTED' &&
          facts.result === 'SMTP_ACCEPTED' &&
          facts.recordConfirmed === true &&
          facts.auditConfirmed === true
            ? 'success'
            : 'warning'
      })
    } catch (failure) {
      if (
        canAct('test', current) &&
        isHttpError(failure) &&
        (failure.isNetworkError || (failure.httpStatus ?? 0) >= 500)
      ) {
        ElMessage.warning(t('mail.account.testUnconfirmed'))
      }
    } finally {
      sending?.close()
      testPending = false
    }
  }

  function handleBatchDelete() {
    return deleteRows([...selectedRows.value], true)
  }
  async function deleteRows(rows: MailAccount[], batch: boolean) {
    if (deletePending || !rows.length || !canAct('delete')) return
    const current = viewVersion
    deletePending = true
    try {
      await ElMessageBox.confirm(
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
      if (!canAct('delete', current)) return
      if (batch) await fetchMailAccountDeleteBatch(rows.map((row) => row.id))
      else await fetchMailAccountDelete(rows[0].id)
      if (!canAct('delete', current)) return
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
      groupDialogVisible.value = false
      editDetail.value = undefined
      formProviders.value = []
      formGroups.value = []
      refreshAccounts()
    },
    { flush: 'sync' }
  )
  watch(canOpenGroups, (ok) => {
    if (!ok) groupDialogVisible.value = false
  })
</script>
