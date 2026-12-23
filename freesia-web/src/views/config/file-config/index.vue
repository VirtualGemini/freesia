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

    <ElCard class="freesia-table-card" :style="{ 'margin-top': showSearchBar ? '12px' : '0' }">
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

    <ElDialog
      :close-on-press-escape="dialogMode === 'view'"
      :close-on-click-modal="dialogMode === 'view'"
      v-model="dialogVisible"
      :title="
        dialogMode === 'create'
          ? t('pages.config.fileConfig.form.titles.create')
          : dialogMode === 'view'
            ? t('pages.config.fileConfig.details')
            : t('pages.config.fileConfig.form.titles.edit')
      "
      :width="dialogWidth"
      align-center
      class="file-config-dialog"
      :before-close="(done) => !submitLoading && done()"
      @close="handleDialogClose"
      @closed="handleDialogClosed"
    >
      <ElForm
        ref="formRef"
        :model="formModel"
        :disabled="!canSave"
        :inert="submitLoading || undefined"
        :aria-busy="submitLoading"
        :rules="formRules"
        :label-width="formLabelWidth"
        label-position="right"
        class="file-config-form"
      >
        <ElRow :gutter="16">
          <ElCol :span="formHalfSpan">
            <ElFormItem :label="t('pages.config.fileConfig.form.fields.name')" prop="name">
              <ElInput
                v-model="formModel.name"
                maxlength="100"
                :placeholder="t('pages.config.fileConfig.form.placeholders.name')"
              />
            </ElFormItem>
          </ElCol>
          <ElCol :span="formHalfSpan">
            <ElFormItem prop="storage">
              <template #label>
                <LabelTooltip
                  :label="t('pages.config.fileConfig.form.fields.storage')"
                  :tooltip="storageFieldTooltip"
                />
              </template>
              <ElSelect
                v-model="formModel.storage"
                :disabled="dialogMode === 'edit'"
                :placeholder="t('pages.config.fileConfig.form.placeholders.storage')"
                @change="handleStorageChange"
              >
                <ElOption
                  v-for="option in allStorageOptions"
                  :disabled="!isSupportedStorage(option.value)"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </ElSelect>
              <p v-if="formModel.storage === STORAGE_TYPES.DB" class="mt-1 text-sm text-g-600">
                {{ t('pages.config.fileConfig.messages.databaseContent') }}
              </p>
            </ElFormItem>
          </ElCol>
        </ElRow>

        <ElFormItem :label="t('pages.config.fileConfig.form.fields.remark')">
          <ElInput
            v-model="formModel.remark"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('pages.config.fileConfig.form.placeholders.remark')"
          />
        </ElFormItem>

        <ElAlert
          v-if="
            dialogMode === 'edit' &&
            [STORAGE_TYPES.FTP, STORAGE_TYPES.SFTP, STORAGE_TYPES.S3].some(
              (type) => type === formModel.storage
            )
          "
          type="info"
          :closable="false"
          :title="t('pages.config.fileConfig.messages.keepCredentials')"
        />

        <template v-if="formModel.storage === STORAGE_TYPES.LOCAL">
          <ElRow :gutter="16">
            <ElCol :span="24">
              <ElFormItem prop="basePath">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.basePath')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.localBasePath')"
                  />
                </template>
                <ElInput
                  v-model="formModel.basePath"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.localBasePath')"
                />
              </ElFormItem>
            </ElCol>
          </ElRow>
        </template>

        <template v-else-if="formModel.storage === STORAGE_TYPES.FTP">
          <ElRow :gutter="20">
            <ElCol :span="24">
              <ElFormItem prop="host">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.host')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.ftpHost')"
                  />
                </template>
                <ElInput
                  v-model="formModel.host"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.hostExample')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem prop="port">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.port')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.ftpPort')"
                  />
                </template>
                <ElInputNumber v-model="formModel.port" class="w-full" :min="1" :max="65535" />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem prop="username">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.username')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.ftpUsername')"
                  />
                </template>
                <ElInput
                  v-model="formModel.username"
                  autocomplete="off"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.username')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem prop="password">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.password')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.ftpPassword')"
                  />
                </template>
                <ElInput
                  v-model="formModel.password"
                  type="password"
                  show-password
                  autocomplete="new-password"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.password')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem>
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.ftpMode')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.ftpMode')"
                  />
                </template>
                <ElSelect
                  v-model="formModel.ftpMode"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.ftpMode')"
                >
                  <ElOption
                    :label="t('pages.config.fileConfig.form.options.ftpMode.active')"
                    value="Active"
                  />
                  <ElOption
                    :label="t('pages.config.fileConfig.form.options.ftpMode.passive')"
                    value="Passive"
                  />
                </ElSelect>
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem prop="basePath">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.basePath')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.ftpBasePath')"
                  />
                </template>
                <ElInput
                  v-model="formModel.basePath"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.remoteBasePath')"
                />
              </ElFormItem>
            </ElCol>
          </ElRow>
        </template>

        <template v-else-if="formModel.storage === STORAGE_TYPES.SFTP">
          <ElRow :gutter="20">
            <ElCol :span="24">
              <ElFormItem prop="host">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.host')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.sftpHost')"
                  />
                </template>
                <ElInput
                  v-model="formModel.host"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.hostExample')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem prop="port">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.port')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.sftpPort')"
                  />
                </template>
                <ElInputNumber v-model="formModel.port" class="w-full" :min="1" :max="65535" />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem prop="hostKey">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.hostKey')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.hostKey')"
                  />
                </template>
                <ElInput
                  v-model="formModel.hostKey"
                  type="textarea"
                  :rows="2"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.hostKey')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem prop="username">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.username')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.sftpUsername')"
                  />
                </template>
                <ElInput
                  v-model="formModel.username"
                  autocomplete="off"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.username')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem prop="password">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.password')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.sftpPassword')"
                  />
                </template>
                <ElInput
                  v-model="formModel.password"
                  type="password"
                  show-password
                  autocomplete="new-password"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.password')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem prop="basePath">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.basePath')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.sftpBasePath')"
                  />
                </template>
                <ElInput
                  v-model="formModel.basePath"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.remoteBasePath')"
                />
              </ElFormItem>
            </ElCol>
          </ElRow>
        </template>

        <template v-else-if="formModel.storage === STORAGE_TYPES.S3">
          <ElRow :gutter="20">
            <ElCol :span="24">
              <ElFormItem prop="endpoint">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.endpoint')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.endpoint')"
                  />
                </template>
                <ElInput
                  v-model="formModel.endpoint"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.endpoint')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem prop="bucket">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.bucket')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.bucket')"
                  />
                </template>
                <ElInput
                  v-model="formModel.bucket"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.bucket')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem prop="accessKey">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.accessKey')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.accessKey')"
                  />
                </template>
                <ElInput
                  v-model="formModel.accessKey"
                  type="password"
                  show-password
                  autocomplete="new-password"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.accessKey')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem prop="accessSecret">
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.accessSecret')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.accessSecret')"
                  />
                </template>
                <ElInput
                  v-model="formModel.accessSecret"
                  type="password"
                  show-password
                  autocomplete="new-password"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.accessSecret')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem>
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.objectPrefix')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.objectPrefix')"
                  />
                </template>
                <ElInput
                  v-model="formModel.basePath"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.objectPrefix')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol v-if="dialogMode !== 'view'" :span="24">
              <ElFormItem>
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.sessionToken')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.sessionToken')"
                  />
                </template>
                <ElInput
                  v-model="formModel.sessionToken"
                  :disabled="formModel.clearSessionToken"
                  type="password"
                  show-password
                  autocomplete="new-password"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.sessionToken')"
                />
                <ElCheckbox
                  v-if="dialogMode === 'edit'"
                  v-model="formModel.clearSessionToken"
                  @change="formModel.sessionToken = ''"
                  >{{ t('pages.config.fileConfig.form.fields.clearSessionToken') }}</ElCheckbox
                >
              </ElFormItem>
            </ElCol>
            <ElCol :span="24">
              <ElFormItem>
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.region')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.region')"
                  />
                </template>
                <ElInput
                  v-model="formModel.region"
                  :placeholder="t('pages.config.fileConfig.form.placeholders.region')"
                />
              </ElFormItem>
            </ElCol>
            <ElCol :span="formHalfSpan">
              <ElFormItem>
                <template #label>
                  <LabelTooltip
                    :label="t('pages.config.fileConfig.form.fields.enablePathStyleAccess')"
                    :tooltip="t('pages.config.fileConfig.form.tooltips.enablePathStyleAccess')"
                  />
                </template>
                <ElSwitch v-model="formModel.enablePathStyleAccess" />
              </ElFormItem>
            </ElCol>
          </ElRow>
        </template>
      </ElForm>

      <template #footer>
        <ElButton :disabled="submitLoading" @click="handleDialogClose">{{
          t('common.cancel')
        }}</ElButton>
        <ElButton
          v-if="canSave"
          type="primary"
          :disabled="submitLoading"
          :aria-busy="submitLoading"
          @click="handleSubmit"
        >
          {{ t('table.form.submit') }}
        </ElButton>
      </template>
    </ElDialog>
  </div>
</template>

<script setup lang="ts">
  import { QuestionFilled } from '@element-plus/icons-vue'
  import {
    ElButton,
    ElMessage,
    ElMessageBox,
    ElSwitch,
    ElTag,
    type FormInstance,
    type FormRules
  } from 'element-plus'
  import { ElIcon, ElTooltip } from 'element-plus'
  import { logger } from '@/utils/sys/logger'
  import { useI18n } from 'vue-i18n'
  import { useWindowSize } from '@vueuse/core'
  import { useTable } from '@/hooks/core/useTable'
  import { formatDisplayTime, pickerInstant } from '@/utils/time'
  import { useAuth } from '@/hooks/core/useAuth'
  import { browserSessionId } from '@/utils/http/browser-session'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import {
    viewAction,
    editAction,
    deleteAction
  } from '@/components/core/forms/freesia-button-more/row-actions'
  import {
    type FileConfig,
    type FileConfigSaveCommand,
    fetchFileConfigCreate,
    fetchFileConfigDelete,
    fetchFileConfigDeleteBatch,
    fetchFileConfigGet,
    fetchFileConfigList,
    fetchFileConfigSetMaster,
    fetchFileConfigTest,
    fetchFileConfigUpdate,
    fetchFileConfigUpdateEnabled,
    fetchSupportedFileStorages
  } from '@/api/file'

  defineOptions({ name: 'FileConfig' })

  const STORAGE_TYPES = {
    DB: 1,
    LOCAL: 10,
    FTP: 11,
    SFTP: 12,
    S3: 20
  } as const

  type StorageType = (typeof STORAGE_TYPES)[keyof typeof STORAGE_TYPES]
  type DialogMode = 'create' | 'edit' | 'view'

  interface FileConfigFormModel {
    name: string
    storage: StorageType
    remark: string
    basePath: string
    host: string
    hostKey: string
    port: number
    username: string
    password: string
    ftpMode: string
    endpoint: string
    bucket: string
    accessKey: string
    accessSecret: string
    sessionToken: string
    clearSessionToken: boolean
    region: string
    enablePathStyleAccess: boolean
  }

  type FileConfigSearchForm = {
    name?: string
    storage?: number
    enabled?: number
    createTimeRange?: [string, string]
    updateTimeRange?: [string, string]
  }

  const { hasAuth } = useAuth()
  const { t } = useI18n()
  const { width } = useWindowSize()

  const isMobile = computed(() => width.value <= 640)
  const dialogWidth = computed(() =>
    isMobile.value ? 'calc(100vw - 24px)' : 'min(920px, calc(100vw - 24px))'
  )
  const formHalfSpan = computed(() => (isMobile.value ? 24 : 12))
  const formLabelWidth = computed(() => (isMobile.value ? '140px' : 'auto'))
  const supportedStorageTypes = ref<StorageType[]>([])

  const allStorageOptions = computed(() => [
    { label: t('pages.config.fileConfig.storage.db'), value: STORAGE_TYPES.DB },
    { label: t('pages.config.fileConfig.storage.local'), value: STORAGE_TYPES.LOCAL },
    { label: t('pages.config.fileConfig.storage.ftp'), value: STORAGE_TYPES.FTP },
    { label: t('pages.config.fileConfig.storage.sftp'), value: STORAGE_TYPES.SFTP },
    { label: t('pages.config.fileConfig.storage.s3'), value: STORAGE_TYPES.S3 }
  ])

  const unsupportedStorageLabels = computed(() =>
    allStorageOptions.value
      .filter((item) => !supportedStorageTypes.value.includes(item.value))
      .map((item) => item.label)
  )

  const storageFieldTooltip = computed(() =>
    unsupportedStorageLabels.value.length > 0
      ? t('pages.config.fileConfig.messages.unsupportedStorageDescription', {
          storages: unsupportedStorageLabels.value.join(' / ')
        })
      : t('pages.config.fileConfig.form.tooltips.storage')
  )

  const searchForm = ref<FileConfigSearchForm>({
    name: undefined,
    storage: undefined,
    enabled: undefined,
    createTimeRange: undefined,
    updateTimeRange: undefined
  })
  const showSearchBar = ref(false)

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

  const dialogVisible = ref(false)
  const dialogMode = ref<DialogMode>('create')
  const submitLoading = ref(false)
  const currentEditId = ref('')
  const freesiaTableRef = ref()
  const selectedRows = ref<FileConfig[]>([])
  const formRef = ref<FormInstance>()
  const formModel = reactive(createDefaultForm())

  const canAccess = hasAuth
  const canQuery = computed(() => hasAuth('system:file-config:query'))
  const active = ref(false)
  const owner = computed(() => (active.value ? browserSessionId.value : ''))
  let viewVersion = 0
  let dialogVersion = 0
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

  const LabelTooltip = defineComponent({
    props: {
      label: {
        type: String,
        required: true
      },
      tooltip: {
        type: String,
        required: true
      }
    },
    setup(props) {
      return () =>
        h('span', { class: 'flex items-center' }, [
          h('span', props.label),
          h(
            ElTooltip,
            {
              content: props.tooltip,
              placement: 'top'
            },
            () =>
              h(ElIcon, { class: 'ml-0.5 cursor-help text-[var(--el-text-color-secondary)]' }, () =>
                h(QuestionFilled)
              )
          )
        ])
    }
  })

  const formRules = reactive<FormRules<FileConfigFormModel>>({
    name: [
      { required: true, message: t('pages.config.fileConfig.messages.enterName'), trigger: 'blur' }
    ],
    storage: [
      {
        required: true,
        message: t('pages.config.fileConfig.messages.selectStorage'),
        trigger: 'change'
      }
    ],
    basePath: [
      {
        required: true,
        message: t('pages.config.fileConfig.messages.enterBasePath'),
        trigger: 'blur'
      }
    ],
    host: [
      { required: true, message: t('pages.config.fileConfig.messages.enterHost'), trigger: 'blur' }
    ],
    port: [
      { required: true, message: t('pages.config.fileConfig.messages.enterPort'), trigger: 'blur' }
    ],
    endpoint: [
      {
        required: true,
        message: t('pages.config.fileConfig.messages.enterEndpoint'),
        trigger: 'blur'
      }
    ],
    bucket: [
      {
        required: true,
        message: t('pages.config.fileConfig.messages.enterBucket'),
        trigger: 'blur'
      }
    ]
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
          formatter: (row: FileConfig) => row.remark || '-'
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

  function createDefaultForm(storage: StorageType = STORAGE_TYPES.LOCAL): FileConfigFormModel {
    return {
      name: '',
      storage,
      remark: '',
      basePath:
        storage === STORAGE_TYPES.LOCAL
          ? 'uploads'
          : storage === STORAGE_TYPES.FTP || storage === STORAGE_TYPES.SFTP
            ? '/uploads'
            : '',
      host: '',
      hostKey: '',
      port: storage === STORAGE_TYPES.SFTP ? 22 : 21,
      username: '',
      password: '',
      ftpMode: 'Passive',
      endpoint: '',
      bucket: '',
      accessKey: '',
      accessSecret: '',
      sessionToken: '',
      clearSessionToken: false,
      region: '',
      enablePathStyleAccess: false
    }
  }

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
        ...viewAction,
        label: 'pages.config.fileConfig.actions.detail',
        onSelect: () => openDetail(row, 'view')
      },
      {
        ...editAction,
        label: 'pages.config.fileConfig.actions.edit',
        auth: 'system:file-config:update',
        onSelect: () => openDetail(row, 'edit')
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

  function fillForm(config?: FileConfig) {
    Object.assign(formModel, createDefaultForm())

    if (!config) {
      return
    }

    Object.assign(formModel, {
      name: config.name || '',
      storage: (config.storage || STORAGE_TYPES.LOCAL) as StorageType,
      remark: config.remark || ''
    })

    // Only non-secret fields from the detail response may enter the form. The write-only
    // inputs were cleared above; never copy a credential or an entire legacy JSON value.
    const settings = config.config
    formModel.basePath = settings.basePath || ''
    if (config.storage === STORAGE_TYPES.FTP || config.storage === STORAGE_TYPES.SFTP) {
      formModel.host = settings.host || ''
      formModel.hostKey = settings.hostKey || ''
      formModel.port = settings.port ?? (config.storage === STORAGE_TYPES.FTP ? 21 : 22)
      formModel.ftpMode = settings.mode || 'Passive'
    } else if (config.storage === STORAGE_TYPES.S3) {
      formModel.endpoint = settings.endpoint || ''
      formModel.bucket = settings.bucket || ''
      formModel.region = settings.region || ''
      formModel.enablePathStyleAccess = settings.enablePathStyleAccess === true
    }
  }

  function openCreateDialog() {
    dialogVersion++
    dialogMode.value = 'create'
    currentEditId.value = ''
    fillForm()
    dialogVisible.value = true
  }

  async function openDetail(row: FileConfig, mode: 'view' | 'edit') {
    const configId = resolveConfigId(row)
    if (!configId) return

    const version = ++dialogVersion
    const detail = await fetchFileConfigGet(configId)
    if (version !== dialogVersion) return
    if (detail.id !== configId || detail.storage !== row.storage) {
      ElMessage.error(t('pages.config.fileConfig.messages.changed'))
      return
    }
    if (!isSupportedStorage(detail.storage)) {
      logger.error('storageUnsupported', detail.storage)
      ElMessage.error(t('pages.config.fileConfig.messages.unavailableDetail'))
      return
    }
    dialogMode.value = mode
    currentEditId.value = configId
    fillForm(detail)
    dialogVisible.value = true
  }

  function handleDialogClose() {
    dialogVersion++
    dialogVisible.value = false
    submitLoading.value = false
  }

  // 关闭动画结束后再重置表单，避免关闭过程中清空内容导致闪烁（取消已输入内容的新增表单同理）。
  function handleDialogClosed() {
    if (dialogVisible.value) return
    formRef.value?.resetFields()
    fillForm()
  }

  function handleStorageChange(storage: StorageType) {
    const nextForm = createDefaultForm(storage)
    const preserved = {
      name: formModel.name,
      remark: formModel.remark,
      storage
    }
    Object.assign(formModel, nextForm, preserved)
  }

  function validateStorageConfig() {
    if (!isSupportedStorage(formModel.storage)) {
      ElMessage.error(t('pages.config.fileConfig.messages.unavailableDetail'))
      return false
    }
    if (formModel.storage === STORAGE_TYPES.DB) {
      return true
    }

    if (formModel.storage === STORAGE_TYPES.LOCAL) {
      if (!formModel.basePath.trim()) {
        ElMessage.error(t('pages.config.fileConfig.messages.enterBasePath'))
        return false
      }
      return true
    }

    if (formModel.storage === STORAGE_TYPES.FTP || formModel.storage === STORAGE_TYPES.SFTP) {
      if (!formModel.host.trim()) {
        ElMessage.error(t('pages.config.fileConfig.messages.enterHost'))
        return false
      }
      if (!formModel.port || formModel.port < 1 || formModel.port > 65535) {
        ElMessage.error(t('pages.config.fileConfig.messages.enterValidPort'))
        return false
      }
      if (formModel.storage === STORAGE_TYPES.SFTP && !formModel.hostKey.trim()) {
        ElMessage.error(t('pages.config.fileConfig.messages.enterHostKey'))
        return false
      }
      const replacing = dialogMode.value === 'create' || formModel.username || formModel.password
      if (replacing && (!formModel.username.trim() || !formModel.password)) {
        ElMessage.error(t('pages.config.fileConfig.messages.completeUsernameAndPassword'))
        return false
      }
      if (!formModel.basePath.trim()) {
        ElMessage.error(t('pages.config.fileConfig.messages.enterBasePath'))
        return false
      }
      if (formModel.storage === STORAGE_TYPES.FTP && !formModel.ftpMode.trim()) {
        ElMessage.error(t('pages.config.fileConfig.messages.selectTransferMode'))
        return false
      }
      return true
    }

    if (formModel.storage === STORAGE_TYPES.S3) {
      if (!formModel.endpoint.trim() || !formModel.bucket.trim()) {
        ElMessage.error(t('pages.config.fileConfig.messages.completeEndpointAndBucket'))
        return false
      }
      const replacing =
        dialogMode.value === 'create' || formModel.accessKey || formModel.accessSecret
      if (replacing && (!formModel.accessKey.trim() || !formModel.accessSecret)) {
        ElMessage.error(t('pages.config.fileConfig.messages.completeAccessKeyAndSecret'))
        return false
      }
      return true
    }

    return false
  }

  function buildPayload(): FileConfigSaveCommand {
    const payload: FileConfigSaveCommand = {
      name: formModel.name.trim(),
      storage: formModel.storage,
      remark: formModel.remark.trim(),
      config: '{}'
    }

    if (formModel.storage === STORAGE_TYPES.DB) {
      return payload
    }

    if (formModel.storage === STORAGE_TYPES.LOCAL) {
      payload.config = JSON.stringify({
        basePath: formModel.basePath.trim()
      })
      return payload
    }

    if (formModel.storage === STORAGE_TYPES.FTP || formModel.storage === STORAGE_TYPES.SFTP) {
      payload.config = JSON.stringify({
        host: formModel.host.trim(),
        hostKey: formModel.storage === STORAGE_TYPES.SFTP ? formModel.hostKey.trim() : undefined,
        port: formModel.port,
        username: formModel.username.trim() || undefined,
        password: formModel.password || undefined,
        mode: formModel.storage === STORAGE_TYPES.FTP ? formModel.ftpMode : undefined,
        basePath: formModel.basePath.trim()
      })
    } else if (formModel.storage === STORAGE_TYPES.S3) {
      payload.config = JSON.stringify({
        endpoint: formModel.endpoint.trim(),
        bucket: formModel.bucket.trim(),
        accessKey: formModel.accessKey.trim() || undefined,
        accessSecret: formModel.accessSecret || undefined,
        basePath: formModel.basePath.trim(),
        sessionToken: formModel.sessionToken || undefined,
        clearSessionToken: formModel.clearSessionToken || undefined,
        region: formModel.region.trim() || undefined,
        enablePathStyleAccess: formModel.enablePathStyleAccess
      })
    }
    return payload
  }

  async function handleSubmit() {
    if (!formRef.value || submitLoading.value || !canSave.value) return
    const version = dialogVersion

    try {
      await formRef.value.validate()
    } catch {
      return
    }

    if (
      version !== dialogVersion ||
      !canSave.value ||
      submitLoading.value ||
      !validateStorageConfig()
    )
      return

    submitLoading.value = true
    try {
      const payload = buildPayload()
      const creating = dialogMode.value === 'create'
      if (creating) await fetchFileConfigCreate(payload)
      else await fetchFileConfigUpdate({ ...payload, id: currentEditId.value })
      if (version !== dialogVersion) return
      ElMessage.success(
        creating
          ? t('pages.config.fileConfig.messages.createSuccess')
          : t('pages.config.fileConfig.messages.updateSuccess')
      )
      handleDialogClose()
      if (canQuery.value) await (creating ? refreshCreate() : refreshData())
    } catch {
      // Keep the current form and edits intact; the request wrapper displays the error.
    } finally {
      if (version === dialogVersion) submitLoading.value = false
    }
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

  const canSave = computed(() =>
    dialogMode.value === 'create'
      ? canCreate.value
      : dialogMode.value === 'edit' && canQuery.value && canAccess('system:file-config:update')
  )
  const canCreate = computed(() => hasAuth('system:file-config:create'))
  watch(
    [owner, canQuery, canCreate],
    () => {
      viewVersion++
      cancelRequest()
      clearData()
      selectedRows.value = []
      handleDialogClose()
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
      await ElMessageBox.confirm(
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
    await ElMessageBox.confirm(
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
    await ElMessageBox.confirm(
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
    await ElMessageBox.confirm(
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

<style scoped lang="scss">
  .file-config-form {
    max-width: 820px;
    margin: 0 auto;
  }

  .file-config-dialog {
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

  @media (width <= 640px) {
    .file-config-form {
      max-width: 100%;
    }

    .file-config-dialog {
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

      :deep(.el-form-item__label-wrap) {
        display: block;
        width: 100% !important;
        margin: 0;
      }

      :deep(.el-form-item__label > .flex) {
        display: inline-flex;
        flex-wrap: wrap;
        gap: 4px;
        align-items: center;
      }

      :deep(.el-form-item__content) {
        display: flex;
        width: 100%;
        min-width: 0;
        margin-left: 0 !important;
      }
    }
  }
</style>
