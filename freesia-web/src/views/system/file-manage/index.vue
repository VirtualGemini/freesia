<template>
  <div class="freesia-full-height">
    <FreesiaSearchBar
      v-if="canQuery"
      v-show="showSearchBar"
      v-model="searchForm"
      :items="searchItems"
      @search="handleSearch"
      @reset="handleReset"
    >
      <template #sizeRange="{ modelValue }">
        <div class="el-date-editor el-range-editor el-input__wrapper file-size-range">
          <input
            v-model="modelValue.sizeMin"
            class="el-range-input"
            inputmode="decimal"
            :placeholder="t('pages.system.fileManage.search.placeholders.startSize')"
          />
          <ElSelect v-model="modelValue.sizeMinUnit" class="file-size-inline-select">
            <ElOption
              v-for="option in fileSizeUnitOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </ElSelect>
          <span class="el-range-separator">
            {{ t('pages.system.fileManage.search.rangeSeparator') }}
          </span>
          <input
            v-model="modelValue.sizeMax"
            class="el-range-input"
            inputmode="decimal"
            :placeholder="t('pages.system.fileManage.search.placeholders.endSize')"
          />
          <ElSelect v-model="modelValue.sizeMaxUnit" class="file-size-inline-select">
            <ElOption
              v-for="option in fileSizeUnitOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </ElSelect>
        </div>
      </template>
    </FreesiaSearchBar>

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
            <ElButton v-if="canAccess('system:file:upload')" @click="openUploadDialog" v-ripple>
              {{ t('pages.system.fileManage.actions.uploadFile') }}
            </ElButton>
            <ElButton
              v-if="canQuery && canAccess('system:file:delete')"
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
      v-model="detailVisible"
      :title="t('pages.system.fileManage.detail')"
      width="min(540px, calc(100vw - 24px))"
      @close="closeDetail"
      @closed="releaseDetail"
    >
      <template v-if="detail">
        <ElDescriptions :column="1" border class="file-detail">
          <ElDescriptionsItem :label="t('pages.system.fileManage.columns.name')">{{
            detail.name
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('pages.system.fileManage.columns.type')">{{
            detail.type
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('pages.system.fileManage.columns.size')">{{
            formatFileSize(detail.size)
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('pages.system.fileManage.columns.createTime')">{{
            formatDisplayTime(detail.uploadTime)
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('pages.system.fileManage.visibility')">{{
            t(
              `pages.system.fileManage.${detail.state === 'READY' ? detail.visibility : detail.state}`
            )
          }}</ElDescriptionsItem>
          <ElDescriptionsItem
            v-if="detail.visibility === 'public' && detail.state === 'READY'"
            :label="t('pages.system.fileManage.columns.url')"
            ><a :href="detail.url" target="_blank" rel="noopener noreferrer">{{
              detail.url
            }}</a></ElDescriptionsItem
          >
        </ElDescriptions>
        <img v-if="preview" :src="preview" class="mt-4 max-h-60 max-w-full" :alt="detail.name" />
      </template>
      <template #footer>
        <ElSpace v-if="detail?.state === 'READY'" wrap>
          <ElButton v-if="canAccess('system:file:download')" @click="handleDownload(detail)">{{
            t('pages.system.fileManage.actions.download')
          }}</ElButton>
          <ElButton
            v-if="canAccess('system:file:publish')"
            type="primary"
            :disabled="publishing"
            :aria-busy="publishing"
            @click="toggleVisibility(detail)"
            >{{
              t(
                `pages.system.fileManage.${detail.visibility === 'private' ? 'publish' : 'unpublish'}`
              )
            }}</ElButton
          >
        </ElSpace>
      </template>
    </ElDialog>

    <ElDialog
      :close-on-press-escape="false"
      :close-on-click-modal="false"
      v-model="uploadDialogVisible"
      :title="t('pages.system.fileManage.dialog.title')"
      width="min(520px, calc(100vw - 24px))"
      align-center
      :before-close="(done) => !uploadLoading && done()"
      @close="handleUploadDialogClose"
      @closed="resetUploadForm"
    >
      <ElCheckbox v-if="allowDirect" v-model="direct" :disabled="uploadLoading || !!pending">
        {{ t('pages.system.fileManage.direct') }}
      </ElCheckbox>
      <ElUpload
        ref="uploadRef"
        drag
        action="#"
        :auto-upload="false"
        :on-change="handleFileChange"
        :on-exceed="replaceUploadFile"
        :on-remove="clearSelection"
        :disabled="uploadLoading"
        :limit="1"
      >
        <ElIcon class="el-icon--upload"><Upload /></ElIcon>
        <div class="el-upload__text">
          {{ t('pages.system.fileManage.dialog.dragHint') }}
          <em>{{ t('pages.system.fileManage.dialog.clickUpload') }}</em>
        </div>
      </ElUpload>

      <template #footer>
        <ElButton :disabled="uploadLoading" @click="handleUploadDialogClose">{{
          t('common.cancel')
        }}</ElButton>
        <ElButton
          type="primary"
          :disabled="uploadLoading"
          :aria-busy="uploadLoading"
          @click="handleUploadSubmit"
          >{{
            t(
              pending && !uploadLoading
                ? 'pages.system.fileManage.retryComplete'
                : 'pages.system.fileManage.actions.upload'
            )
          }}</ElButton
        >
      </template>
    </ElDialog>
  </div>
</template>

<script setup lang="ts">
  import { confirmAction } from '@/utils/ui/confirm'
  import { ElButton, ElMessage, ElTag, ElUpload, ElIcon } from 'element-plus'
  import { Upload } from '@element-plus/icons-vue'
  import { useMediaQuery } from '@vueuse/core'
  import { useI18n } from 'vue-i18n'
  import { useTable } from '@/hooks/core/useTable'
  import { mittBus } from '@/utils/sys'
  import { useSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useAuth } from '@/hooks/core/useAuth'
  import { HttpError } from '@/utils/http/error'
  import { logger } from '@/utils/sys/logger'
  import { browserSessionId } from '@/utils/http/browser-session'
  import FreesiaButtonMore, {
    type ButtonMoreItem
  } from '@/components/core/forms/freesia-button-more/index.vue'
  import { viewAction, deleteAction } from '@/components/core/forms/freesia-button-more/row-actions'
  import {
    type FileRecord,
    fetchFileList,
    fetchFileDeleteById,
    fetchFileDeleteBatch,
    fetchFileUpload,
    directUploadAvailable,
    requestDirectUpload,
    completeDirectUpload,
    requestSignedDownload,
    fetchFileGet,
    changeVisibility,
    fetchFileDownload,
    fetchFileTypes
  } from '@/api/file'

  import { downloadFile, triggerAnchorDownload } from './download'
  import { formatDisplayTime, pickerInstant } from '@/utils/time'

  defineOptions({ name: 'FileManage' })

  const isMobile = useMediaQuery('(max-width: 640px)')
  const detailVisible = ref(false)
  const detail = ref<FileRecord>()
  const preview = ref('')
  const publishing = ref(false)
  let generation = 0
  function closeDetail() {
    generation++
    detailVisible.value = false
  }
  function releaseDetail() {
    if (detailVisible.value) return
    if (preview.value) URL.revokeObjectURL(preview.value)
    preview.value = ''
    detail.value = undefined
  }
  async function openDetail(id: string) {
    const current = ++generation
    const row = await fetchFileGet(id)
    if (generation !== current) return
    releaseDetail()
    detail.value = row
    detailVisible.value = true
    if (
      row.state === 'READY' &&
      canAccess('system:file:download') &&
      ['image/png', 'image/jpeg', 'image/gif'].includes(row.type)
    ) {
      const result = await fetchFileDownload(id, true).catch(() => undefined)
      if (result && generation === current) preview.value = URL.createObjectURL(result.blob)
    }
  }
  async function toggleVisibility(row: FileRecord) {
    if (publishing.value) return
    const next = row.visibility === 'private' ? 'public' : 'private'
    publishing.value = true
    try {
      const version = viewVersion
      await changeVisibility(row.id, next)
      if (version !== viewVersion) return
      if (detail.value?.id === row.id) detail.value.visibility = next
      void refreshData()
    } finally {
      publishing.value = false
    }
  }
  function notifyDeleted(id: string) {
    mittBus.emit('fileDeleted', id)
  }
  const { hasAuth } = useAuth()
  const { t } = useI18n()

  type FileSizeUnit = 'B' | 'KB' | 'MB' | 'GB'

  interface FileSearchForm {
    name?: string
    type?: string
    sizeMin?: string
    sizeMinUnit: FileSizeUnit
    sizeMax?: string
    sizeMaxUnit: FileSizeUnit
    uploadTimeRange?: [string, string]
  }

  const fileTypeOptions = ref<string[]>([])
  const fileSizeUnitOptions = computed<{ label: string; value: FileSizeUnit }[]>(() => [
    { label: t('pages.system.fileManage.search.units.B'), value: 'B' },
    { label: t('pages.system.fileManage.search.units.KB'), value: 'KB' },
    { label: t('pages.system.fileManage.search.units.MB'), value: 'MB' },
    { label: t('pages.system.fileManage.search.units.GB'), value: 'GB' }
  ])

  const createDefaultSearchForm = (): FileSearchForm => ({
    name: undefined,
    type: undefined,
    sizeMin: undefined,
    sizeMinUnit: 'KB',
    sizeMax: undefined,
    sizeMaxUnit: 'MB',
    uploadTimeRange: undefined
  })

  const searchForm = ref<FileSearchForm>(createDefaultSearchForm())
  const showSearchBar = useSearchBarVisibility()
  const freesiaTableRef = ref()
  const selectedRows = ref<FileRecord[]>([])

  const searchItems = computed(() => [
    {
      label: 'pages.system.fileManage.search.name',
      key: 'name',
      type: 'input',
      props: {
        clearable: true
      }
    },
    {
      label: 'pages.system.fileManage.search.type',
      key: 'type',
      type: 'select',
      props: {
        clearable: true,
        filterable: true,
        options: fileTypeOptions.value.map((type) => ({ label: type, value: type })),
        placeholder: 'pages.system.fileManage.search.placeholders.type',
        popperClass: 'file-type-select-dropdown'
      }
    },
    {
      label: 'pages.system.fileManage.search.sizeRange',
      key: 'sizeRange'
    },
    {
      label: 'pages.system.fileManage.search.uploadTimeRange',
      key: 'uploadTimeRange',
      type: 'datetimerange',
      props: {
        style: { width: '100%' },
        clearable: true,
        valueFormat: 'x',
        startPlaceholder: 'pages.system.fileManage.search.placeholders.startTime',
        endPlaceholder: 'pages.system.fileManage.search.placeholders.endTime',
        rangeSeparator: 'pages.system.fileManage.search.rangeSeparator'
      }
    }
  ])

  const canAccess = hasAuth
  const canQuery = computed(() => hasAuth('system:file:query'))
  const active = ref(false)
  const owner = computed(() => (active.value ? browserSessionId.value : ''))
  let viewVersion = 0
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

  const canBatch = computed(() => canAccess('system:file:delete'))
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
      apiFn: fetchFileList,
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
          label: 'pages.system.fileManage.columns.name',
          minWidth: 240,
          showOverflowTooltip: true
        },
        {
          prop: 'type',
          label: 'pages.system.fileManage.columns.type',
          minWidth: 180,
          formatter: (row: FileRecord) =>
            row.type?.trim()
              ? h(ElTag, { type: getContentTypeTagType(row.type), size: 'small' }, () => row.type)
              : ''
        },
        {
          prop: 'size',
          label: 'pages.system.fileManage.columns.size',
          minWidth: 112,
          sortable: true,
          formatter: (row: FileRecord) => formatFileSize(row.size)
        },
        {
          prop: 'visibility',
          label: 'pages.system.fileManage.visibility',
          minWidth: 130,
          formatter: (row: FileRecord) =>
            h(ElTag, { type: row.visibility === 'public' ? 'warning' : 'info' }, () =>
              t(`pages.system.fileManage.${row.state === 'READY' ? row.visibility : row.state}`)
            )
        },
        {
          prop: 'uploadTime',
          label: 'pages.system.fileManage.columns.createTime',
          minWidth: 210,
          sortable: true,
          formatter: (row: FileRecord) => formatDisplayTime(row.uploadTime)
        },
        {
          prop: 'operation',
          label: 'pages.system.fileManage.columns.operation',
          width: 120,
          get fixed() {
            return isMobile.value ? false : ('right' as const)
          },
          formatter: (row: FileRecord) => h(FreesiaButtonMore, { list: buildActionList(row) })
        }
      ]
    }
  })
  watch(canBatch, () => {
    selectedRows.value = []
    resetColumns?.()
  })

  function getContentTypeTagType(contentType?: string) {
    if (!contentType) return 'info'
    if (contentType.startsWith('image/')) return 'success'
    if (contentType.startsWith('video/')) return 'warning'
    if (contentType.startsWith('audio/')) return 'primary'
    if (contentType.includes('pdf')) return 'danger'
    return 'info'
  }

  function formatFileSize(size?: number) {
    if (size == null) return ''
    if (size < 1024) return `${size} B`
    if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
    if (size < 1024 * 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
    return `${(size / 1024 / 1024 / 1024).toFixed(1)} GB`
  }

  function buildActionList(row: FileRecord): ButtonMoreItem[] {
    const items: ButtonMoreItem[] = [
      { ...viewAction, label: 'pages.system.fileManage.detail', onSelect: () => openDetail(row.id) }
    ]
    if (row.state === 'READY') {
      items.push({
        key: 'download',
        label: 'pages.system.fileManage.actions.downloadFile',
        icon: 'ri:download-line',
        auth: 'system:file:download',
        onSelect: () => handleDownload(row)
      })
    }
    items.push({
      ...deleteAction,
      label: 'pages.system.fileManage.actions.deleteFile',
      auth: 'system:file:delete',
      onSelect: () => handleDelete(row)
    })
    return items
  }

  async function handleDownload(row: FileRecord) {
    try {
      const version = viewVersion
      if (row.storage === 20) {
        const { url } = await requestSignedDownload(row.id)
        if (version === viewVersion) triggerAnchorDownload(url, row.name)
        return
      }
      const { blob } = await fetchFileDownload(row.id)
      if (version === viewVersion) downloadFile(blob, row.name)
    } catch {
      // The authenticated request already reported the localized download error.
    }
  }

  function parseFileSizeValue(value: string | undefined) {
    if (value === undefined || value === null || value.trim() === '') return undefined
    const parsedValue = Number(value)
    if (!Number.isFinite(parsedValue) || parsedValue < 0) {
      return null
    }
    return parsedValue
  }

  function convertSizeToBytes(value: number | undefined, unit: FileSizeUnit) {
    if (value === undefined || value === null) return undefined
    const multipliers: Record<FileSizeUnit, number> = {
      B: 1,
      KB: 1024,
      MB: 1024 * 1024,
      GB: 1024 * 1024 * 1024
    }
    return Math.floor(value * multipliers[unit])
  }

  async function handleDelete(row: FileRecord) {
    const version = viewVersion
    await confirmAction(
      t('pages.system.fileManage.messages.confirmDelete', { name: row.name }),
      t('pages.system.fileManage.messages.deleteTitle'),
      {
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
        type: 'warning'
      }
    )
    if (version !== viewVersion) return
    try {
      await fetchFileDeleteById(row.id)
    } catch {
      // An external delete may have failed after the object was made unreadable.
      if (version === viewVersion) void refreshData()
      return
    }
    notifyDeleted(row.id)
    if (version !== viewVersion) return
    void loadFileTypes()
    ElMessage.success(t('pages.system.fileManage.messages.deleteSuccess'))
    void refreshRemove()
  }

  function handleSelectionChange(selection: FileRecord[]) {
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
    const results = await fetchFileDeleteBatch(rows.map((row) => row.id))
    for (const result of results) if (result.deleted) notifyDeleted(result.id)
    if (version !== viewVersion) return
    const failed = results.filter((result) => !result.deleted)
    if (failed.length) {
      const reasons: Record<number, string> = {
        403: 'deleteDenied',
        404: 'missing',
        13002: 'missing',
        13007: 'incompleteDeletion',
        13009: 'busy'
      }
      const names = failed
        .map(({ id, code }) => {
          logger.error('batchFileFailed', code)
          const row = rows.find((item) => item.id === id)
          const reason = t(`pages.system.fileManage.messages.${reasons[code] ?? 'deleteUnknown'}`)
          if (!row) return reason
          const sameName = rows.some((item) => item.id !== row.id && item.name === row.name)
          const name = sameName ? `${row.name} (${formatDisplayTime(row.uploadTime)})` : row.name
          return t('pages.system.fileManage.messages.deleteReason', { name, reason })
        })
        .join(' ')
      ElMessage.warning(t('pages.system.fileManage.failedBatch', { names }))
    } else ElMessage.success(t('common.batchDeleteSuccess'))
    void loadFileTypes()
    freesiaTableRef.value?.elTableRef?.clearSelection()
    selectedRows.value = []
    void refreshRemove()
  }

  function handleSearch(params: Record<string, any>) {
    const searchParams = params as FileSearchForm
    const sizeMinValue = parseFileSizeValue(searchParams.sizeMin)
    const sizeMaxValue = parseFileSizeValue(searchParams.sizeMax)

    if (sizeMinValue === null || sizeMaxValue === null) {
      ElMessage.warning(t('pages.system.fileManage.messages.invalidSizeValue'))
      return
    }

    const sizeMinBytes = convertSizeToBytes(sizeMinValue, searchParams.sizeMinUnit)
    const sizeMaxBytes = convertSizeToBytes(sizeMaxValue, searchParams.sizeMaxUnit)

    if (sizeMinBytes !== undefined && sizeMaxBytes !== undefined && sizeMinBytes > sizeMaxBytes) {
      ElMessage.warning(t('pages.system.fileManage.messages.invalidSizeRange'))
      return
    }

    replaceSearchParams({
      page: 1,
      name: searchParams.name,
      type: searchParams.type,
      sizeMinBytes,
      sizeMaxBytes,
      uploadTimeStart: pickerInstant(searchParams.uploadTimeRange?.[0]),
      uploadTimeEnd: pickerInstant(searchParams.uploadTimeRange?.[1])
    })
    getData(undefined, { operationLogQuery: true })
  }

  function handleReset() {
    searchForm.value = createDefaultSearchForm()
    void resetSearchParams()
  }

  // Upload dialog
  const uploadDialogVisible = ref(false)
  const uploadLoading = ref(false)
  const uploadRef = ref<InstanceType<typeof ElUpload>>()
  const currentFile = ref<File | null>(null)

  const direct = ref(false)
  const allowDirect = ref(false)
  const pending = ref<string>()
  let uploadVersion = 0
  let transfer: AbortController | undefined

  async function openUploadDialog() {
    resetUploadForm()
    const version = ++uploadVersion
    uploadDialogVisible.value = true
    const available = await directUploadAvailable().catch(() => false)
    if (version === uploadVersion) allowDirect.value = available
  }

  function clearSelection() {
    currentFile.value = null
    pending.value = undefined
  }

  function handleUploadDialogClose() {
    uploadVersion++
    transfer?.abort()
    transfer = undefined
    uploadLoading.value = false
    uploadDialogVisible.value = false
  }

  function resetUploadForm() {
    if (uploadDialogVisible.value) return
    direct.value = allowDirect.value = false
    clearSelection()
    uploadRef.value?.clearFiles()
  }

  function handleFileChange(uploadFile: import('element-plus').UploadFile) {
    clearSelection()
    currentFile.value = uploadFile.raw ?? null
  }

  function replaceUploadFile(files: File[]) {
    if (uploadLoading.value || files.length !== 1) return
    uploadRef.value?.clearFiles()
    uploadRef.value?.handleStart(files[0] as import('element-plus').UploadRawFile)
  }

  function hasFileId(record: FileRecord | null) {
    return typeof record?.id === 'string' && record.id.trim().length > 0
  }

  async function sendDirect(file: File, version: number) {
    // PUT expiry does not invalidate a completed registration whose response was lost.
    // Only the server can tell whether this ticket still needs a new upload.
    if (!pending.value) {
      logger.debug('uploadPrepare')
      const ticket = await requestDirectUpload(file)
      if (version !== uploadVersion) return false
      logger.debug('uploadSend')
      transfer = new AbortController()
      // Never attach Freesia cookies or Authorization to the storage service or follow redirects.
      const result = await fetch(ticket.url, {
        method: 'PUT',
        body: file,
        credentials: 'omit',
        redirect: 'error',
        referrerPolicy: 'no-referrer',
        headers: { 'If-None-Match': '*' },
        signal: transfer.signal
      }).catch(() => undefined)
      if (version !== uploadVersion) return false
      if (!result?.ok) {
        logger.error(
          Date.parse(ticket.expiresAt) <= Date.now() ? 'uploadExpired' : 'uploadSendFailed',
          result?.status
        )
        ElMessage.error(t('pages.system.fileManage.messages.uploadFailed'))
        return false
      }
      pending.value = ticket.id
    }
    logger.debug('uploadFinish')
    const record = await completeDirectUpload(pending.value)
    if (version !== uploadVersion) return false
    if (!hasFileId(record)) {
      reportCompletionFailure()
      return false
    }
    return true
  }

  function reportCompletionFailure(failure?: HttpError) {
    const status = failure?.httpStatus ?? 0
    // Only a confirmed rejection invalidates the ticket. A timeout, an unreadable reply or a
    // temporary storage outage can still be resolved by completing the same upload again.
    const rejected =
      failure &&
      !failure.abnormal &&
      ((status >= 400 && status < 500 && status !== 408) || [13004, 13007].includes(failure.code))
    if (!rejected) {
      logger.error('uploadFinishFailed', failure?.toLogData())
      ElMessage.error(t('pages.system.fileManage.messages.retryUpload'))
      return
    }
    pending.value = undefined
    const details = failure.toLogData()
    if (failure.code === 13016) logger.error('uploadExpired', details)
    else if (failure.code === 13017) logger.error('uploadIncomplete', details)
    else logger.error('uploadFinishRejected', details)
    if (status === 403) ElMessage.error(t('httpMsg.forbidden'))
    else if ([401, 413, 429].includes(status)) ElMessage.error(failure.message)
    else ElMessage.error(t('pages.system.fileManage.messages.uploadFailed'))
  }

  async function handleUploadSubmit() {
    if (uploadLoading.value) return
    const file = currentFile.value
    if (!file) {
      ElMessage.warning(t('pages.system.fileManage.messages.selectFileFirst'))
      return
    }
    const version = uploadVersion
    uploadLoading.value = true
    try {
      if (direct.value) {
        if (!(await sendDirect(file, version))) return
      } else {
        const record = await fetchFileUpload(file)
        if (version !== uploadVersion) return
        if (!hasFileId(record)) {
          logger.error('invalidResponse')
          ElMessage.error(t('httpMsg.saveUnknown'))
          return
        }
      }
      if (version !== uploadVersion) return
      ElMessage.success(t('pages.system.fileManage.messages.uploadSuccess'))
      handleUploadDialogClose()
      if (canQuery.value) {
        void refreshCreate()
        void loadFileTypes()
      }
    } catch (error) {
      if (version !== uploadVersion) return
      const failure = error instanceof HttpError ? error : undefined
      if (pending.value) {
        reportCompletionFailure(failure)
        return
      }
      const status = failure?.httpStatus ?? 0
      const rejected =
        !!failure && !failure.abnormal && status >= 400 && status < 500 && status !== 408
      if (direct.value) {
        logger.error(transfer ? 'uploadSendFailed' : 'uploadPrepareFailed', failure?.toLogData())
        if (rejected && status === 403) ElMessage.error(t('httpMsg.forbidden'))
        else if (rejected && [400, 401, 413, 429].includes(status)) ElMessage.error(failure.message)
        else ElMessage.error(t('pages.system.fileManage.messages.uploadFailed'))
      } else if (
        failure &&
        (rejected ||
          [13004, 13007, 13008].includes(failure.code) ||
          failure.isNetworkError ||
          failure.abnormal ||
          status === 408 ||
          status === 504)
      )
        ElMessage.error(failure.message)
      else ElMessage.error(t('pages.system.fileManage.messages.uploadFailed'))
    } finally {
      if (version === uploadVersion) {
        uploadLoading.value = false
        transfer = undefined
      }
    }
  }

  async function loadFileTypes() {
    const version = viewVersion
    const types = await fetchFileTypes()
    if (version === viewVersion) fileTypeOptions.value = types
  }

  // The cached table must see files created by other consumers, including the avatar editor.
  watch(
    [owner, canQuery],
    () => {
      viewVersion++
      cancelRequest()
      clearData()
      closeDetail()
      releaseDetail()
      handleUploadDialogClose()
      resetUploadForm()
      selectedRows.value = []
      fileTypeOptions.value = []
      if (owner.value && canQuery.value) {
        void refreshData()
        void loadFileTypes()
      }
    },
    { flush: 'sync' }
  )
</script>

<style scoped>
  .file-detail :deep(.el-descriptions__content) {
    overflow-wrap: anywhere;
  }

  :global(.file-type-select-dropdown .el-scrollbar__wrap) {
    max-height: 240px;
  }

  .file-size-range {
    width: 100%;
  }

  :deep(.file-size-range .el-range-input) {
    width: 26%;
    text-align: center;
  }

  :deep(.file-size-range .el-range-separator) {
    flex: initial;
    padding: 0 4px;
  }

  .file-size-inline-select {
    flex-shrink: 0;
    width: 38px;
  }

  :deep(.file-size-inline-select .el-select__wrapper) {
    min-height: 30px;
    padding-right: 2px;
    padding-left: 4px;
    background: transparent;
    box-shadow: none;
  }

  :deep(.file-size-inline-select .el-select__suffix),
  :deep(.file-size-inline-select .el-select__caret) {
    display: none;
  }

  :deep(.file-size-inline-select .el-select__selected-item),
  :deep(.file-size-inline-select .el-select__placeholder) {
    font-size: 13px;
  }
</style>
