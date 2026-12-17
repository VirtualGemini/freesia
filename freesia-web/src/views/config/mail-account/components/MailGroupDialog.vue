<script setup lang="ts">
  import { computed, reactive, ref, watch, h } from 'vue'
  import {
    ElMessage,
    ElMessageBox,
    ElSwitch,
    type FormInstance,
    type FormRules
  } from 'element-plus'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useI18n } from 'vue-i18n'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { editAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import FreesiaTable from '@/components/core/tables/freesia-table/index.vue'
  import {
    fetchMailGroupCreate,
    fetchMailGroupDelete,
    fetchMailGroupDeleteBatch,
    fetchMailGroupList,
    fetchMailGroupUpdate,
    fetchMailGroupSetActive,
    type MailGroup
  } from '@/api/mail'

  const props = defineProps<{
    visible: boolean
  }>()

  const emit = defineEmits<{
    (e: 'update:visible', value: boolean): void
    (e: 'changed'): void
  }>()

  const { t } = useI18n()
  const { hasAuth } = useAuth()

  const dialogVisible = computed({
    get: () => props.visible,
    set: (value) => emit('update:visible', value)
  })

  const loading = ref(false)
  const groups = ref<MailGroup[]>([])
  const dirty = ref(false)

  const groupPage = ref(1)
  const pageSize = 5
  const selectedRows = ref<MailGroup[]>([])

  function handleSelectionChange(selection: MailGroup[]) {
    selectedRows.value = selection
  }

  const groupPagination = computed(() => ({
    current: groupPage.value,
    size: pageSize,
    total: groups.value.length
  }))

  const pagedGroups = computed(() => {
    const start = (groupPage.value - 1) * pageSize
    return groups.value.slice(start, start + pageSize)
  })

  const groupColumns = computed(() => [
    ...(hasAuth('system:mail-group:delete') ? [{ type: 'selection' as const, width: 46 }] : []),
    {
      prop: 'name',
      label: t('pages.config.mailAccount.group.columns.name'),
      minWidth: 160,
      showOverflowTooltip: true
    },
    {
      prop: 'active',
      label: t('pages.config.mailAccount.group.columns.active'),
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
      label: t('pages.config.mailAccount.group.columns.sort'),
      width: 80,
      align: 'center'
    },
    {
      prop: 'accountCount',
      label: t('pages.config.mailAccount.group.columns.accountCount'),
      width: 90,
      align: 'center'
    },
    {
      prop: 'remark',
      label: t('pages.config.mailAccount.group.columns.remark'),
      minWidth: 160,
      showOverflowTooltip: true,
      formatter: (row: MailGroup) => row.remark || '-'
    },
    {
      prop: 'operation',
      label: t('pages.config.mailAccount.group.columns.operation'),
      width: 120,
      fixed: 'right' as const,
      formatter: (row: MailGroup) => h(FreesiaButtonMore, { list: buildActionList(row) })
    }
  ])

  function buildActionList(row: MailGroup): ButtonMoreItem[] {
    return [
      { ...editAction, auth: 'system:mail-group:update', onSelect: () => openEdit(row) },
      {
        ...deleteAction,
        auth: 'system:mail-group:delete',
        onSelect: () => deleteGroups([row], false)
      }
    ]
  }

  const canQuery = computed(() => hasAuth('system:mail-group:query'))
  const switching = reactive(new Set<string>())
  let viewVersion = 0
  let queryVersion = 0
  let deleting = false
  const formVisible = ref(false)
  const formMode = ref<'create' | 'edit'>('create')
  const submitting = ref(false)
  const formRef = ref<FormInstance>()
  const formModel = reactive({ id: '', name: '', active: true, sort: 1, remark: '' })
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
  const handleGroupPageChange = (page: number) => {
    groupPage.value = page
  }

  async function loadGroups() {
    if (!props.visible || !canQuery.value) return
    const current = ++queryVersion
    loading.value = true
    try {
      const list = await fetchMailGroupList()
      if (current !== queryVersion) return
      groups.value = list
      groupPage.value = Math.min(groupPage.value, Math.max(1, Math.ceil(list.length / pageSize)))
    } catch {
      if (current === queryVersion) groups.value = []
    } finally {
      if (current === queryVersion) loading.value = false
    }
  }
  watch(
    () => props.visible,
    (visible) => {
      viewVersion++
      queryVersion++
      if (visible) {
        dirty.value = false
        groups.value = []
        selectedRows.value = []
        void loadGroups()
      } else {
        formVisible.value = false
        if (dirty.value) emit('changed')
      }
    },
    { flush: 'sync' }
  )
  watch(
    canQuery,
    (allowed) => {
      queryVersion++
      if (allowed) void loadGroups()
      else {
        groups.value = []
        selectedRows.value = []
        if (formMode.value === 'edit') formVisible.value = false
      }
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
    if (!props.visible || !hasAuth('system:mail-group:create')) return
    formMode.value = 'create'
    Object.assign(formModel, { id: '', name: '', active: true, sort: 1, remark: '' })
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
      props.visible &&
      current === viewVersion &&
      canQuery.value &&
      hasAuth(`system:mail-group:${action}`)
    )
  }
  function beforeFormClose(done: () => void) {
    if (!submitting.value) done()
  }
  function handleFormClosed() {
    if (!formVisible.value) formRef.value?.clearValidate()
  }
  async function handleSubmit() {
    if (
      !formRef.value ||
      !formVisible.value ||
      !props.visible ||
      !canSave.value ||
      submitting.value
    )
      return
    const current = viewVersion
    submitting.value = true
    try {
      if (
        !(await formRef.value.validate().catch(() => false)) ||
        current !== viewVersion ||
        !canSave.value ||
        !formVisible.value
      )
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
      if (current !== viewVersion || !canSave.value) return
      ElMessage.success(
        t(
          `pages.config.mailAccount.group.messages.${formMode.value === 'create' ? 'createSuccess' : 'updateSuccess'}`
        )
      )
      dirty.value = true
      formVisible.value = false
      void loadGroups()
    } catch {
      /* Keep the form and its input on rejection. */
    } finally {
      submitting.value = false
    }
  }
  async function handleToggleActive(row: MailGroup, value: boolean) {
    if (!canAct('enable') || switching.has(row.id)) return
    const current = viewVersion
    const active = value ? 1 : 0
    switching.add(row.id)
    try {
      await fetchMailGroupSetActive(row.id, active)
      if (!canAct('enable', current)) return
      row.active = active
      dirty.value = true
      ElMessage.success(
        t(`pages.config.mailAccount.group.messages.${value ? 'activeSuccess' : 'inactiveSuccess'}`)
      )
      void loadGroups()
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
      await ElMessageBox.confirm(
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
      dirty.value = true
      selectedRows.value = []
      void loadGroups()
    } catch {
      /* 409 rejects the whole batch; keep rows and selection. */
    } finally {
      deleting = false
    }
  }
</script>
<template>
  <ElDialog
    v-model="dialogVisible"
    :title="t('pages.config.mailAccount.group.title')"
    width="860px"
    class="mail-group-dialog"
    align-center
    :close-on-click-modal="false"
  >
    <div class="mb-3 flex items-center gap-2">
      <ElButton v-if="hasAuth('system:mail-group:create')" @click="openCreate" v-ripple>
        {{ t('pages.config.mailAccount.group.add') }}
      </ElButton>
      <ElButton
        v-if="canQuery && hasAuth('system:mail-group:delete')"
        type="danger"
        plain
        :disabled="selectedRows.length === 0"
        @click="handleBatchDelete"
        v-ripple
      >
        {{ t('common.batchDelete') }}
      </ElButton>
    </div>

    <FreesiaTable
      v-if="canQuery"
      row-key="id"
      :loading="loading"
      :data="pagedGroups"
      :columns="groupColumns"
      :pagination="groupPagination"
      :pagination-options="{
        pageSizes: [pageSize],
        layout: 'total, prev, pager, next'
      }"
      :show-table-header="false"
      size="small"
      height="min(237px, max(140px, calc(100dvh - 240px)))"
      max-height="600px"
      empty-height="min(237px, max(140px, calc(100dvh - 240px)))"
      @pagination:current-change="handleGroupPageChange"
      @selection-change="handleSelectionChange"
    />

    <template #footer>
      <ElButton @click="dialogVisible = false">{{ t('common.confirm') }}</ElButton>
    </template>
  </ElDialog>

  <ElDialog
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
    :close-on-click-modal="false"
    @closed="handleFormClosed"
  >
    <ElForm
      ref="formRef"
      :model="formModel"
      :rules="formRules"
      label-width="auto"
      :disabled="submitting"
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
      <ElButton type="primary" :disabled="submitting" @click="handleSubmit">{{
        t('table.form.submit')
      }}</ElButton>
    </template>
  </ElDialog>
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
