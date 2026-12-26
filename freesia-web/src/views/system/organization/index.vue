<template>
  <div class="freesia-full-height">
    <FreesiaSearchBar
      v-if="canQuery"
      v-show="showSearchBar"
      v-model="formFilters"
      :items="formItems"
      @reset="handleReset"
      @search="handleSearch"
    />

    <ElCard
      class="freesia-table-card"
      :style="{ 'margin-top': canQuery && showSearchBar ? '12px' : '0' }"
    >
      <FreesiaTableHeader
        :showZebra="false"
        :loading="loading"
        v-model:columns="columnChecks"
        :show-search-bar="canQuery ? showSearchBar : undefined"
        @update:show-search-bar="showSearchBar = $event"
        @refresh="load"
      >
        <template #left>
          <ElButton
            v-if="canQuery && hasAuth('system:organization:create')"
            @click="open()"
            v-ripple
          >
            {{ t('pages.system.organization.actions.add') }}
          </ElButton>
          <ElButton v-if="canQuery" @click="toggleExpand" v-ripple>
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
        :columns="displayColumns"
        :data="sortedRows"
        @sort-change="handleSortChange"
      />
    </ElCard>

    <ElDialog
      :before-close="() => !saving && (visible = false)"
      @closed="releaseForm"
      :close-on-press-escape="false"
      :close-on-click-modal="false"
      v-model="visible"
      :title="
        t(
          editing ? 'pages.system.organization.dialog.edit' : 'pages.system.organization.dialog.add'
        )
      "
      :width="width > 892 ? '860px' : 'calc(100vw - 32px)'"
      align-center
      destroy-on-close
    >
      <FreesiaForm
        ref="formRef"
        :inert="saving || undefined"
        :aria-busy="saving"
        v-model="form"
        :items="formItemsForDialog"
        :rules="activeRules"
        :validate-on-rule-change="false"
        :span="width > 640 ? 12 : 24"
        :gutter="20"
        label-width="auto"
        :show-reset="false"
        :show-submit="false"
        @submit.prevent="save"
      >
        <template #parentId>
          <OrganizationSelect
            v-model="form.parentId"
            :nodes="organizations"
            :loading="loading && !organizations.length"
            :disabled="editingRoot"
            :exclude="editing"
            allow-root
          />
        </template>
      </FreesiaForm>
      <template #footer>
        <ElButton :disabled="saving" @click="visible = false">{{ t('common.cancel') }}</ElButton>
        <ElButton
          type="primary"
          :aria-busy="saving"
          :disabled="saving || !parentReady"
          @click="save"
        >
          {{ t('common.confirm') }}
        </ElButton>
      </template>
    </ElDialog>
  </div>
</template>

<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import OrganizationSelect from './OrganizationSelect.vue'
  import { fitTextColumn } from '@/utils/table/column-width'
  import { confirmAction } from '@/utils/ui/confirm'
  import { useTableColumns } from '@/hooks/core/useTableColumns'
  import { formatDisplayTime } from '@/utils/time'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { useI18n } from 'vue-i18n'
  import { ElMessage } from 'element-plus'
  import type { ButtonMoreItem } from '@/components/core/forms/freesia-button-more/index.vue'
  import { operationColumn } from '@/components/core/forms/freesia-button-more/operation-column'
  import { editAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import FreesiaTreeTable from '@/components/core/tables/freesia-tree-table/index.vue'
  import { useTreeExpansion } from '@/hooks/core/useTreeExpansion'
  import { useTreeSort } from '@/hooks/core/useTreeSort'
  import { useAccountStore } from '@/store/modules/user'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import {
    getOrganizations,
    createOrganization,
    updateOrganization,
    deleteOrganization,
    type Organization,
    type OrganizationInput
  } from '@/api/organization'

  defineOptions({ name: 'Organization' })
  const { t } = useI18n()
  const { hasAuth } = useAuth()
  const account = useAccountStore()
  const organizations = shallowRef<Organization[]>([])
  const canQuery = computed(() => hasAuth('system:organization:query'))
  const { width } = useViewportSize()
  const showSearchBar = useSearchBarVisibility()
  interface Filters {
    name?: string
    code?: string
    createTimeRange?: [string, string]
    updateTimeRange?: [string, string]
  }
  const formFilters = ref<Filters>({})
  const appliedFilters = ref<Filters>({})
  const timeRange = {
    style: { width: '100%' },
    clearable: true,
    valueFormat: 'x',
    startPlaceholder: 'pages.system.menu.search.placeholders.startTime',
    endPlaceholder: 'pages.system.menu.search.placeholders.endTime',
    rangeSeparator: 'pages.system.menu.search.rangeSeparator'
  }
  const formItems = [
    {
      label: 'pages.system.organization.fields.name',
      key: 'name',
      type: 'input',
      props: { clearable: true }
    },
    {
      label: 'pages.system.organization.fields.code',
      key: 'code',
      type: 'input',
      props: { clearable: true }
    },
    {
      label: 'pages.system.menu.search.createTimeRange',
      key: 'createTimeRange',
      type: 'datetimerange',
      props: timeRange
    },
    {
      label: 'pages.system.menu.search.updateTimeRange',
      key: 'updateTimeRange',
      type: 'datetimerange',
      props: timeRange
    }
  ]
  const { columnChecks, columns } = useTableColumns(() => [
    {
      prop: 'name',
      label: 'pages.system.organization.fields.name',
      minWidth: 210,
      showOverflowTooltip: true
    },
    {
      prop: 'code',
      label: 'pages.system.organization.fields.code',
      minWidth: 145,
      showOverflowTooltip: true
    },
    {
      prop: 'sort',
      label: 'pages.system.organization.fields.sort',
      minWidth: 94,
      sortable: 'custom'
    },
    {
      prop: 'remark',
      label: 'pages.system.organization.fields.remark',
      minWidth: 130,
      showOverflowTooltip: true
    },
    {
      prop: 'createdAt',
      label: 'pages.system.menu.columns.createTime',
      minWidth: 195,
      sortable: 'custom',
      formatter: (row: Organization) => formatDisplayTime(row.createdAt)
    },
    {
      prop: 'updatedAt',
      label: 'pages.system.menu.columns.updateTime',
      minWidth: 195,
      sortable: 'custom',
      formatter: (row: Organization) => formatDisplayTime(row.updatedAt)
    },
    operationColumn('pages.system.organization.fields.operation', buildActionList, {
      available: () =>
        [
          'system:organization:create',
          'system:organization:update',
          'system:organization:delete'
        ].some(hasAuth)
    })
  ])

  const displayColumns = computed(() =>
    fitTextColumn(columns.value, 'code', organizations.value, (row) => row.children)
  )

  function within(value: string, range?: [string, string]) {
    if (!range) return true
    const time = Date.parse(value)
    return time >= Number(range[0]) && time <= Number(range[1])
  }
  const filteredRows = computed(() => {
    const { name, code, createTimeRange, updateTimeRange } = appliedFilters.value
    if (!name && !code && !createTimeRange && !updateTimeRange) return organizations.value
    function filter(rows: Organization[]): Organization[] {
      return rows.flatMap((row) => {
        const children = filter(row.children ?? [])
        const matches =
          (!name || row.name.toLowerCase().includes(name.toLowerCase())) &&
          (!code || row.code.toLowerCase().includes(code.toLowerCase())) &&
          within(row.createdAt, createTimeRange) &&
          within(row.updatedAt, updateTimeRange)
        return matches || children.length ? [{ ...row, children }] : []
      })
    }
    return filter(organizations.value)
  })
  const { sortedRows, handleSortChange } = useTreeSort(
    () => filteredRows.value,
    (row, prop) =>
      prop === 'sort' ? row.sort : Date.parse(prop === 'createdAt' ? row.createdAt : row.updatedAt)
  )
  function handleSearch(filters: Filters) {
    appliedFilters.value = filters
    setExpanded(true)
  }
  function handleReset() {
    appliedFilters.value = {}
    setExpanded(false)
  }
  const { expandedKeys, isExpanded, toggleExpand, setExpanded, changeBranch } =
    useTreeExpansion(sortedRows)

  const loading = ref(true)
  const visible = ref(false)
  const { pending: saving, submit } = useFormSubmission(visible)
  onDeactivated(() => {
    visible.value = false
  })
  const editing = ref<string>()
  const editingRoot = ref(false)
  const canSave = computed(() =>
    editing.value
      ? hasAuth('system:organization:update') &&
        (!editingRoot.value || account.info.roles?.includes('R_SUPER'))
      : hasAuth('system:organization:create')
  )
  watch(canSave, (allowed) => {
    if (!allowed) visible.value = false
  })
  const formRef = ref()
  const emptyOrganization = (): OrganizationInput => ({
    parentId: null,
    code: '',
    name: '',
    remark: null,
    sort: 0
  })
  const form = ref(emptyOrganization())
  function releaseForm() {
    if (visible.value) return
    form.value = emptyOrganization()
    editing.value = undefined
    editingRoot.value = false
  }
  const parentReady = computed(() => editingRoot.value || !!form.value.parentId)
  const rules = computed(() => ({
    name: [
      {
        required: true,
        whitespace: true,
        message: t('pages.system.organization.messages.nameRequired'),
        trigger: 'blur'
      }
    ],
    code: [
      {
        required: true,
        whitespace: true,
        message: t('pages.system.organization.messages.codeRequired'),
        trigger: 'blur'
      }
    ]
  }))
  const activeRules = useOverlayRules(() => visible.value, rules)
  const formItemsForDialog = computed(() => [
    {
      label: t('pages.system.organization.fields.parent'),
      key: 'parentId'
    },
    {
      label: t('pages.system.organization.fields.name'),
      key: 'name',
      type: 'input',
      props: { maxlength: 100 }
    },
    {
      label: t('pages.system.organization.fields.code'),
      key: 'code',
      type: 'input',
      props: { maxlength: 80, disabled: editingRoot.value }
    },
    {
      label: t('pages.system.organization.fields.sort'),
      key: 'sort',
      type: 'number',
      props: {
        min: 0,
        controlsPosition: 'right',
        style: { width: '100%' },
        disabled: editingRoot.value
      }
    },
    {
      label: t('pages.system.organization.fields.remark'),
      key: 'remark',
      type: 'input',
      span: 24,
      props: { type: 'textarea', maxlength: 500 }
    }
  ])

  function buildActionList(row: Organization): ButtonMoreItem[] {
    const items: ButtonMoreItem[] = []
    if (hasAuth('system:organization:create'))
      items.push({
        key: 'add',
        label: 'pages.system.organization.actions.addChild',
        icon: 'ri:add-line',
        onSelect: () => open(undefined, row)
      })
    if (
      hasAuth('system:organization:update') &&
      (!row.root || account.info.roles?.includes('R_SUPER'))
    )
      items.push({
        ...editAction,
        label: 'pages.system.organization.actions.edit',
        onSelect: () => open(row)
      })
    if (!row.root && hasAuth('system:organization:delete'))
      items.push({
        ...deleteAction,
        label: 'pages.system.organization.actions.delete',
        onSelect: () => remove(row)
      })
    return items
  }

  let generation = 0
  async function load() {
    const request = ++generation
    loading.value = canQuery.value
    if (!canQuery.value) {
      organizations.value = []
      showSearchBar.value = false
      visible.value = false
      return
    }
    try {
      const tree = await getOrganizations()
      if (request !== generation) return
      const expandNewRows = isExpanded.value
      organizations.value = tree
      if (visible.value && !editing.value && !form.value.parentId) {
        form.value.parentId = tree[0]?.id ?? null
      }
      if (expandNewRows) setExpanded(true)
    } finally {
      if (request === generation) loading.value = false
    }
  }
  function open(row?: Organization, parent?: Organization) {
    editing.value = row?.id
    editingRoot.value = row?.root ?? false
    Object.assign(
      form.value,
      row
        ? {
            parentId: row.parentId,
            code: row.code,
            name: row.name,
            remark: row.remark,
            sort: row.sort
          }
        : { ...emptyOrganization(), parentId: parent?.id ?? organizations.value[0]?.id ?? null }
    )
    visible.value = true
    if (!row && !loading.value && !organizations.value.length) void load()
  }
  const save = () =>
    submit(async (current) => {
      if (!canSave.value || !parentReady.value) return
      if (
        !(await formRef.value?.validate().catch(() => false)) ||
        !current() ||
        !canSave.value ||
        !parentReady.value
      )
        return
      if (editing.value) await updateOrganization(editing.value, { ...form.value })
      else await createOrganization({ ...form.value })
      if (!current()) return
      visible.value = false
      ElMessage.success(t('pages.system.organization.messages.saveSuccess'))
      await load()
    })
  async function remove(row: Organization) {
    try {
      await confirmAction(
        t('pages.system.organization.messages.confirmDelete', { name: row.name }),
        t('pages.system.organization.messages.deleteTitle'),
        {
          type: 'warning',
          confirmButtonText: t('common.confirmAction'),
          cancelButtonText: t('common.cancel')
        }
      )
      await deleteOrganization(row.id)
      ElMessage.success(t('pages.system.organization.messages.deleteSuccess'))
      await load()
    } catch (error) {
      if (error !== 'cancel' && error !== 'close') throw error
    }
  }
  watch(canQuery, load, { immediate: true })
</script>
