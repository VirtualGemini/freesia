<!-- 菜单管理页面 -->
<template>
  <div class="menu-page freesia-full-height">
    <!-- 搜索栏 -->
    <FreesiaSearchBar
      v-show="showSearchBar"
      v-model="formFilters"
      :items="formItems"
      @reset="handleReset"
      @search="handleSearch"
    />

    <ElCard class="freesia-table-card" :style="{ 'margin-top': showSearchBar ? '12px' : '0' }">
      <!-- 表格头部 -->
      <FreesiaTableHeader
        :showZebra="false"
        :loading="loading"
        v-model:columns="columnChecks"
        v-model:showSearchBar="showSearchBar"
        @refresh="handleRefresh"
      >
        <template #left>
          <ElButton v-if="hasAuth('system:menu:create')" @click="handleAddMenu" v-ripple>
            {{ t('pages.system.menu.actions.addMenu') }}
          </ElButton>
          <ElButton @click="toggleExpand" v-ripple>
            {{
              isExpanded
                ? t('pages.system.menu.actions.collapse')
                : t('pages.system.menu.actions.expand')
            }}
          </ElButton>
        </template>
      </FreesiaTableHeader>

      <FreesiaTreeTable
        :expanded-keys="expandedKeys"
        :on-branch="changeBranch"
        :loading="loading"
        :columns="columns"
        :data="filteredTableData"
        @sort-change="handleSortChange"
      />

      <!-- 菜单弹窗 -->
      <MenuDialog
        v-model:visible="dialogVisible"
        :editData="editData"
        :parentData="parentData"
        :saving="saving"
        @submit="handleSubmit"
      />
    </ElCard>
  </div>
</template>

<script setup lang="ts">
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import { confirmAction } from '@/utils/ui/confirm'
  import { formatDisplayTime } from '@/utils/time'
  import { formatMenuTitle, matchesMenuTitle } from '@/utils/router'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { editAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import FreesiaTreeTable from '@/components/core/tables/freesia-tree-table/index.vue'
  import { useTreeExpansion } from '@/hooks/core/useTreeExpansion'
  import { useTreeSort } from '@/hooks/core/useTreeSort'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useTableColumns } from '@/hooks/core/useTableColumns'
  import type { AppRouteRecord } from '@/types/router'
  import MenuDialog, { type MenuFormData } from './modules/menu-dialog.vue'
  import {
    changedTitles,
    menuEditPatch,
    menuNodeType,
    menuErrorKey,
    nodeTag,
    type MenuNodeType
  } from './menu-node'
  import {
    fetchCreateMenu,
    fetchDeleteMenu,
    fetchGetManagedMenus,
    fetchUpdateMenu
  } from '@/api/system-manage'
  import { HttpError } from '@/utils/http/error'
  import { ElTag } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { refreshDynamicNavigation } from '@/router/guards/beforeEach'

  defineOptions({ name: 'Menus' })

  const { t } = useI18n()
  const router = useRouter()
  const { hasAuth } = useAuth()

  // 状态管理
  const loading = ref(false)
  const showSearchBar = useSearchBarVisibility()

  // 弹窗相关
  const dialogVisible = ref(false)
  const { pending: saving, submit: saveForm } = useFormSubmission(dialogVisible)
  onDeactivated(() => {
    dialogVisible.value = false
  })
  const editData = ref<AppRouteRecord | null>(null)
  const parentData = ref<AppRouteRecord | null>(null)
  watch(
    () => hasAuth(editData.value ? 'system:menu:update' : 'system:menu:create'),
    (allowed) => {
      if (!allowed) dialogVisible.value = false
    }
  )

  // 搜索相关
  const initialSearchState = {
    name: '',
    route: '',
    status: undefined as boolean | undefined,
    createTimeRange: undefined as [string, string] | undefined,
    updateTimeRange: undefined as [string, string] | undefined
  }

  const formFilters = reactive({ ...initialSearchState })
  const appliedFilters = reactive({ ...initialSearchState })

  const formItems = computed(() => [
    {
      label: 'pages.system.menu.search.name',
      key: 'name',
      type: 'input',
      props: { clearable: true }
    },
    {
      label: 'pages.system.menu.search.route',
      key: 'route',
      type: 'input',
      props: { clearable: true }
    },
    {
      label: 'pages.system.menu.search.status',
      key: 'status',
      type: 'select',
      props: {
        clearable: true,
        options: [
          { label: 'common.status.enabled', value: true },
          { label: 'common.status.disabled', value: false }
        ]
      }
    },
    {
      label: 'pages.system.menu.search.createTimeRange',
      key: 'createTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.system.menu.search.placeholders.startTime',
        endPlaceholder: 'pages.system.menu.search.placeholders.endTime',
        rangeSeparator: 'pages.system.menu.search.rangeSeparator'
      }
    },
    {
      label: 'pages.system.menu.search.updateTimeRange',
      key: 'updateTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.system.menu.search.placeholders.startTime',
        endPlaceholder: 'pages.system.menu.search.placeholders.endTime',
        rangeSeparator: 'pages.system.menu.search.rangeSeparator'
      }
    }
  ])

  onMounted(() => {
    getMenuList()
  })

  const typeName = (type: MenuNodeType) => t(`pages.system.menu.types.${type}`)

  function resolveMenuId(row: AppRouteRecord) {
    const id = row.id?.trim()
    if (!id) {
      ElMessage.error(
        t('pages.system.menu.messages.missingId', { type: typeName(menuNodeType(row)) })
      )
    }
    return id
  }

  function showMutationError(
    error: unknown,
    action: 'create' | 'edit' | 'delete',
    type: MenuNodeType,
    name: string
  ) {
    if (error instanceof HttpError && error.cancelled) return
    const key = error instanceof HttpError ? menuErrorKey(error.code, type) : undefined
    const reason = key
      ? t(`pages.system.menu.messages.${key}`)
      : error instanceof HttpError
        ? error.message
        : t(action === 'delete' ? 'httpMsg.deleteUnknown' : 'httpMsg.saveUnknown')
    ElMessage.error(
      t('pages.system.menu.messages.operationError', {
        action: t(`pages.system.menu.actions.${action}.${type}`),
        name,
        reason
      })
    )
  }

  /**
   * 获取菜单列表数据
   */
  const getMenuList = async (titlesOnly = false): Promise<void> => {
    if (!hasAuth('system:menu:query')) return
    loading.value = true

    try {
      const list = await fetchGetManagedMenus()
      tableData.value = list
      await refreshDynamicNavigation(router, titlesOnly)
    } catch {
      // The shared HTTP boundary displays the server error; retain the previous tree.
    } finally {
      loading.value = false
    }
  }

  const permissionCounts = computed(() => {
    const counts = new Map<string, number>()
    function count(row: AppRouteRecord): number {
      if (row.meta.isAuthButton) return 1
      const total = row.children?.reduce((sum, child) => sum + count(child), 0) ?? 0
      if (row.id) counts.set(row.id, total)
      return total
    }
    filteredTableData.value.forEach(count)
    return counts
  })

  // 表格列配置
  const { columnChecks, columns } = useTableColumns(() => [
    {
      prop: 'meta.title',
      label: 'pages.system.menu.columns.title',
      minWidth: 240,
      formatter: (row: AppRouteRecord) => formatMenuTitle(row.meta.title, row.meta.titleI18n ?? {})
    },
    {
      prop: 'type',
      label: 'pages.system.menu.columns.type',
      minWidth: 152,
      formatter: (row: AppRouteRecord) => {
        const type = menuNodeType(row)
        return h(ElTag, { type: nodeTag[type] }, () => typeName(type))
      }
    },
    {
      prop: 'path',
      label: 'pages.system.menu.columns.route',
      minWidth: 300,
      showOverflowTooltip: true,
      formatter: (row: AppRouteRecord) => {
        if (row.meta?.isAuthButton) return ''
        return row.meta?.link || row.path || ''
      }
    },
    {
      prop: 'meta.authList',
      label: 'pages.system.menu.columns.auth',
      minWidth: 350,
      showOverflowTooltip: true,
      formatter: (row: AppRouteRecord) => {
        // 权限按钮（叶子节点）：直接展示其权限标识
        if (row.meta?.isAuthButton) {
          return row.meta?.authMark || ''
        }
        // 目录 / 分组 / 页面：展示其子树内的权限标识总数（无则留空）
        const count = permissionCounts.value.get(row.id ?? '') ?? 0
        return count > 0 ? t('pages.system.menu.messages.authCount', { count }) : ''
      }
    },
    {
      prop: 'status',
      label: 'pages.system.menu.columns.status',
      minWidth: 132,
      formatter: (row: AppRouteRecord) => {
        const isEnabled = row.meta?.isEnable !== false
        return h(ElTag, { type: isEnabled ? 'success' : 'info' }, () =>
          isEnabled ? t('common.status.enabled') : t('common.status.disabled')
        )
      }
    },
    {
      prop: 'meta.createTime',
      label: 'pages.system.menu.columns.createTime',
      minWidth: 210,
      sortable: 'custom',
      formatter: (row: AppRouteRecord) => formatDisplayTime(row.meta?.createTime)
    },
    {
      prop: 'meta.updateTime',
      label: 'pages.system.menu.columns.updateTime',
      minWidth: 210,
      sortable: 'custom',
      formatter: (row: AppRouteRecord) => formatDisplayTime(row.meta?.updateTime)
    },
    {
      prop: 'operation',
      available: () =>
        ['create', 'update', 'delete'].some((action) => hasAuth(`system:menu:${action}`)),
      label: 'pages.system.menu.columns.operation',
      width: 120,
      fixed: 'right',
      formatter: (row: AppRouteRecord) => h(FreesiaButtonMore, { list: buildActionList(row) })
    }
  ])

  function buildActionList(row: AppRouteRecord): ButtonMoreItem[] {
    const type = menuNodeType(row)
    const items: ButtonMoreItem[] = []
    if (type !== 'button') {
      items.push({
        key: 'add',
        label: 'pages.system.menu.actions.addChild',
        icon: 'ri:add-line',
        auth: 'system:menu:create',
        onSelect: () => handleAddChild(row)
      })
    }
    items.push(
      {
        ...editAction,
        label: `pages.system.menu.actions.edit.${type}`,
        auth: 'system:menu:update',
        onSelect: () => handleEditMenu(row)
      },
      {
        ...deleteAction,
        label: `pages.system.menu.actions.delete.${type}`,
        auth: 'system:menu:delete',
        onSelect: () => handleDeleteMenu(row)
      }
    )
    return items
  }

  // 数据相关
  const tableData = shallowRef<AppRouteRecord[]>([])

  /**
   * 重置搜索条件
   */
  const handleReset = (): void => {
    Object.assign(formFilters, { ...initialSearchState })
    Object.assign(appliedFilters, { ...initialSearchState })
  }

  /**
   * 执行搜索
   */
  const handleSearch = (): void => {
    Object.assign(appliedFilters, { ...formFilters })
    if (appliedFilters.name?.trim()) setExpanded(true)
  }

  /**
   * 刷新菜单列表
   */
  const handleRefresh = (): void => {
    getMenuList()
  }

  const parseDateTime = (value?: string | null) => {
    if (!value) return null
    const timestamp = Date.parse(value)
    return Number.isNaN(timestamp) ? null : timestamp
  }

  const matchesTimeRange = (value: string | undefined, start?: string, end?: string) => {
    if (!start && !end) return true
    const target = parseDateTime(value)
    if (target === null) return false
    if (start && target < Number(start)) return false
    if (end && target > Number(end)) return false
    return true
  }

  /**
   * 将权限列表转换为子节点
   * @param items 菜单项数组
   * @returns 转换后的菜单项数组
   */
  const convertAuthListToChildren = (items: AppRouteRecord[]): AppRouteRecord[] => {
    return items.map((item) => {
      const clonedItem = { ...item }

      if (clonedItem.children?.length) {
        clonedItem.children = convertAuthListToChildren(clonedItem.children)
      }

      if (item.meta?.authList?.length) {
        const authChildren: AppRouteRecord[] = item.meta.authList.map((auth) => ({
          id: auth.id,
          path: `${item.path}_auth_${auth.authMark}`,
          name: `${String(item.name)}_auth_${auth.authMark}`,
          parentId: item.id,
          meta: {
            title: auth.title,
            titleI18n: auth.titleI18n ?? {},
            authMark: auth.authMark,
            sort: auth.sort,
            isEnable: auth.isEnable,
            createTime: auth.createTime,
            updateTime: auth.updateTime,
            isAuthButton: true,
            parentPath: item.path
          }
        }))

        clonedItem.children = clonedItem.children?.length
          ? [...clonedItem.children, ...authChildren]
          : authChildren
      }

      return clonedItem
    })
  }

  /**
   * 搜索菜单
   * @param items 菜单项数组
   * @returns 搜索结果数组
   */
  const searchMenu = (items: AppRouteRecord[]): AppRouteRecord[] => {
    const results: AppRouteRecord[] = []
    const createTimeStart = appliedFilters.createTimeRange?.[0]
    const createTimeEnd = appliedFilters.createTimeRange?.[1]
    const updateTimeStart = appliedFilters.updateTimeRange?.[0]
    const updateTimeEnd = appliedFilters.updateTimeRange?.[1]

    for (const item of items) {
      const searchName = appliedFilters.name?.toLowerCase().trim() || ''
      const searchRoute = appliedFilters.route?.toLowerCase().trim() || ''
      const searchStatus = appliedFilters.status
      const menuPath = (item.path || '').toLowerCase()
      const nameMatch = !searchName || matchesMenuTitle(item.meta, searchName)
      const routeMatch = !searchRoute || menuPath.includes(searchRoute)
      const statusMatch =
        searchStatus === undefined || (item.meta?.isEnable !== false) === searchStatus
      const createTimeMatch = matchesTimeRange(
        item.meta?.createTime,
        createTimeStart,
        createTimeEnd
      )
      const updateTimeMatch = matchesTimeRange(
        item.meta?.updateTime,
        updateTimeStart,
        updateTimeEnd
      )

      if (item.children?.length) {
        const matchedChildren = searchMenu(item.children)
        if (matchedChildren.length > 0) {
          const clonedItem = { ...item }
          clonedItem.children = matchedChildren
          results.push(clonedItem)
          continue
        }
      }

      if (nameMatch && routeMatch && statusMatch && createTimeMatch && updateTimeMatch) {
        results.push(item)
      }
    }

    return results
  }

  const menuRows = computed(() => convertAuthListToChildren(tableData.value))
  const { sortedRows: filteredTableData, handleSortChange } = useTreeSort(
    () => searchMenu(menuRows.value),
    (row, prop) =>
      parseDateTime(prop === 'meta.createTime' ? row.meta.createTime : row.meta.updateTime) ??
      Number.MIN_SAFE_INTEGER
  )

  function handleAddMenu() {
    editData.value = null
    parentData.value = null
    dialogVisible.value = true
  }

  function handleAddChild(row: AppRouteRecord) {
    if (!resolveMenuId(row)) return
    editData.value = null
    parentData.value = row
    dialogVisible.value = true
  }

  function handleEditMenu(row: AppRouteRecord) {
    if (!resolveMenuId(row)) return
    editData.value = row
    parentData.value = null
    dialogVisible.value = true
  }

  function toMenuCommand(formData: MenuFormData): Api.SystemManage.MenuSaveCommand {
    const payload: Api.SystemManage.MenuSaveCommand =
      formData.menuType === 'button'
        ? {
            parentId: formData.parentId || undefined,
            menuType: 'button',
            name: `${String(formData.authLabel).replace(/:/g, '_')}_${formData.parentId}`,
            title: formData.authName,
            authMark: formData.authLabel,
            isEnable: formData.isEnable ?? true,
            sort: formData.authSort ?? 1
          }
        : {
            parentId: formData.parentId || undefined,
            menuType: 'menu',
            name: formData.label,
            title: formData.name,
            path: formData.path,
            component: formData.component?.trim() || null,
            icon: formData.icon?.trim() || null,
            authMark: formData.menuAuthMark?.trim() || null,
            isEnable: formData.isEnable ?? true,
            sort: formData.sort ?? 1,
            keepAlive: formData.keepAlive,
            isHide: formData.isHide,
            isHideTab: formData.isHideTab,
            link: formData.link?.trim() || null,
            isIframe: Boolean(formData.link?.trim() && formData.isIframe),
            showBadge: formData.showBadge,
            showTextBadge: formData.showTextBadge?.trim() || null,
            fixedTab: formData.fixedTab,
            activePath: formData.activePath?.trim() || null,
            isFullPage: formData.isFullPage
          }

    return { ...payload, titleI18n: formData.titleI18n }
  }

  const handleSubmit = (formData: MenuFormData, initial?: MenuFormData) =>
    saveForm(async (current) => {
      if (!hasAuth(editData.value ? 'system:menu:update' : 'system:menu:create')) return
      const menuId = editData.value && resolveMenuId(editData.value)
      if (editData.value && (!menuId || !initial)) return
      const type = formData.menuType
      const payload = toMenuCommand(formData)
      let titlesOnly = false
      try {
        if (menuId && initial) {
          const patch = menuEditPatch(payload, toMenuCommand(initial))
          if (!Object.keys(patch).length) {
            dialogVisible.value = false
            return
          }
          titlesOnly = Object.keys(patch).every((key) => key === 'title' || key === 'titleI18n')
          await fetchUpdateMenu(menuId, patch)
          if (!current()) return
          ElMessage.success(t('pages.system.menu.messages.updateSuccess', { type: typeName(type) }))
        } else {
          payload.titleI18n = changedTitles(formData.titleI18n)
          await fetchCreateMenu(payload)
          if (!current()) return
          ElMessage.success(t('pages.system.menu.messages.createSuccess', { type: typeName(type) }))
        }
        dialogVisible.value = false
        await getMenuList(titlesOnly)
      } catch (error) {
        if (!current()) return
        showMutationError(
          error,
          menuId ? 'edit' : 'create',
          type,
          formatMenuTitle(payload.title, formData.titleI18n)
        )
      }
    })

  async function handleDeleteMenu(row: AppRouteRecord) {
    const id = resolveMenuId(row)
    if (!id) return
    const type = menuNodeType(row)
    const name = formatMenuTitle(row.meta.title, row.meta.titleI18n ?? {})
    try {
      await confirmAction(
        t('pages.system.menu.messages.confirmDelete', { type: typeName(type), name }),
        t(`pages.system.menu.actions.delete.${type}`),
        {
          confirmButtonText: t('common.confirmAction'),
          cancelButtonText: t('common.cancel'),
          type: 'warning'
        }
      )
      await fetchDeleteMenu(id)
      ElMessage.success(t('pages.system.menu.messages.deleteSuccess', { type: typeName(type) }))
      await getMenuList()
    } catch (error) {
      if (error === 'cancel' || error === 'close') return
      showMutationError(error, 'delete', type, name)
    }
  }

  const { expandedKeys, isExpanded, toggleExpand, setExpanded, changeBranch } =
    useTreeExpansion(filteredTableData)
</script>
