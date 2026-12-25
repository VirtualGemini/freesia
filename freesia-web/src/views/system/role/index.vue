<!-- 角色管理页面 -->
<template>
  <div v-if="canQuery" class="freesia-full-height">
    <RoleSearch
      v-show="showSearchBar"
      v-model="searchForm"
      @search="handleSearch"
      @reset="resetSearchParams"
    ></RoleSearch>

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
            <ElButton v-if="hasAuth('system:role:create')" @click="showDialog('add')" v-ripple>
              {{ t('pages.system.role.actions.addRole') }}
            </ElButton>
            <ElButton
              v-if="hasAuth('system:role:delete')"
              class="freesia-batch-delete"
              type="danger"
              plain
              :disabled="selectedRows.length === 0 || preparingDeletion"
              @click="handleBatchDelete"
              v-ripple
            >
              {{ t('common.batchDelete') }}
            </ElButton>
          </ElSpace>
        </template>
      </FreesiaTableHeader>

      <!-- 表格 -->
      <FreesiaTable
        ref="freesiaTableRef"
        :loading="loading"
        :data="data"
        :columns="displayColumns"
        :pagination="pagination"
        @selection-change="handleSelectionChange"
        @pagination:size-change="handleSizeChange"
        @pagination:current-change="handleCurrentChange"
      >
      </FreesiaTable>
    </ElCard>

    <!-- 角色编辑弹窗 -->
    <RoleEditDialog
      v-model="dialogVisible"
      :dialog-type="dialogType"
      :saving="saving"
      :role-data="currentRoleData"
      @submit="handleRoleSubmit"
    />

    <!-- 权限配置抽屉 -->
    <RolePermissionDrawer
      ref="permissionDrawerRef"
      v-model="permissionDrawer"
      :role-data="permissionRole"
      @success="refreshAccess"
    />
    <RoleDeleteDialog
      v-if="deletionPreview"
      v-model="deleteVisible"
      :initial-preview="deletionPreview"
      :batch="deletionBatch"
      @deleted="handleDeleted"
    />
  </div>
</template>

<script setup lang="ts">
  import { useOverlayPreparation } from '@/hooks/core/useOverlayPreparation'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import { fitTextColumn } from '@/utils/table/column-width'
  import { refreshDynamicNavigation } from '@/router/guards/beforeEach'
  import { useRouter } from 'vue-router'
  import { ButtonMoreItem } from '@/components/core/forms/freesia-button-more/index.vue'
  import { useTable } from '@/hooks/core/useTable'
  import { formatDisplayTime } from '@/utils/time'
  import {
    fetchChangeRoleStatus,
    fetchCreateRole,
    fetchGetRoleList,
    fetchRoleBoundAccounts,
    fetchUpdateRole,
    type RoleDeletionImpact
  } from '@/api/system-manage'
  import FreesiaButtonMore from '@/components/core/forms/freesia-button-more/index.vue'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import RoleSearch from './modules/role-search.vue'
  import RoleEditDialog from './modules/role-edit-dialog.vue'
  import RolePermissionDrawer from './modules/role-permission-drawer.vue'
  import RoleDeleteDialog from './modules/role-delete-dialog.vue'
  import { ElTag } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { HttpError } from '@/utils/http/error'

  defineOptions({ name: 'Role' })

  type RoleListItem = Api.SystemManage.RoleListItem
  type RoleSearchFormParams = Api.SystemManage.RoleSearchParams

  const { hasAuth } = useAuth()
  const router = useRouter()
  const canQuery = computed(() => hasAuth('system:role:query'))
  const { t } = useI18n()

  // 搜索表单
  const searchForm = ref({
    roleName: undefined,
    roleCode: undefined,
    description: undefined,
    type: undefined,
    enabled: undefined,
    createTimeRange: undefined as [string, string] | undefined,
    updateTimeRange: undefined as [string, string] | undefined
  })

  const showSearchBar = useSearchBarVisibility()

  const dialogVisible = ref(false)
  const { pending: saving, submit: saveForm } = useFormSubmission(dialogVisible)
  const permissionDrawerRef = ref<InstanceType<typeof RolePermissionDrawer>>()
  const permissionDrawer = ref(false)
  const permissionRole = ref<RoleListItem>()
  const { preparing, prepare, cancel } = useOverlayPreparation<'permission' | 'delete'>()
  onDeactivated(() => {
    dialogVisible.value = false
    permissionDrawer.value = false
  })
  watch(canQuery, (allowed) => {
    if (!allowed) {
      cancel()
      dialogVisible.value = false
      permissionDrawer.value = false
    }
  })
  const currentRoleData = ref<RoleListItem | undefined>(undefined)
  const freesiaTableRef = ref()
  const selectedRows = ref<RoleListItem[]>([])
  const deleteVisible = ref(false)
  const deletionPreview = ref<RoleDeletionImpact>()
  const deletionBatch = ref(false)
  const preparingDeletion = computed(() => preparing.value === 'delete')

  const isSystemRole = (row?: RoleListItem) => row?.type === 0
  const getRoleTypeTagType = (type?: number) => (type === 0 ? 'danger' : 'info')

  const canBatch = computed(() => hasAuth('system:role:delete'))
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
    refreshRemove
  } = useTable({
    // 核心配置
    core: {
      immediate: canQuery.value,
      apiFn: fetchGetRoleList,
      apiParams: {
        current: 1,
        size: 20
      },
      columnsFactory: () => [
        ...(canBatch.value
          ? [
              {
                type: 'selection' as const,
                width: 52,
                selectable: (row: RoleListItem) => !isSystemRole(row)
              }
            ]
          : []),
        { type: 'index', label: t('table.column.index'), minWidth: 96 },
        {
          prop: 'roleName',
          label: 'pages.system.role.columns.roleName',
          minWidth: 200
        },
        {
          prop: 'roleCode',
          label: 'pages.system.role.columns.roleCode',
          minWidth: 200,
          showOverflowTooltip: true
        },
        {
          prop: 'type',
          label: 'pages.system.role.columns.type',
          minWidth: 152,
          formatter: (row) =>
            h(ElTag, { type: getRoleTypeTagType(row.type) }, () =>
              row.type === 0 ? t('common.status.builtin') : t('common.status.custom')
            )
        },
        {
          prop: 'description',
          label: 'pages.system.role.columns.description',
          minWidth: 280,
          showOverflowTooltip: true
        },
        {
          prop: 'enabled',
          label: 'pages.system.role.columns.enabled',
          minWidth: 152,
          formatter: (row: RoleListItem) =>
            h(ElTag, { type: row.enabled ? 'success' : 'warning' }, () =>
              t(`common.status.${row.enabled ? 'enabled' : 'disabled'}`)
            )
        },
        {
          prop: 'createTime',
          label: 'pages.system.role.columns.createTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: RoleListItem) => formatDisplayTime(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.system.role.columns.updateTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: RoleListItem) => formatDisplayTime(row.updateTime)
        },
        {
          prop: 'operation',
          available: () =>
            ['permission', 'update', 'status', 'delete'].some((action) =>
              hasAuth(`system:role:${action}`)
            ),
          label: 'pages.system.role.columns.operation',
          width: 120,
          fixed: 'right',
          formatter: (row) =>
            h('div', [
              h(FreesiaButtonMore, {
                list: buildActionList(row),
                onClick: (item: ButtonMoreItem) => buttonMoreClick(item, row)
              })
            ])
        }
      ]
    },
    hooks: {
      onSuccess: () => {
        void permissionDrawerRef.value?.prepare(true).catch(() => {
          // The request layer displays the error; opening the dialog can retry.
        })
      }
    }
  })
  const displayColumns = computed(() => fitTextColumn(columns.value, 'roleCode', data.value))

  watch(canBatch, () => {
    selectedRows.value = []
    resetColumns?.()
  })

  const dialogType = ref<'add' | 'edit'>('add')

  watch(
    () => [
      hasAuth('system:role:create'),
      hasAuth('system:role:update'),
      hasAuth('system:role:status')
    ],
    () => {
      dialogVisible.value = false
    }
  )

  const resolveRoleId = (row?: RoleListItem) => {
    const roleId = row?.roleId?.trim()
    if (!roleId) {
      ElMessage.error(t('pages.system.role.messages.missingRoleId'))
      return null
    }
    return roleId
  }

  const showDialog = (type: 'add' | 'edit', row?: RoleListItem) => {
    if (type === 'edit' && !resolveRoleId(row)) {
      return
    }
    if (type === 'edit' && isSystemRole(row)) {
      ElMessage.warning(t('pages.system.role.messages.superRoleCannotEdit'))
      return
    }
    cancel()
    dialogVisible.value = true
    dialogType.value = type
    currentRoleData.value = row
  }

  const refreshAccess = async () => {
    await refreshDynamicNavigation(router)
    if (canQuery.value) await refreshData()
  }

  const handleRoleSubmit = (payload: Api.SystemManage.RoleSaveCommand) =>
    saveForm(async (current) => {
      if (!canQuery.value) return
      if (dialogType.value === 'add') {
        if (!hasAuth('system:role:create')) return
        await fetchCreateRole(payload)
        if (!current()) return
        ElMessage.success(t('pages.system.role.messages.createSuccess'))
      } else {
        const roleId = resolveRoleId(currentRoleData.value)
        const role = currentRoleData.value
        if (!roleId || !role || isSystemRole(role)) return
        if (payload.enabled !== role.enabled && !hasAuth('system:role:status')) return
        if (hasAuth('system:role:update')) {
          await fetchUpdateRole(roleId, payload)
        } else {
          if (!hasAuth('system:role:status') || payload.enabled === role.enabled) return
          await fetchChangeRoleStatus(roleId, payload.enabled)
        }
        if (!current()) return
        ElMessage.success(t('pages.system.role.messages.updateSuccess'))
      }
      dialogVisible.value = false
      if (dialogType.value === 'edit') await refreshAccess()
      else await refreshData()
    })

  /**
   * 搜索处理
   * @param params 搜索参数
   */
  const handleSearch = (params: RoleSearchFormParams) => {
    replaceSearchParams(params)
    getData(undefined, { operationLogQuery: true })
  }

  const buttonMoreClick = (item: ButtonMoreItem, row: RoleListItem) => {
    switch (item.key) {
      case 'permission':
        void showPermissionDrawer(row)
        break
      case 'edit':
        showDialog('edit', row)
        break
      case 'delete':
        deleteRole(row)
        break
    }
  }

  const showPermissionDrawer = (row: RoleListItem) =>
    prepare('permission', async (current) => {
      try {
        if (!(await permissionDrawerRef.value?.prepare())) return
        if (!current() || !canQuery.value || !hasAuth('system:role:permission')) return
        permissionRole.value = row
        permissionDrawer.value = true
      } catch {
        // Do not open an empty editor when its options could not be loaded.
      }
    })

  const buildActionList = (row: RoleListItem): ButtonMoreItem[] => {
    const items: ButtonMoreItem[] = []
    if (!isSystemRole(row)) {
      items.push({
        key: 'permission',
        label: 'pages.system.role.actions.permission',
        icon: 'ri:user-3-line',
        auth: 'system:role:permission'
      })

      items.push({
        key: 'edit',
        label: 'pages.system.role.actions.editRole',
        icon: 'ri:edit-2-line',
        auth: hasAuth('system:role:update') ? 'system:role:update' : 'system:role:status'
      })
      items.push({
        key: 'delete',
        label: 'pages.system.role.actions.deleteRole',
        icon: 'ri:delete-bin-line',
        auth: 'system:role:delete',
        color: 'var(--el-color-danger)'
      })
    }

    return items
  }
  const deleteRole = (row: RoleListItem) => {
    if (isSystemRole(row)) {
      ElMessage.warning(t('pages.system.role.messages.systemRoleCannotDelete'))
      return
    }
    const roleId = resolveRoleId(row)
    if (!roleId) return

    void openDeletion([roleId], false)
  }

  const handleSelectionChange = (selection: RoleListItem[]) => {
    selectedRows.value = selection
  }

  const handleBatchDelete = () => {
    if (selectedRows.value.length === 0) {
      ElMessage.warning(t('common.batchDeleteEmpty'))
      return
    }
    void openDeletion(
      selectedRows.value.map((row) => row.roleId),
      true
    )
  }

  async function openDeletion(ids: string[], batch: boolean) {
    if (preparingDeletion.value || deleteVisible.value) return
    await prepare('delete', async (current) => {
      try {
        const preview = await fetchRoleBoundAccounts(ids)
        if (!current() || !canQuery.value || !hasAuth('system:role:delete')) return
        deletionPreview.value = preview
        deletionBatch.value = batch
        deleteVisible.value = true
      } catch (failure) {
        if (!current()) return
        ElMessage.error(
          failure instanceof HttpError
            ? failure.message
            : t('pages.system.role.deletion.previewFailed')
        )
      }
    })
  }

  const handleDeleted = async () => {
    freesiaTableRef.value?.elTableRef?.clearSelection()
    selectedRows.value = []
    await refreshDynamicNavigation(router)
    if (canQuery.value) await refreshRemove()
  }
</script>
