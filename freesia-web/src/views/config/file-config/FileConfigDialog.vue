<template>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="dialogVisible"
    :title="
      dialogMode === 'create'
        ? t('pages.config.fileConfig.form.titles.create')
        : t('pages.config.fileConfig.form.titles.edit')
    "
    :width="dialogWidth"
    align-center
    class="file-config-dialog"
    :before-close="() => !submitLoading && handleDialogClose()"
    @closed="handleDialogClosed"
  >
    <ElForm
      ref="formRef"
      :model="formModel"
      :disabled="!canSave"
      :inert="submitLoading || undefined"
      :aria-busy="submitLoading"
      :rules="activeFormRules"
      :validate-on-rule-change="false"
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
                :disabled="!supportedStorageTypes.includes(option.value)"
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
          <ElCol :span="24">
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
          <ElCol :span="24">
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
          <ElCol :span="24">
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
          <ElCol :span="24">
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
          <ElCol :span="24">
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
          <ElCol :span="24">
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
          <ElCol :span="24">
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
</template>

<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import LabelTooltip from '@/components/core/forms/freesia-label-tooltip/index.vue'
  import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
  import { fetchFileConfigCreate, fetchFileConfigUpdate, type FileConfig } from '@/api/file'
  import { useI18n } from 'vue-i18n'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import {
    STORAGE_TYPES,
    createDefaultForm,
    storageForm,
    storagePayload,
    storageValidationError,
    type StorageType,
    type DialogMode,
    type FileConfigFormModel
  } from './storage-form'

  const props = defineProps<{
    allStorageOptions: { label: string; value: StorageType }[]
    supportedStorageTypes: StorageType[]
    canCreate: boolean
    canUpdate: boolean
  }>()
  const emit = defineEmits<{ saved: [mode: DialogMode] }>()
  const { t } = useI18n()
  const { width } = useViewportSize()

  const isMobile = computed(() => width.value <= 640)
  const dialogWidth = computed(() =>
    isMobile.value ? 'calc(100vw - 24px)' : 'min(920px, calc(100vw - 24px))'
  )
  const formHalfSpan = computed(() => (isMobile.value ? 24 : 12))
  const formLabelWidth = computed(() => (isMobile.value ? '140px' : 'auto'))
  const unsupportedStorageLabels = computed(() =>
    props.allStorageOptions
      .filter((item) => !props.supportedStorageTypes.includes(item.value))
      .map((item) => item.label)
  )

  const storageFieldTooltip = computed(() =>
    unsupportedStorageLabels.value.length > 0
      ? t('pages.config.fileConfig.messages.unsupportedStorageDescription', {
          storages: unsupportedStorageLabels.value.join(' / ')
        })
      : t('pages.config.fileConfig.form.tooltips.storage')
  )

  const dialogVisible = ref(false)
  const dialogMode = ref<DialogMode>('create')
  const { pending: submitLoading, submit } = useFormSubmission(dialogVisible)
  const currentEditId = ref('')
  const formRef = ref<FormInstance>()
  const formModel = reactive(createDefaultForm())

  const canSave = computed(() =>
    dialogMode.value === 'create' ? props.canCreate : props.canUpdate
  )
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
  const activeFormRules = useOverlayRules(() => dialogVisible.value, formRules)

  function open(detail?: FileConfig) {
    if (dialogVisible.value) return
    formRef.value?.clearValidate()
    dialogMode.value = detail ? 'edit' : 'create'
    currentEditId.value = detail?.id ?? ''
    Object.assign(formModel, detail ? storageForm(detail) : createDefaultForm())
    dialogVisible.value = true
  }

  function handleDialogClose() {
    dialogVisible.value = false
  }

  // 关闭动画结束后再重置表单，避免关闭过程中清空内容导致闪烁（取消已输入内容的新增表单同理）。
  function handleDialogClosed() {
    if (dialogVisible.value) return
    currentEditId.value = ''
    formRef.value?.clearValidate()
    Object.assign(formModel, createDefaultForm())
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

  const handleSubmit = () =>
    submit(async (current) => {
      if (!formRef.value || !canSave.value) return
      if (!(await formRef.value.validate().catch(() => false)) || !current() || !canSave.value)
        return
      const error = props.supportedStorageTypes.includes(formModel.storage)
        ? storageValidationError(formModel, dialogMode.value)
        : 'pages.config.fileConfig.messages.unavailableDetail'
      if (error) {
        ElMessage.error(t(error))
        return
      }

      try {
        const payload = storagePayload(formModel)
        const creating = dialogMode.value === 'create'
        if (creating) await fetchFileConfigCreate(payload)
        else await fetchFileConfigUpdate({ ...payload, id: currentEditId.value })
        if (!current() || !canSave.value) return
        ElMessage.success(
          creating
            ? t('pages.config.fileConfig.messages.createSuccess')
            : t('pages.config.fileConfig.messages.updateSuccess')
        )
        handleDialogClose()
        emit('saved', dialogMode.value)
      } catch {
        // Keep the current form and edits intact; the request wrapper displays the error.
      }
    })

  watch(canSave, (allowed) => {
    if (!allowed) handleDialogClose()
  })
  defineExpose({ open, close: handleDialogClose })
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
