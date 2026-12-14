<template>
  <div
    v-if="draftOwnerLive"
    v-loading="pageLoading"
    class="mail-template-page freesia-full-height"
    :element-loading-text="t('common.loading')"
  >
    <FreesiaSearchBar
      v-show="canQuery && showSearchBar && activeTab === 'list'"
      v-model="searchForm"
      :items="searchItems"
      @search="handleSearch"
      @reset="handleReset"
    />

    <Transition :name="`mail-editor-slide-${transitionDirection}`" mode="out-in">
      <ElCard
        v-if="activeTab === 'list'"
        key="list"
        class="freesia-table-card"
        :style="{ 'margin-top': showSearchBar ? '12px' : '0' }"
      >
        <FreesiaTableHeader
          v-model:columns="columnChecks"
          v-model:showSearchBar="showSearchBar"
          @refresh="refreshData"
        >
          <template #left>
            <ElSpace wrap>
              <ElButton
                v-if="canAccess('system:mail-template:create')"
                :disabled="pageLoading"
                @click="openCreateDialog"
                v-ripple
              >
                {{ t('pages.config.mailTemplate.actions.add') }}
              </ElButton>
              <ElButton
                v-if="canAccess('system:mail-template:delete')"
                class="freesia-batch-delete"
                type="danger"
                plain
                :disabled="pageLoading || selectedRows.length === 0 || hasSelectedSystemTemplate"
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

      <MailEditor
        v-else-if="activeTab === 'editor' && editingTemplate"
        ref="mailEditorRef"
        :key="editorMountKey"
        :source-id="editorDraftId"
        :draft-origin="draftOrigin"
        class="mail-template-editor-view"
        :template="editingTemplate"
        :metadata="metadata"
        :read-only="
          editingTemplate.templateType === 'SYSTEM' ||
          !canAccess(
            editingTemplate.id ? 'system:mail-template:update' : 'system:mail-template:create'
          )
        "
        @back="onEditorBack"
        @saved="onEditorSaved"
      />
    </Transition>

    <ElDialog
      v-model="dialogVisible"
      :title="
        dialogMode !== 'edit'
          ? t('pages.config.mailTemplate.form.titles.create')
          : t('pages.config.mailTemplate.form.titles.edit')
      "
      :width="dialogWidth"
      align-center
      class="mail-template-dialog"
      :close-on-click-modal="false"
      :before-close="beforeDialogClose"
      @closed="handleDialogClosed"
    >
      <ElForm
        ref="formRef"
        :aria-busy="submitLoading"
        :model="formModel"
        :rules="formRules"
        :label-width="formLabelWidth"
        label-position="right"
        class="mail-template-form"
      >
        <ElRow :gutter="16">
          <ElCol :span="formHalfSpan">
            <ElFormItem :label="t('pages.config.mailTemplate.form.fields.name')" prop="name">
              <ElInput
                v-model="formModel.name"
                :placeholder="t('pages.config.mailTemplate.form.placeholders.name')"
              />
            </ElFormItem>
          </ElCol>
          <ElCol :span="formHalfSpan">
            <ElFormItem prop="sendType">
              <template #label>
                <LabelTooltip
                  :label="t('pages.config.mailTemplate.form.fields.sendType')"
                  :tooltip="t('pages.config.mailTemplate.form.tooltips.sendType')"
                />
              </template>
              <ElSelect
                v-model="formModel.sendType"
                :disabled="dialogMode === 'edit' || submitLoading"
                @change="changeCategory"
                :placeholder="t('pages.config.mailTemplate.form.placeholders.sendType')"
              >
                <ElOption
                  v-for="option in sendTypeOptions"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </ElSelect>
            </ElFormItem>
          </ElCol>
        </ElRow>

        <ElRow :gutter="16">
          <ElCol :span="formHalfSpan">
            <ElFormItem :label="t('pages.config.mailTemplate.form.fields.templateType')">
              <ElSelect
                v-model="formModel.templateType"
                disabled
                :placeholder="t('pages.config.mailTemplate.form.placeholders.templateType')"
              >
                <ElOption
                  v-for="option in templateTypeOptions"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </ElSelect>
            </ElFormItem>
          </ElCol>
          <ElCol :span="formHalfSpan">
            <ElFormItem>
              <template #label>
                <LabelTooltip
                  :label="t('pages.config.mailTemplate.form.fields.enabled')"
                  :tooltip="t('pages.config.mailTemplate.enabledHint')"
                />
              </template>
              <ElSwitch
                v-model="formModel.enabled"
                :disabled="!canAccess('system:mail-template:enable')"
              />
            </ElFormItem>
          </ElCol>
        </ElRow>

        <ElRow :gutter="16"
          ><ElCol :span="formHalfSpan">
            <ElFormItem :label="t('mail.record.language')" prop="language">
              <ElSelect
                v-model="formModel.language"
                :disabled="dialogMode === 'edit' || submitLoading"
                @change="changeCategory"
              >
                <ElOption v-for="option in languageOptions" :key="option.value" v-bind="option" />
              </ElSelect>
            </ElFormItem> </ElCol
        ></ElRow>

        <ElFormItem :label="t('pages.config.mailTemplate.form.fields.subject')" prop="subject">
          <ElInput
            v-model="formModel.subject"
            type="textarea"
            :rows="1"
            resize="none"
            :placeholder="t('pages.config.mailTemplate.form.placeholders.subject')"
          />
        </ElFormItem>

        <ElFormItem :label="t('pages.config.mailTemplate.form.fields.remark')">
          <ElInput
            v-model="formModel.remark"
            type="textarea"
            :rows="2"
            show-word-limit
            :placeholder="t('pages.config.mailTemplate.form.placeholders.remark')"
          />
        </ElFormItem>
      </ElForm>

      <template #footer>
        <ElButton :disabled="submitLoading" @click="handleDialogClose">
          {{ t('common.cancel') }}
        </ElButton>
        <ElButton type="primary" :disabled="submitLoading" @click="handleSubmitAndEditMail">
          {{ t('pages.config.mailTemplate.actions.editMail') }}
        </ElButton>
        <ElButton type="primary" :disabled="submitLoading" @click="handleSubmit">
          {{ t('table.form.submit') }}
        </ElButton>
      </template>
    </ElDialog>

    <MailPreviewDialog
      v-model:visible="previewVisible"
      :metadata="metadata"
      :example="previewExample"
    />
  </div>
</template>

<script setup lang="ts">
  import { computed, defineComponent, h, onMounted, reactive, ref, watch } from 'vue'
  import { QuestionFilled } from '@element-plus/icons-vue'
  import {
    ElDropdown,
    ElDropdownItem,
    ElDropdownMenu,
    ElIcon,
    ElMessage,
    ElMessageBox,
    ElSwitch,
    ElTag,
    ElTooltip,
    type FormInstance,
    type FormRules
  } from 'element-plus'
  import { useRoute, useRouter } from 'vue-router'
  import { useI18n } from 'vue-i18n'
  import { useWindowSize } from '@vueuse/core'
  import { useTable } from '@/hooks/core/useTable'
  import { useAuth } from '@/hooks/core/useAuth'
  import FreesiaButtonTable from '@/components/core/forms/freesia-button-table/index.vue'
  import MailPreviewDialog from './components/MailPreviewDialog.vue'
  import MailEditor from './components/MailEditor.vue'
  import {
    type MailTemplate,
    type MailTemplateKind,
    type MailLanguage,
    fetchBuiltinTemplate,
    type MailTemplateMetadata,
    type MailTemplateSaveCommand,
    fetchMailTemplateCreate,
    fetchMailTemplateDelete,
    fetchMailTemplateDeleteBatch,
    fetchMailTemplateGet,
    fetchMailTemplateMetadata,
    fetchMailTemplatePage,
    fetchMailTemplateUpdate,
    fetchMailTemplateUpdateEnabled
  } from '@/api/mailTemplate'
  import {
    createEmptyMailTemplateMetadata,
    prepareExample,
    type DisplayExample,
    type EditorTemplate
  } from './metadata'
  import { TemplateInputError, invalid, validateTemplate } from './template-content'
  import { isRecord } from './drafts'
  import { editorIssue, useTabDrafts } from './use-tab-drafts'
  import { HttpError } from '@/utils/http/error'
  import { formatDisplayTime } from '@/utils/time'

  defineOptions({ name: 'MailTemplatePage' })

  type DialogMode = 'create' | 'edit' | 'copy'

  interface MailTemplateFormModel {
    name: string
    sendType: string
    language: MailLanguage
    templateType: MailTemplateKind
    subject: string
    enabled: boolean
    remark: string
  }

  type MailTemplateSearchForm = {
    name?: string
    sendType?: string
    language?: MailLanguage
    templateType?: MailTemplateKind
    enabled?: number
    remark?: string
    createTimeRange?: [string, string]
    updateTimeRange?: [string, string]
  }

  const { hasAuth: canAccess } = useAuth()
  const canQuery = computed(() => canAccess('system:mail-template:query'))
  const drafts = useTabDrafts()
  const draftOwnerLive = computed(() => drafts.live())
  const route = useRoute()
  const router = useRouter()
  const { t } = useI18n()
  const { width } = useWindowSize()

  const isMobile = computed(() => width.value <= 640)
  const dialogWidth = computed(() => (isMobile.value ? 'calc(100vw - 24px)' : '880px'))
  const formHalfSpan = computed(() => (isMobile.value ? 24 : 12))
  const formLabelWidth = computed(() => (isMobile.value ? '120px' : 'auto'))
  const metadata = ref<MailTemplateMetadata>(createEmptyMailTemplateMetadata())

  const sendTypeOptions = computed(() =>
    metadata.value.sendTypes.map((value) => ({
      label: t(`mail.purpose.${value}`),
      value
    }))
  )
  const languageOptions = computed(() =>
    metadata.value.languages.map((value) => ({
      label: value === 'zh' ? '简体中文' : 'English',
      value
    }))
  )
  const templateTypeOptions = computed(() =>
    metadata.value.templateTypes.map((value) => ({
      label: value === 'SYSTEM' ? t('common.status.builtin') : t('common.status.custom'),
      value
    }))
  )
  function sendTypeLabel(code: string) {
    return t(`mail.purpose.${code}`)
  }

  function templateTypeLabel(kind: string) {
    if (kind === 'SYSTEM') return t('common.status.builtin')
    if (kind === 'CUSTOM') return t('common.status.custom')
    return kind
  }

  const searchForm = ref<MailTemplateSearchForm>({
    name: undefined,
    sendType: undefined,
    templateType: undefined,
    enabled: undefined,
    remark: undefined,
    createTimeRange: undefined,
    updateTimeRange: undefined
  })
  const showSearchBar = ref(false)

  const searchItems = computed(() => [
    {
      label: 'pages.config.mailTemplate.search.name',
      key: 'name',
      type: 'input',
      props: { clearable: true }
    },
    {
      label: 'pages.config.mailTemplate.search.sendType',
      key: 'sendType',
      type: 'select',
      props: { clearable: true, options: sendTypeOptions.value }
    },
    {
      label: 'mail.record.language',
      key: 'language',
      type: 'select',
      props: { clearable: true, options: languageOptions.value }
    },
    {
      label: 'pages.config.mailTemplate.search.templateType',
      key: 'templateType',
      type: 'select',
      props: { clearable: true, options: templateTypeOptions.value }
    },
    {
      label: 'pages.config.mailTemplate.search.enabled',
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
      label: 'pages.config.mailTemplate.search.remark',
      key: 'remark',
      type: 'input',
      props: { clearable: true }
    },
    {
      label: 'pages.config.mailTemplate.search.createTimeRange',
      key: 'createTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'YYYY-MM-DD HH:mm:ss',
        startPlaceholder: 'pages.config.mailTemplate.search.placeholders.startTime',
        endPlaceholder: 'pages.config.mailTemplate.search.placeholders.endTime',
        rangeSeparator: 'pages.config.mailTemplate.search.rangeSeparator'
      }
    },
    {
      label: 'pages.config.mailTemplate.search.updateTimeRange',
      key: 'updateTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'YYYY-MM-DD HH:mm:ss',
        startPlaceholder: 'pages.config.mailTemplate.search.placeholders.startTime',
        endPlaceholder: 'pages.config.mailTemplate.search.placeholders.endTime',
        rangeSeparator: 'pages.config.mailTemplate.search.rangeSeparator'
      }
    }
  ])

  const dialogVisible = ref(false)
  const dialogMode = ref<DialogMode>('create')
  const submitLoading = ref(false)
  const currentEditId = ref('')
  const formSort = ref(1)
  const freesiaTableRef = ref()
  const selectedRows = ref<MailTemplate[]>([])
  const formRef = ref<FormInstance>()
  const formModel = reactive(createDefaultForm())
  const formContent = ref('')
  const mailEditorRef = ref<InstanceType<typeof MailEditor>>()

  // ── 编辑器模式：URL query + sessionStorage 共同保持当前标签页内的编辑状态 ──
  const EDITOR_QUERY_KEY = 'editorId'
  const activeTab = ref<'list' | 'editor'>('list')
  const transitionDirection = ref<'left' | 'right'>('left')
  const editingTemplate = ref<EditorTemplate | null>(null)
  const editorMountKey = ref('')
  const editorDraftId = ref('')
  const draftOrigin = ref<'copy' | 'create'>('create')

  const previewVisible = ref(false)
  const previewExample = ref<DisplayExample | null>(null)
  const formSourceId = ref('')
  let formVersion = 0
  let builtinVersion = 0
  let builtinKey = ''
  let baseSubject = ''
  let draftBaseline = ''
  const hasSelectedSystemTemplate = computed(() =>
    selectedRows.value.some((row) => row.templateType === 'SYSTEM')
  )

  const LabelTooltip = defineComponent({
    props: {
      label: { type: String, required: true },
      tooltip: { type: String, required: true }
    },
    setup(props) {
      return () =>
        h('span', { class: 'flex items-center' }, [
          h('span', props.label),
          h(ElTooltip, { content: props.tooltip, placement: 'top' }, () =>
            h(ElIcon, { class: 'ml-0.5 cursor-help text-[var(--el-text-color-secondary)]' }, () =>
              h(QuestionFilled)
            )
          )
        ])
    }
  })

  const formRules = reactive<FormRules<MailTemplateFormModel>>({
    name: [
      {
        required: true,
        message: t('pages.config.mailTemplate.messages.enterName'),
        trigger: 'blur'
      }
    ],
    sendType: [
      {
        required: true,
        message: t('pages.config.mailTemplate.messages.selectSendType'),
        trigger: 'change'
      }
    ],
    language: [
      {
        required: true,
        message: t('pages.config.mailTemplate.messages.selectLanguage'),
        trigger: 'change'
      }
    ],
    subject: [
      {
        required: true,
        whitespace: true,
        message: t('pages.config.mailTemplate.messages.enterSubject'),
        trigger: 'blur'
      }
    ]
  })

  const pageLoadingCount = ref(0)
  const pageLoading = computed(() => pageLoadingCount.value > 0)

  const {
    columns,
    columnChecks,
    data,
    loading,
    pagination,
    getData: getTableData,
    replaceSearchParams,
    resetSearchParams: resetTableSearchParams,
    handleSizeChange,
    handleCurrentChange,
    refreshData: refreshTableData,
    cancelRequest,
    clearData
  } = useTable({
    core: {
      apiFn: fetchMailTemplatePage,
      immediate: canQuery.value,
      apiParams: {
        page: 1,
        size: 20
      },
      paginationKey: {
        current: 'page',
        size: 'size'
      },
      columnsFactory: () => [
        {
          type: 'selection',
          width: 52,
          selectable: (row: MailTemplate) => row.templateType === 'CUSTOM'
        },
        { type: 'index', label: t('table.column.index'), minWidth: 70 },
        {
          prop: 'name',
          label: 'pages.config.mailTemplate.columns.name',
          minWidth: 180,
          showOverflowTooltip: true
        },
        {
          prop: 'sendType',
          label: 'pages.config.mailTemplate.columns.sendType',
          minWidth: 180,
          showOverflowTooltip: true,
          formatter: (row: MailTemplate) => sendTypeLabel(row.sendType || row.type)
        },
        {
          prop: 'language',
          label: 'mail.record.language',
          minWidth: 100,
          formatter: (row: MailTemplate) =>
            languageOptions.value.find((x) => x.value === row.language)?.label || row.language
        },
        {
          prop: 'templateType',
          label: 'pages.config.mailTemplate.columns.templateType',
          minWidth: 120,
          align: 'center',
          formatter: (row: MailTemplate) =>
            h(ElTag, { type: row.templateType === 'SYSTEM' ? 'danger' : 'info' }, () =>
              templateTypeLabel(row.templateType)
            )
        },
        {
          prop: 'subject',
          label: 'pages.config.mailTemplate.columns.subject',
          minWidth: 200,
          showOverflowTooltip: true,
          formatter: (row: MailTemplate) => row.subject || '-'
        },
        {
          prop: 'enabled',
          label: 'pages.config.mailTemplate.columns.enabled',
          minWidth: 100,
          formatter: (row: MailTemplate) =>
            row.templateType === 'SYSTEM'
              ? t('common.status.builtin')
              : h(ElSwitch, {
                  modelValue: row.enabled === 1,
                  disabled: pageLoading.value || !canAccess('system:mail-template:enable'),
                  'onUpdate:modelValue': (val: string | number | boolean) =>
                    handleEnabledChange(row, !!val)
                })
        },
        {
          prop: 'remark',
          label: 'pages.config.mailTemplate.columns.remark',
          minWidth: 160,
          showOverflowTooltip: true,
          formatter: (row: MailTemplate) => row.remark || '-'
        },
        {
          prop: 'createTime',
          label: 'pages.config.mailTemplate.columns.createTime',
          minWidth: 180,
          sortable: true,
          formatter: (row: MailTemplate) => formatDisplayTime(row.createTime)
        },
        {
          prop: 'updateTime',
          label: 'pages.config.mailTemplate.columns.updateTime',
          minWidth: 180,
          sortable: true,
          formatter: (row: MailTemplate) => formatDisplayTime(row.updateTime)
        },
        {
          prop: 'operation',
          label: 'pages.config.mailTemplate.columns.operation',
          width: 136,
          fixed: 'right',
          align: 'center',
          formatter: (row: MailTemplate) => renderOperationButtons(row)
        }
      ]
    }
  })

  watch(
    draftOwnerLive,
    (live) => {
      if (live) return
      // Kept-alive routes can outlive logout or an account change. Clear memory as well as
      // tab storage, without animating the previous owner's content through the boundary.
      ++formVersion
      ++builtinVersion
      drafts.close()
      cancelRequest()
      clearData()
      dialogVisible.value = false
      previewVisible.value = false
      previewExample.value = null
      editingTemplate.value = null
      activeTab.value = 'list'
      selectedRows.value = []
      metadata.value = createEmptyMailTemplateMetadata()
      fillForm()
    },
    { flush: 'sync' }
  )

  async function withPageLoading<T>(runner: () => Promise<T>) {
    pageLoadingCount.value += 1
    try {
      return await runner()
    } finally {
      pageLoadingCount.value = Math.max(0, pageLoadingCount.value - 1)
    }
  }

  async function refreshData() {
    if (canQuery.value) await withPageLoading(() => refreshTableData())
  }

  function createDefaultForm(): MailTemplateFormModel {
    return {
      name: '',
      sendType: '',
      language: 'zh',
      templateType: 'CUSTOM',
      subject: '',
      enabled: false,
      remark: ''
    }
  }

  function renderOperationButtons(row: MailTemplate) {
    const moreItems: ReturnType<typeof h>[] = []

    if (canAccess('system:mail-template:query')) {
      moreItems.push(
        h(ElDropdownItem, { onClick: () => openPreviewFromRow(row) }, () =>
          t('pages.config.mailTemplate.actions.preview')
        )
      )
    }

    if (canAccess('system:mail-template:create')) {
      moreItems.push(
        h(ElDropdownItem, { onClick: () => openCopyDialog(row) }, () =>
          t('pages.config.mailTemplate.actions.copy')
        )
      )
    }

    return h(
      'div',
      { class: 'mail-template-operation-buttons flex items-center justify-center' },
      [
        canAccess('system:mail-template:update') && row.templateType === 'CUSTOM'
          ? h(FreesiaButtonTable, { type: 'edit', onClick: () => openEditDialog(row) })
          : canAccess('system:mail-template:query')
            ? h(FreesiaButtonTable, { type: 'view', onClick: () => openEditorById(row.id) })
            : null,
        canAccess('system:mail-template:delete') && row.templateType !== 'SYSTEM'
          ? h(FreesiaButtonTable, { type: 'delete', onClick: () => handleDelete(row) })
          : null,
        moreItems.length > 0
          ? h(
              ElDropdown,
              { trigger: 'click' },
              {
                default: () => h(FreesiaButtonTable, { type: 'more' }),
                dropdown: () => h(ElDropdownMenu, {}, () => moreItems)
              }
            )
          : null
      ].filter(Boolean)
    )
  }

  function resolveTemplateId(row?: Pick<MailTemplate, 'id'>) {
    const templateId = row?.id?.trim()
    if (!templateId) {
      ElMessage.error(t('pages.config.mailTemplate.messages.missingId'))
      return null
    }
    return templateId
  }

  function fillForm(detail?: MailTemplate & { content: string }) {
    Object.assign(formModel, createDefaultForm())
    formSort.value = detail?.sort ?? 1
    formContent.value = detail?.content ?? ''
    if (detail)
      Object.assign(formModel, {
        name: detail.name,
        sendType: detail.sendType,
        language: detail.language,
        subject: detail.subject,
        enabled: detail.enabled === 1,
        remark: detail.remark ?? ''
      })
  }
  function formSnapshot() {
    return JSON.stringify({ ...formModel, content: formContent.value })
  }
  // Store only pending fields under their source, not server query results. For edits/copies
  // always refetch the source and never restore readonly classification or official HTML from storage.
  function writeFormDraft() {
    if (!dialogVisible.value || !drafts.live()) return
    try {
      if (formSnapshot() === draftBaseline) drafts.remove(dialogMode.value, formSourceId.value)
      else drafts.write(dialogMode.value, formSourceId.value, { ...formModel, baseSubject })
    } catch {
      reportLocal(new TemplateInputError('draft'))
    }
  }
  watch(formModel, writeFormDraft, { deep: true })
  const categoryKey = () => `${formModel.sendType}:${formModel.language}`
  async function loadBuiltin() {
    const version = ++builtinVersion
    const source = formVersion,
      key = categoryKey(),
      subject = formModel.subject,
      wasDefault = subject === baseSubject
    const builtin = await fetchBuiltinTemplate(formModel.sendType, formModel.language)
    if (
      !drafts.live() ||
      source !== formVersion ||
      version !== builtinVersion ||
      key !== categoryKey() ||
      dialogMode.value !== 'create'
    )
      return false
    if (
      builtin.templateType !== 'SYSTEM' ||
      builtin.language !== formModel.language ||
      builtin.sendType !== formModel.sendType ||
      typeof builtin.content !== 'string'
    )
      invalid('category')
    builtinKey = key
    if (wasDefault && subject === formModel.subject) formModel.subject = builtin.subject
    baseSubject = builtin.subject
    formContent.value = builtin.content
    return true
  }
  async function changeCategory() {
    if (dialogMode.value !== 'create') return // Copies retain the source, including when their language changes.
    try {
      await loadBuiltin()
    } catch (err) {
      reportLocal(err)
    }
  }
  function reportLocal(error: unknown) {
    if (!(error instanceof HttpError)) ElMessage.error(t(editorIssue(error)))
  }
  async function openForm(mode: DialogMode, id = '', resumeDraftEditor = false) {
    if (mode !== 'create' && !canQuery.value) return
    const version = ++formVersion
    await withPageLoading(async () => {
      try {
        if (!metadata.value.sendTypes.length) await loadMetadata(false)
        const detail = mode === 'create' ? undefined : await fetchMailTemplateGet(id)
        if (!drafts.live() || version !== formVersion) return
        if (mode === 'edit' && detail?.templateType !== 'CUSTOM') return
        dialogMode.value = mode
        formSourceId.value = id
        currentEditId.value = mode === 'edit' ? id : ''
        fillForm(detail)
        builtinKey = ''
        baseSubject = ''
        if (mode === 'create') {
          formModel.sendType = metadata.value.sendTypes[0]
          formModel.language = metadata.value.languages[0]
        }
        if (mode === 'copy') {
          formModel.name = ''
          formModel.enabled = false
        }
        draftBaseline = formSnapshot()
        const stored = drafts.read(mode, id)
        if (stored !== null) {
          if (
            !isRecord(stored) ||
            typeof stored.name !== 'string' ||
            typeof stored.subject !== 'string' ||
            typeof stored.remark !== 'string' ||
            typeof stored.enabled !== 'boolean'
          )
            invalid('draft')
          if (mode !== 'edit') {
            if (
              typeof stored.sendType !== 'string' ||
              !metadata.value.sendTypes.includes(stored.sendType) ||
              (stored.language !== 'zh' && stored.language !== 'en')
            )
              invalid('draft')
            formModel.sendType = stored.sendType
            formModel.language = stored.language
          }
          Object.assign(formModel, {
            name: stored.name,
            subject: stored.subject,
            remark: stored.remark
          })
          if (canAccess('system:mail-template:enable')) formModel.enabled = stored.enabled
          baseSubject = typeof stored.baseSubject === 'string' ? stored.baseSubject : ''
        }
        if (mode === 'create' && !(await loadBuiltin())) return
        if (!drafts.live() || version !== formVersion) return
        if (stored === null) draftBaseline = formSnapshot()
        if (resumeDraftEditor && mode !== 'edit') enterDraftEditor(mode)
        else {
          dialogVisible.value = true
          drafts.write('session', 'form', { mode, id })
        }
      } catch (err) {
        reportLocal(err)
      }
    })
  }
  const openCreateDialog = () => openForm('create')
  const openEditDialog = (row: MailTemplate) => openForm('edit', row.id)
  const openCopyDialog = (row: MailTemplate) => openForm('copy', row.id)
  function handleDialogClose() {
    // Capture the last keystroke even if a close beats the batched Vue watcher.
    writeFormDraft()
    ++formVersion
    ++builtinVersion
    drafts.remove('session', 'form')
    dialogVisible.value = false
  }
  function beforeDialogClose(done: () => void) {
    if (!submitLoading.value) {
      handleDialogClose()
      done()
    }
  }
  function handleDialogClosed() {
    if (dialogVisible.value) return
    formRef.value?.clearValidate()
    fillForm()
  }
  function buildPayload(): MailTemplateSaveCommand {
    const payload = {
      name: formModel.name,
      sendType: formModel.sendType,
      language: formModel.language,
      templateType: 'CUSTOM' as const,
      subject: formModel.subject,
      content: formContent.value,
      sort: formSort.value,
      enabled: formModel.enabled ? 1 : 0,
      remark: formModel.remark
    }
    validateTemplate(payload)
    return payload
  }
  function getEditorIdFromQuery() {
    const value = route.query[EDITOR_QUERY_KEY]
    return Array.isArray(value) ? value[0] : value
  }

  function syncEditorQuery(templateId: string) {
    if (getEditorIdFromQuery() === templateId) return
    void router.replace({
      query: {
        ...route.query,
        [EDITOR_QUERY_KEY]: templateId
      }
    })
  }

  function clearEditorQuery() {
    if (!(EDITOR_QUERY_KEY in route.query)) return
    const query = { ...route.query }
    delete query[EDITOR_QUERY_KEY]
    void router.replace({ query })
  }

  function persistEditorSession(templateId: string) {
    drafts.write('session', 'editor', templateId)
  }
  function readEditorSession() {
    const id = drafts.read('session', 'editor')
    return typeof id === 'string' ? id : ''
  }
  function clearEditorSession() {
    drafts.remove('session', 'draft-editor')
    drafts.remove('session', 'editor')
  }
  async function openEditorById(templateId: string, syncQuery = true, showLoading = true) {
    if (!canQuery.value) return
    const openEditor = async () => {
      const detail = await fetchMailTemplateGet(templateId)
      if (!drafts.live()) return
      editorMountKey.value = `saved:${templateId}`
      editingTemplate.value = detail
      transitionDirection.value = 'left'
      activeTab.value = 'editor'
      persistEditorSession(templateId)
      if (syncQuery) syncEditorQuery(templateId)
    }

    if (showLoading) {
      await withPageLoading(openEditor)
    } else {
      await openEditor()
    }
  }

  async function restoreEditorState() {
    const templateId = getEditorIdFromQuery() || readEditorSession()
    if (!templateId) return

    try {
      await openEditorById(templateId, false, false)
    } catch (err) {
      // Network/temporary failures do not sever the recoverable editor route or draft.
      if (
        !(err instanceof HttpError) ||
        ![403, 404].includes(err.httpStatus ?? 0) ||
        !drafts.live()
      )
        return
      editingTemplate.value = null
      activeTab.value = 'list'
      clearEditorQuery()
      clearEditorSession()
    }
  }

  function enterDraftEditor(mode: 'copy' | 'create') {
    const id = formSourceId.value
    const target: EditorTemplate = {
      id: null,
      name: formModel.name,
      templateType: 'CUSTOM',
      sendType: formModel.sendType,
      language: formModel.language,
      subject: formModel.subject,
      content: formContent.value,
      remark: formModel.remark,
      enabled: formModel.enabled ? 1 : 0,
      sort: formSort.value
    }
    handleDialogClose()
    drafts.write(mode, id, { ...formModel, baseSubject })
    drafts.write('session', 'draft-editor', { mode, id })
    draftOrigin.value = mode
    editorDraftId.value = mode === 'copy' ? id : categoryKey()
    editorMountKey.value = `${mode}:${editorDraftId.value}`
    editingTemplate.value = target
    transitionDirection.value = 'left'
    activeTab.value = 'editor'
  }
  const handleSubmit = () => submitForm(false)
  const handleSubmitAndEditMail = () => submitForm(true)
  async function submitForm(editMail: boolean) {
    if (!formRef.value || submitLoading.value || !drafts.live()) return
    submitLoading.value = true
    try {
      if (!(await formRef.value.validate().catch(() => false))) return
      if (dialogMode.value === 'create' && builtinKey !== categoryKey() && !(await loadBuiltin()))
        return
      if (editMail && dialogMode.value !== 'edit') {
        enterDraftEditor(dialogMode.value)
        return
      }
      const payload = buildPayload(),
        submitted = formSnapshot(),
        mode = dialogMode.value,
        id = formSourceId.value
      if (mode === 'edit') await fetchMailTemplateUpdate({ ...payload, id: currentEditId.value })
      else currentEditId.value = await fetchMailTemplateCreate(payload)
      if (!drafts.live()) return
      drafts.remove(mode, id)
      draftBaseline = submitted
      ElMessage.success(
        t(
          mode === 'edit'
            ? 'pages.config.mailTemplate.messages.updateSuccess'
            : 'pages.config.mailTemplate.messages.createSuccess'
        )
      )
      dialogMode.value = 'edit'
      formSourceId.value = currentEditId.value
      if (submitted === formSnapshot()) {
        handleDialogClose()
        if (editMail) {
          await openEditorById(currentEditId.value)
          return
        }
      } else {
        drafts.write('session', 'form', { mode: 'edit', id: currentEditId.value })
        writeFormDraft()
      }
      if (canQuery.value) await refreshTableData()
    } catch (err) {
      reportLocal(err)
    } finally {
      submitLoading.value = false
    }
  }
  async function confirmExitEditor() {
    if (!mailEditorRef.value?.hasUnsavedChanges()) return true
    try {
      await ElMessageBox.confirm(
        t('pages.config.mailTemplate.messages.confirmExitEditor'),
        t('pages.config.mailTemplate.messages.exitEditorTitle'),
        {
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
          type: 'warning'
        }
      )
      return true
    } catch {
      return false
    }
  }

  async function onEditorBack() {
    if (!(await confirmExitEditor())) return
    mailEditorRef.value?.clearEditorState()
    transitionDirection.value = 'right'
    activeTab.value = 'list'
    editingTemplate.value = null
    clearEditorQuery()
    clearEditorSession()
    void refreshData()
  }

  function onEditorSaved(id: string, subject: string, content: string) {
    const editor = editingTemplate.value
    if (!editor || !drafts.live()) return
    if (!editor.id) {
      drafts.remove(draftOrigin.value, formSourceId.value)
      drafts.remove('session', 'draft-editor')
      if (canQuery.value) {
        persistEditorSession(id)
        syncEditorQuery(id)
      }
    }
    // Promote the copy in place, without replacing/remounting the editor or discarding new input.
    Object.assign(editor, { id, subject, content })
  }

  async function openPreviewFromRow(row: MailTemplate) {
    const templateId = resolveTemplateId(row)
    if (!templateId) return

    await withPageLoading(async () => {
      const detail = await fetchMailTemplateGet(templateId)
      try {
        const example = await prepareExample(detail)
        if (drafts.live()) {
          previewExample.value = example
          previewVisible.value = true
        }
      } catch (err) {
        reportLocal(err)
      }
    })
  }

  async function handleSearch(params: MailTemplateSearchForm) {
    if (!canQuery.value) return
    replaceSearchParams({
      name: params.name,
      sendType: params.sendType,
      language: params.language,
      templateType: params.templateType,
      enabled: params.enabled,
      remark: params.remark,
      createTimeStart: params.createTimeRange?.[0]
        ? new Date(params.createTimeRange[0]).toISOString()
        : undefined,
      createTimeEnd: params.createTimeRange?.[1]
        ? new Date(params.createTimeRange[1]).toISOString()
        : undefined,
      updateTimeStart: params.updateTimeRange?.[0]
        ? new Date(params.updateTimeRange[0]).toISOString()
        : undefined,
      updateTimeEnd: params.updateTimeRange?.[1]
        ? new Date(params.updateTimeRange[1]).toISOString()
        : undefined,
      page: 1
    })
    await withPageLoading(() => getTableData(undefined, { operationLogQuery: true }))
  }

  async function handleReset() {
    if (!canQuery.value) return
    searchForm.value = {
      name: undefined,
      sendType: undefined,
      language: undefined,
      templateType: undefined,
      enabled: undefined,
      remark: undefined,
      createTimeRange: undefined,
      updateTimeRange: undefined
    }
    await withPageLoading(() => resetTableSearchParams())
  }

  async function handleEnabledChange(row: MailTemplate, val: boolean) {
    const templateId = resolveTemplateId(row)
    if (!templateId || row.templateType !== 'CUSTOM' || !canAccess('system:mail-template:enable'))
      return

    await withPageLoading(async () => {
      if (val) {
        try {
          validateTemplate(await fetchMailTemplateGet(templateId))
        } catch (err) {
          reportLocal(err)
          return
        }
      }
      await fetchMailTemplateUpdateEnabled(templateId, val ? 1 : 0)
      row.enabled = val ? 1 : 0
      ElMessage.success(
        val
          ? t('pages.config.mailTemplate.messages.enabledSuccess')
          : t('pages.config.mailTemplate.messages.disabledSuccess')
      )
      // 启用互斥由后端保证（同一发件类型仅一条启用），刷新以同步同组其它行状态。
      if (canQuery.value) await refreshTableData()
    })
  }

  async function handleDelete(row: MailTemplate) {
    const templateId = resolveTemplateId(row)
    if (!templateId) return

    await ElMessageBox.confirm(
      t('pages.config.mailTemplate.messages.confirmDelete', { name: row.name }),
      t('pages.config.mailTemplate.messages.deleteTitle'),
      {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        type: 'warning'
      }
    )

    await withPageLoading(async () => {
      await fetchMailTemplateDelete(templateId)
      ElMessage.success(t('pages.config.mailTemplate.messages.deleteSuccess'))
      if (canQuery.value) await refreshTableData()
    })
  }

  function handleSelectionChange(selection: MailTemplate[]) {
    selectedRows.value = selection
  }

  async function handleBatchDelete() {
    if (selectedRows.value.length === 0) {
      ElMessage.warning(t('common.batchDeleteEmpty'))
      return
    }
    if (hasSelectedSystemTemplate.value) {
      ElMessage.warning(t('pages.config.mailTemplate.messages.systemTemplateDeleteForbidden'))
      return
    }
    await ElMessageBox.confirm(
      t('common.batchDeleteConfirm', { count: selectedRows.value.length }),
      t('common.batchDeleteTitle'),
      {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        type: 'warning'
      }
    )
    await withPageLoading(async () => {
      await fetchMailTemplateDeleteBatch(selectedRows.value.map((row) => row.id))
      ElMessage.success(t('common.batchDeleteSuccess'))
      freesiaTableRef.value?.elTableRef?.clearSelection()
      selectedRows.value = []
      if (canQuery.value) await refreshTableData()
    })
  }

  async function loadMetadata(showLoading = true) {
    const load = async () => {
      const value = await fetchMailTemplateMetadata()
      if (drafts.live()) metadata.value = value
    }

    if (showLoading) {
      await withPageLoading(load)
    } else {
      await load()
    }
  }

  onMounted(async () => {
    if (
      !canQuery.value &&
      !canAccess('system:mail-template:create') &&
      !canAccess('system:mail-template:update')
    )
      return
    await loadMetadata(false)
    if (!drafts.live()) return
    try {
      const pending = drafts.read('session', 'draft-editor')
      if (
        isRecord(pending) &&
        (pending.mode === 'create' || (pending.mode === 'copy' && canQuery.value)) &&
        typeof pending.id === 'string' &&
        canAccess('system:mail-template:create')
      ) {
        await openForm(pending.mode, pending.id, true)
        return
      }
      const form = drafts.read('session', 'form')
      if (
        isRecord(form) &&
        ['create', 'copy', 'edit'].includes(String(form.mode)) &&
        typeof form.id === 'string' &&
        canAccess(
          form.mode === 'edit' ? 'system:mail-template:update' : 'system:mail-template:create'
        )
      )
        await openForm(form.mode as DialogMode, form.id)
      else if (canQuery.value) await restoreEditorState()
    } catch (err) {
      reportLocal(err)
    }
  })
</script>

<style scoped lang="scss">
  .mail-template-form {
    max-width: 820px;
    margin: 0 auto;
  }

  .mail-template-dialog {
    :deep(.el-dialog__body) {
      padding-top: 12px;
    }

    :deep(.el-dialog__footer) {
      padding-top: 8px;
    }

    :deep(.el-form-item__label) {
      color: var(--el-text-color-regular);
    }
  }

  .mail-template-page {
    min-height: 0;
  }

  .mail-template-editor-view {
    flex: 1;
    min-height: 0;
    margin-top: 0;
  }

  /* 列表 ↔ 编辑器过渡动画 */
  .mail-editor-slide-left-enter-active,
  .mail-editor-slide-left-leave-active,
  .mail-editor-slide-right-enter-active,
  .mail-editor-slide-right-leave-active {
    transition: all 0.22s cubic-bezier(0.25, 0.1, 0.25, 1);
    will-change: transform, opacity;
  }

  .mail-editor-slide-left-enter-from {
    opacity: 0;
    transform: translate3d(24px, 0, 0);
  }

  .mail-editor-slide-left-leave-to {
    opacity: 0;
    transform: translate3d(-24px, 0, 0);
  }

  .mail-editor-slide-right-enter-from {
    opacity: 0;
    transform: translate3d(-24px, 0, 0);
  }

  .mail-editor-slide-right-leave-to {
    opacity: 0;
    transform: translate3d(24px, 0, 0);
  }

  @media (width <= 640px) {
    .mail-template-form {
      max-width: 100%;
    }

    .mail-template-dialog {
      :deep(.el-form-item) {
        display: flex;
        flex-direction: column;
        align-items: stretch;
        margin-bottom: 18px;
      }

      :deep(.el-form-item__label) {
        display: flex;
        justify-content: flex-start;
        width: 100% !important;
        height: auto !important;
        min-height: 0;
        padding-top: 0;
        padding-bottom: 8px;
        line-height: 1.4 !important;
        text-align: left;
        white-space: normal;
      }

      :deep(.el-form-item__content) {
        display: flex;
        width: 100%;
        min-width: 0;
        margin-left: 0 !important;
      }
    }
  }

  .mail-template-operation-buttons {
    :deep(> *:last-child) {
      margin-right: 0;
    }
  }
</style>
