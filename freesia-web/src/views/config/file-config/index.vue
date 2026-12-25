<template>
  <div class="freesia-full-height">
    <FreesiaSearchBar
      v-if="canQuery"
      v-show="showSearchBar"
      v-model="searchForm"
      :items="searchItems"
      @search="handleSearch"
      @reset="handleReset"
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
        @refresh="canQuery && refreshData()"
      >
        <template #left>
          <ElSpace wrap>
            <ElButton
              v-if="canCreate"
              :disabled="!supportedStorageTypes.length"
              @click="openCreateDialog"
              v-ripple
            >
              {{ t('pages.config.fileConfig.actions.addConfig') }}
            </ElButton>
            <ElButton
              v-if="canQuery && canAccess('system:file-config:delete')"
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
        ref="freesiaTableRef"
        :loading="loading"
        :data="data"
        :columns="columns"
        :pagination="pagination"
        @selection-change="handleSelectionChange"
        @pagination:size-change="handleSizeChange"
        @pagination:current-change="handleCurrentChange"
      />
    </ElCard>

    <FileConfigDialog
      ref="dialog"
      :all-storage-options="allStorageOptions"
      :supported-storage-types="supportedStorageTypes"
      :can-create="canCreate"
      :can-update="canUpdate"
      @saved="handleSaved"
    />
  </div>
</template>

<script setup lang="ts">
  import { confirmAction } from '@/utils/ui/confirm'
  import { ElMessage, ElSwitch, ElTag } from 'element-plus'
  import { logger } from '@/utils/sys/logger'
  import { useI18n } from 'vue-i18n'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { useTable } from '@/hooks/core/useTable'
  import { formatDisplayTime, pickerInstant } from '@/utils/time'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { browserSessionId } from '@/utils/http/browser-session'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { editAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import {
    type FileConfig,
    fetchFileConfigDelete,
    fetchFileConfigDeleteBatch,
    fetchFileConfigGet,
    fetchFileConfigList,
    fetchFileConfigSetMaster,
    fetchFileConfigTest,
    fetchFileConfigUpdateEnabled,
    fetchSupportedFileStorages
  } from '@/api/file'

  import FileConfigDialog from './FileConfigDialog.vue'
  import { STORAGE_TYPES, type StorageType, type DialogMode } from './storage-form'

  defineOptions({ name: 'FileConfig' })

  type FileConfigSearchForm = {
    name?: string
    storage?: number
    enabled?: number
    createTimeRange?: [string, string]
    updateTimeRange?: [string, string]
  }

  const { hasAuth } = useAuth()
  const { t } = useI18n()
  const { width } = useViewportSize()

  const isMobile = computed(() => width.value <= 640)
  const supportedStorageTypes = ref<StorageType[]>([])

  const allStorageOptions = computed(() => [
    { label: t('pages.config.fileConfig.storage.db'), value: STORAGE_TYPES.DB },
    { label: t('pages.config.fileConfig.storage.local'), value: STORAGE_TYPES.LOCAL },
    { label: t('pages.config.fileConfig.storage.ftp'), value: STORAGE_TYPES.FTP },
    { label: t('pages.config.fileConfig.storage.sftp'), value: STORAGE_TYPES.SFTP },
    { label: t('pages.config.fileConfig.storage.s3'), value: STORAGE_TYPES.S3 }
  ])

  const searchForm = ref<FileConfigSearchForm>({
    name: undefined,
    storage: undefined,
    enabled: undefined,
    createTimeRange: undefined,
    updateTimeRange: undefined
  })
  const showSearchBar = useSearchBarVisibility()

  const searchItems = computed(() => [
    {
      label: 'pages.config.fileConfig.search.name',
      key: 'name',
      type: 'input',
      props: {
        clearable: true
      }
    },
    {
      label: 'pages.config.fileConfig.search.storage',
      key: 'storage',
      type: 'select',
      props: {
        clearable: true,
        options: allStorageOptions.value
      }
    },
    {
      label: 'pages.config.fileConfig.search.enabled',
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
      label: 'pages.config.fileConfig.search.createTimeRange',
      key: 'createTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.config.fileConfig.search.placeholders.startTime',
        endPlaceholder: 'pages.config.fileConfig.search.placeholders.endTime',
        rangeSeparator: 'pages.config.fileConfig.search.rangeSeparator'
      }
    },
    {
      label: 'pages.config.fileConfig.search.updateTimeRange',
      key: 'updateTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.config.fileConfig.search.placeholders.startTime',
        endPlaceholder: 'pages.config.fileConfig.search.placeholders.endTime',
        rangeSeparator: 'pages.config.fileConfig.search.rangeSeparator'
      }
    }
  ])

  const dialog = ref<InstanceType<typeof FileConfigDialog>>()
  const freesiaTableRef = ref()
  const selectedRows = ref<FileConfig[]>([])

  const canAccess = hasAuth
  const canQuery = computed(() => hasAuth('system:file-config:query'))
  const active = ref(false)
  const owner = computed(() => (active.value ? browserSessionId.value : ''))
  let viewVersion = 0
  let detailVersion = 0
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

  const canBatch = computed(() => canAccess('system:file-config:delete'))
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
    refreshRemove,
    refreshCreate,
    cancelRequest,
    clearData
  } = useTable({
    core: {
      immediate: false,
      apiFn: fetchFileConfigList,
      apiParams: {
        page: 1,
        size: 20
      },
      paginationKey: {
        current: 'page',
        size: 'size'
      },
      columnsFactory: () => [
        ...(canBatch.value ? [{ type: 'selection' as const, width: 52 }] : []),
        {
          type: 'index',
          label: t('table.column.index'),
          get minWidth() {
            return isMobile.value ? 68 : 96
          }
        },
        {
          prop: 'name',
          label: 'pages.config.fileConfig.columns.name',
          minWidth: 220,
          showOverflowTooltip: true
        },
        {
          prop: 'storage',
          label: 'pages.config.fileConfig.columns.storage',
          minWidth: 160,
          formatter: (row: FileConfig) =>
            h(ElTag, { type: getStorageTagType(row.storage) }, () => getStorageLabel(row.storage))
        },
        {
          prop: 'master',
          label: 'pages.config.fileConfig.columns.master',
          minWidth: 120,
          formatter: (row: FileConfig) =>
            h(ElTag, { type: row.master ? 'success' : 'info' }, () =>
              row.master ? t('common.status.yes') : t('common.status.no')
            )
        },
        {
          prop: 'enabled',
          label: 'pages.config.fileConfig.columns.enabled',
          minWidth: 132,
          formatter: (row: FileConfig) =>
            h(ElSwitch, {
              modelValue: row.enabled === 1,
              disabled: !canAccess('system:file-config:enable'),
              'onUpdate:modelValue': (val: string | number | boolean) =>
                handleEnabledChange(row, !!val)
            })
        },
        {
          prop: 'remark',
          label: 'pages.config.fileConfig.columns.remark',
          minWidth: 240,
          showOverflowTooltip: true,
          formatter: (row: FileConfig) => row.remark ?? ''
        },
        {
          prop: 'createTime',
          label: 'pages.config.fileConfig.columns.createTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: FileConfig) => formatDisplayTime(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.config.fileConfig.columns.updateTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: FileConfig) => formatDisplayTime(row.updateTime)
        },
        {
          prop: 'operation',
          available: () =>
            ['update', 'master', 'test', 'delete'].some((action) =>
              hasAuth(`system:file-config:${action}`)
            ),
          label: 'pages.config.fileConfig.columns.operation',
          width: 120,
          get fixed() {
            return isMobile.value ? false : ('right' as const)
          },
          formatter: (row: FileConfig) => h(FreesiaButtonMore, { list: buildActionList(row) })
        }
      ]
    }
  })
  watch(canBatch, () => {
    selectedRows.value = []
    resetColumns?.()
  })

  function isSupportedStorage(storage: number): storage is StorageType {
    return supportedStorageTypes.value.includes(storage as StorageType)
  }

  async function loadSupportedStorageTypes() {
    const version = viewVersion
    const supported = await fetchSupportedFileStorages()
    if (version !== viewVersion) return
    supportedStorageTypes.value = supported.filter((item): item is StorageType =>
      Object.values(STORAGE_TYPES).includes(item as StorageType)
    )
  }

  const unknownStorages = new Set<number>()
  function getStorageLabel(storage: number) {
    const label = allStorageOptions.value.find((item) => item.value === storage)?.label
    if (label) return label
    if (!unknownStorages.has(storage)) {
      unknownStorages.add(storage)
      logger.error('storageUnsupported', storage)
    }
    return t('pages.config.fileConfig.messages.unavailableDetail')
  }

  function getStorageTagType(storage: number) {
    switch (storage) {
      case STORAGE_TYPES.LOCAL:
        return 'info'
      case STORAGE_TYPES.FTP:
        return 'warning'
      case STORAGE_TYPES.SFTP:
        return 'danger'
      case STORAGE_TYPES.S3:
        return 'primary'
      case STORAGE_TYPES.DB:
        return 'success'
      default:
        return 'info'
    }
  }

  function buildActionList(row: FileConfig): ButtonMoreItem[] {
    const items: ButtonMoreItem[] = [
      {
        ...editAction,
        label: 'pages.config.fileConfig.actions.edit',
        auth: 'system:file-config:update',
        onSelect: () => openEdit(row)
      }
    ]
    if (isSupportedStorage(row.storage)) {
      if (row.enabled === 1 && !row.master) {
        items.push({
          key: 'master',
          label: 'pages.config.fileConfig.actions.setMaster',
          icon: 'ri:shut-down-line',
          auth: 'system:file-config:master',
          onSelect: () => handleSetMaster(row)
        })
      }
      items.push({
        key: 'test',
        label: 'pages.config.fileConfig.actions.test',
        icon: 'ri:tools-line',
        auth: 'system:file-config:test',
        onSelect: () => handleTestConfig(row)
      })
    }
    items.push({
      ...deleteAction,
      label: 'pages.config.fileConfig.actions.delete',
      auth: 'system:file-config:delete',
      onSelect: () => handleDelete(row)
    })
    return items
  }

  function resolveConfigId(row?: Pick<FileConfig, 'id'>) {
    const configId = row?.id?.trim()
    if (!configId) {
      ElMessage.error(t('pages.config.fileConfig.messages.missingConfigId'))
      return null
    }
    return configId
  }

  function handleSaved(mode: DialogMode) {
    if (!canQuery.value) return
    if (mode === 'create') void refreshCreate()
    else void refreshData()
  }

  function openCreateDialog() {
    if (!canCreate.value) return
    detailVersion++
    dialog.value?.open()
  }

  async function openEdit(row: FileConfig) {
    if (!canUpdate.value) return
    const configId = resolveConfigId(row)
    if (!configId) return

    const version = ++detailVersion
    const detail = await fetchFileConfigGet(configId)
    if (version !== detailVersion || !canUpdate.value) return
    if (detail.id !== configId || detail.storage !== row.storage) {
      ElMessage.error(t('pages.config.fileConfig.messages.changed'))
      return
    }
    if (!isSupportedStorage(detail.storage)) {
      logger.error('storageUnsupported', detail.storage)
      ElMessage.error(t('pages.config.fileConfig.messages.unavailableDetail'))
      return
    }
    dialog.value?.open(detail)
  }

  function handleSearch(params: FileConfigSearchForm) {
    replaceSearchParams({
      name: params.name,
      storage: params.storage,
      enabled: params.enabled,
      createTimeStart: pickerInstant(params.createTimeRange?.[0]),
      createTimeEnd: pickerInstant(params.createTimeRange?.[1]),
      updateTimeStart: pickerInstant(params.updateTimeRange?.[0]),
      updateTimeEnd: pickerInstant(params.updateTimeRange?.[1]),
      page: 1
    })
    getData(undefined, { operationLogQuery: true })
  }

  function handleReset() {
    searchForm.value = {
      name: undefined,
      storage: undefined,
      enabled: undefined,
      createTimeRange: undefined,
      updateTimeRange: undefined
    }
    void resetSearchParams()
  }

  const canUpdate = computed(() => canQuery.value && canAccess('system:file-config:update'))
  const canCreate = computed(() => hasAuth('system:file-config:create'))
  watch(
    [owner, canQuery, canCreate],
    () => {
      viewVersion++
      cancelRequest()
      clearData()
      selectedRows.value = []
      detailVersion++
      dialog.value?.close()
      supportedStorageTypes.value = []
      if (owner.value && canQuery.value) void refreshData()
      if (owner.value && (canQuery.value || canCreate.value)) void loadSupportedStorageTypes()
    },
    { flush: 'sync' }
  )

  async function handleEnabledChange(row: FileConfig, val: boolean) {
    if (!canAccess('system:file-config:enable')) return
    const configId = resolveConfigId(row)
    if (!configId) return

    const version = viewVersion
    if (!val && row.master) {
      await confirmAction(
        t('pages.config.fileConfig.messages.confirmDisableMaster'),
        t('pages.config.fileConfig.messages.disableMasterTitle'),
        {
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          type: 'warning'
        }
      )
    }

    if (version !== viewVersion) return
    await fetchFileConfigUpdateEnabled(configId, val ? 1 : 0)
    if (version !== viewVersion) return
    row.enabled = val ? 1 : 0
    if (!val) row.master = false
    ElMessage.success(
      val
        ? t('pages.config.fileConfig.messages.enabledSuccess')
        : t('pages.config.fileConfig.messages.disabledSuccess')
    )
  }

  async function handleSetMaster(row: FileConfig) {
    const configId = resolveConfigId(row)
    if (!configId) return

    if (row.enabled !== 1) return

    const version = viewVersion
    await confirmAction(
      t('pages.config.fileConfig.messages.confirmSetMaster', { name: row.name }),
      t('pages.config.fileConfig.messages.setMasterTitle'),
      {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        type: 'warning'
      }
    )

    if (version !== viewVersion) return
    await fetchFileConfigSetMaster(configId)
    if (version !== viewVersion) return
    ElMessage.success(t('pages.config.fileConfig.messages.setMasterSuccess'))
    refreshData()
  }

  async function handleTestConfig(row: FileConfig) {
    const configId = resolveConfigId(row)
    if (!configId) return

    const version = viewVersion
    await fetchFileConfigTest(configId)
    if (version !== viewVersion) return
    ElMessage.success(t('pages.config.fileConfig.messages.testSuccess'))
  }

  async function handleDelete(row: FileConfig) {
    const configId = resolveConfigId(row)
    if (!configId) return

    const version = viewVersion
    await confirmAction(
      t('pages.config.fileConfig.messages.confirmDelete', { name: row.name }),
      t('pages.config.fileConfig.messages.deleteTitle'),
      {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        type: 'warning'
      }
    )
    if (version !== viewVersion) return
    await fetchFileConfigDelete(configId)
    if (version !== viewVersion) return
    ElMessage.success(t('pages.config.fileConfig.messages.deleteSuccess'))
    void refreshRemove()
  }

  function handleSelectionChange(selection: FileConfig[]) {
    selectedRows.value = selection
  }

  async function handleBatchDelete() {
    const version = viewVersion
    const rows = [...selectedRows.value]
    if (selectedRows.value.length === 0) {
      ElMessage.warning(t('common.batchDeleteEmpty'))
      return
    }
    await confirmAction(
      t('common.batchDeleteConfirm', { count: rows.length }),
      t('common.batchDeleteTitle'),
      {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        type: 'warning'
      }
    )
    if (version !== viewVersion) return
    await fetchFileConfigDeleteBatch(rows.map((row) => row.id))
    if (version !== viewVersion) return
    ElMessage.success(t('common.batchDeleteSuccess'))
    freesiaTableRef.value?.elTableRef?.clearSelection()
    selectedRows.value = []
    void refreshRemove()
  }
</script>
