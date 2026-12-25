<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import { confirmAction } from '@/utils/ui/confirm'
  import { computed, reactive, ref, watch, h } from 'vue'
  import { ElMessage, ElSwitch, type FormInstance, type FormRules } from 'element-plus'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useI18n } from 'vue-i18n'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { editAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import { instant, mailTimeRange, useMailLabels } from '../mail-record/presentation'
  import { useTable } from '@/hooks/core/useTable'
  import { useAccountStore } from '@/store/modules/user'
  import {
    fetchMailGroupCreate,
    fetchMailGroupDelete,
    fetchMailGroupDeleteBatch,
    fetchMailGroupPage,
    fetchMailGroupUpdate,
    fetchMailGroupSetActive,
    type MailGroup,
    type MailGroupQuery
  } from '@/api/mail'

  defineOptions({ name: 'MailGroup' })
  interface SearchForm {
    name?: string
    createTimeRange?: [string, string]
    updateTimeRange?: [string, string]
  }
  const { t } = useI18n()
  const { time } = useMailLabels()
  const { hasAuth } = useAuth()
  const user = useAccountStore()
  const active = ref(false)
  const owner = computed(() => (active.value ? user.info.accountId : undefined))
  const canQuery = computed(() => hasAuth('system:mail-group:query'))
  const searchForm = ref<SearchForm>({})
  const showSearchBar = useSearchBarVisibility()
  const selectedRows = ref<MailGroup[]>([])

  async function page(params: MailGroupQuery) {
    const result = await fetchMailGroupPage(params)
    return { ...result, current: result.page }
  }
  const {
    columns,
    columnChecks,
    data,
    loading,
    pagination,
    error,
    getData,
    replaceSearchParams,
    resetSearchParams,
    handleSizeChange,
    handleCurrentChange,
    refreshData,
    refreshRemove,
    clearData,
    cancelRequest,
    resetColumns
  } = useTable({
    core: {
      apiFn: page,
      immediate: false,
      apiParams: { page: 1, size: 20 },
      paginationKey: { current: 'page', size: 'size' },
      columnsFactory: () => [
        ...(hasAuth('system:mail-group:delete') ? [{ type: 'selection' as const, width: 52 }] : []),
        { type: 'index', label: 'table.column.index', minWidth: 70 },
        {
          prop: 'name',
          label: 'pages.config.mailAccount.group.columns.name',
          minWidth: 160,
          showOverflowTooltip: true
        },
        {
          prop: 'active',
          label: 'pages.config.mailAccount.group.columns.active',
          width: 90,
          align: 'center',
          formatter: (row: MailGroup) =>
            h(ElSwitch, {
              modelValue: row.active === 1,
              disabled: !hasAuth('system:mail-group:enable') || switching.has(row.id),
              onChange: (val: string | number | boolean) => handleToggleActive(row, !!val)
            })
        },
        {
          prop: 'sort',
          label: 'pages.config.mailAccount.group.columns.sort',
          width: 80,
          sortable: true,
          align: 'center'
        },
        {
          prop: 'accountCount',
          label: 'pages.config.mailAccount.group.columns.accountCount',
          width: 90,
          sortable: true,
          align: 'center'
        },
        {
          prop: 'remark',
          label: 'pages.config.mailAccount.group.columns.remark',
          minWidth: 160,
          showOverflowTooltip: true,
          formatter: (row: MailGroup) => row.remark ?? ''
        },
        {
          prop: 'createTime',
          label: 'pages.config.mailAccount.columns.createTime',
          minWidth: 180,
          sortable: true,
          sortBy: (row: MailGroup) => Date.parse(row.createTime),
          formatter: (row: MailGroup) => time(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.config.mailAccount.columns.updateTime',
          minWidth: 180,
          sortable: true,
          sortBy: (row: MailGroup) => Date.parse(row.updateTime),
          formatter: (row: MailGroup) => time(row.updateTime)
        },
        {
          prop: 'operation',
          available: () =>
            ['update', 'delete'].some((action) => hasAuth(`system:mail-group:${action}`)),
          label: 'pages.config.mailAccount.group.columns.operation',
          width: 120,
          fixed: 'right' as const,
          formatter: (row: MailGroup) => h(FreesiaButtonMore, { list: buildActionList(row) })
        }
      ]
    }
  })
  const searchItems = [
    {
      label: 'pages.config.mailAccount.group.columns.name',
      key: 'name',
      type: 'input',
      props: { clearable: true }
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

  function handleSearch(params: SearchForm) {
    if (!owner.value || !canQuery.value) return
    replaceSearchParams({
      name: params.name?.trim() || undefined,
      createTimeStart: instant(params.createTimeRange?.[0]),
      createTimeEnd: instant(params.createTimeRange?.[1]),
      updateTimeStart: instant(params.updateTimeRange?.[0]),
      updateTimeEnd: instant(params.updateTimeRange?.[1])
    })
    void getData()
  }

  watch(
    () => hasAuth('system:mail-group:delete'),
    () => {
      selectedRows.value = []
      resetColumns?.()
    }
  )
  function handleSelectionChange(selection: MailGroup[]) {
    selectedRows.value = selection
  }

  function buildActionList(row: MailGroup): ButtonMoreItem[] {
    return [
      {
        ...editAction,
        label: 'pages.config.mailAccount.group.form.titles.edit',
        auth: 'system:mail-group:update',
        onSelect: () => openEdit(row)
      },
      {
        ...deleteAction,
        label: 'pages.config.mailAccount.group.delete',
        auth: 'system:mail-group:delete',
        onSelect: () => deleteGroups([row], false)
      }
    ]
  }

  const switching = reactive(new Set<string>())
  let viewVersion = 0
  let deleting = false
  const formVisible = ref(false)
  const formMode = ref<'create' | 'edit'>('create')
  const { pending: submitting, submit } = useFormSubmission(formVisible)
  const formRef = ref<FormInstance>()
  const emptyGroup = { id: '', name: '', active: true, sort: 1, remark: '' }
  const formModel = reactive({ ...emptyGroup })
  const canSave = computed(() =>
    hasAuth(`system:mail-group:${formMode.value === 'create' ? 'create' : 'update'}`)
  )
  const formRules = computed<FormRules>(() => ({
    name: [
      {
        required: true,
        whitespace: true,
        message: t('pages.config.mailAccount.group.messages.enterName'),
        trigger: 'blur'
      }
    ]
  }))
  const activeFormRules = useOverlayRules(() => formVisible.value, formRules)
  function refreshGroups() {
    if (owner.value && canQuery.value) void refreshData()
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
      cancelRequest()
      clearData()
      selectedRows.value = []
      formVisible.value = false
      refreshGroups()
    },
    { flush: 'sync' }
  )
  watch(
    canSave,
    (allowed) => {
      if (!allowed) formVisible.value = false
    },
    { flush: 'sync' }
  )

  function openCreate() {
    if (!owner.value || !hasAuth('system:mail-group:create')) return
    formMode.value = 'create'
    Object.assign(formModel, emptyGroup)
    formVisible.value = true
  }
  function openEdit(row: MailGroup) {
    if (!canAct('update')) return
    formMode.value = 'edit'
    Object.assign(formModel, {
      id: row.id,
      name: row.name,
      active: row.active === 1,
      sort: row.sort,
      remark: row.remark ?? ''
    })
    formVisible.value = true
  }
  function canAct(action: string, current = viewVersion) {
    return (
      !!owner.value &&
      current === viewVersion &&
      canQuery.value &&
      hasAuth(`system:mail-group:${action}`)
    )
  }
  function beforeFormClose() {
    if (!submitting.value) formVisible.value = false
  }
  function handleFormClosed() {
    if (formVisible.value) return
    formRef.value?.clearValidate()
    Object.assign(formModel, emptyGroup)
  }
  const handleSubmit = () =>
    submit(async (current) => {
      if (!formRef.value || !owner.value || !canSave.value) return
      try {
        if (!(await formRef.value.validate().catch(() => false)) || !current() || !canSave.value)
          return
        const payload = {
          name: formModel.name.trim(),
          active: formModel.active ? (1 as const) : (0 as const),
          sort: formModel.sort,
          remark: formModel.remark.trim() || null
        }
        if (formMode.value === 'create') await fetchMailGroupCreate(payload)
        else {
          const { active, ...fields } = payload
          await fetchMailGroupUpdate({
            ...fields,
            ...(hasAuth('system:mail-group:enable') ? { active } : {}),
            id: formModel.id
          })
        }
        if (!current() || !canSave.value) return
        ElMessage.success(
          t(
            `pages.config.mailAccount.group.messages.${formMode.value === 'create' ? 'createSuccess' : 'updateSuccess'}`
          )
        )
        formVisible.value = false
        refreshGroups()
      } catch {
        /* Keep the form and its input on rejection. */
      }
    })
  async function handleToggleActive(row: MailGroup, value: boolean) {
    if (!canAct('enable') || switching.has(row.id)) return
    const current = viewVersion
    const active = value ? 1 : 0
    switching.add(row.id)
    try {
      await fetchMailGroupSetActive(row.id, active)
      if (!canAct('enable', current)) return
      row.active = active
      ElMessage.success(
        t(`pages.config.mailAccount.group.messages.${value ? 'activeSuccess' : 'inactiveSuccess'}`)
      )
      refreshGroups()
    } catch {
      /* Do not optimistically toggle. */
    } finally {
      switching.delete(row.id)
    }
  }
  function handleBatchDelete() {
    return deleteGroups([...selectedRows.value], true)
  }
  async function deleteGroups(rows: MailGroup[], batch: boolean) {
    if (!canAct('delete') || deleting || !rows.length) return
    const current = viewVersion
    deleting = true
    try {
      await confirmAction(
        batch
          ? t('pages.config.mailAccount.group.messages.batchDeleteConfirm', { count: rows.length })
          : t('pages.config.mailAccount.group.messages.confirmDelete', { name: rows[0].name }),
        t(`pages.config.mailAccount.group.messages.${batch ? 'batchDeleteTitle' : 'deleteTitle'}`),
        {
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          type: 'warning'
        }
      )
      if (!canAct('delete', current)) return
      if (batch) await fetchMailGroupDeleteBatch(rows.map((row) => row.id))
      else await fetchMailGroupDelete(rows[0].id)
      if (!canAct('delete', current)) return
      ElMessage.success(
        t(
          `pages.config.mailAccount.group.messages.${batch ? 'batchDeleteSuccess' : 'deleteSuccess'}`
        )
      )
      selectedRows.value = []
      void refreshRemove()
    } catch {
      /* 409 rejects the whole batch; keep rows and selection. */
    } finally {
      deleting = false
    }
  }
</script>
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
        @refresh="refreshGroups"
      >
        <template #left>
          <ElSpace wrap>
            <ElButton v-if="hasAuth('system:mail-group:create')" @click="openCreate" v-ripple>
              {{ t('pages.config.mailAccount.group.add') }}
            </ElButton>
            <ElButton
              v-if="canQuery && hasAuth('system:mail-group:delete')"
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

    <ElDialog
      :close-on-press-escape="false"
      :close-on-click-modal="false"
      v-model="formVisible"
      :title="
        formMode === 'create'
          ? t('pages.config.mailAccount.group.form.titles.create')
          : t('pages.config.mailAccount.group.form.titles.edit')
      "
      width="min(460px, calc(100% - 24px))"
      class="mail-group-dialog"
      :before-close="beforeFormClose"
      align-center
      append-to-body
      @closed="handleFormClosed"
    >
      <ElForm
        ref="formRef"
        :model="formModel"
        :rules="activeFormRules"
        :validate-on-rule-change="false"
        label-width="auto"
        :inert="submitting || undefined"
        :aria-busy="submitting"
        @submit.prevent="handleSubmit"
      >
        <ElFormItem :label="t('pages.config.mailAccount.group.form.fields.name')" prop="name">
          <ElInput
            v-model="formModel.name"
            maxlength="120"
            :placeholder="t('pages.config.mailAccount.group.form.placeholders.name')"
          />
        </ElFormItem>
        <ElFormItem :label="t('pages.config.mailAccount.group.form.fields.active')">
          <ElSwitch
            v-model="formModel.active"
            :disabled="formMode === 'edit' && !hasAuth('system:mail-group:enable')"
          />
        </ElFormItem>
        <ElFormItem :label="t('pages.config.mailAccount.group.form.fields.sort')">
          <ElInputNumber v-model="formModel.sort" :min="0" :max="9999" controls-position="right" />
        </ElFormItem>
        <ElFormItem :label="t('pages.config.mailAccount.group.form.fields.remark')">
          <ElInput
            v-model="formModel.remark"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('pages.config.mailAccount.group.form.placeholders.remark')"
          />
        </ElFormItem>
      </ElForm>

      <template #footer>
        <ElButton :disabled="submitting" @click="formVisible = false">{{
          t('common.cancel')
        }}</ElButton>
        <ElButton
          type="primary"
          :aria-busy="submitting"
          :disabled="submitting"
          @click="handleSubmit"
          >{{ t('table.form.submit') }}</ElButton
        >
      </template>
    </ElDialog>
  </div>
</template>

<style scoped lang="scss">
  .mail-group-dialog {
    display: flex;
    flex-direction: column;
    max-width: min(1280px, calc(100% - 24px));
    max-height: calc(100dvh - 24px);

    :deep(.el-dialog__body) {
      min-height: 0;
      overflow: auto;
    }
  }
</style>
