<template>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="dialogVisible"
    :title="
      dialogMode === 'create'
        ? t('pages.config.mailAccount.form.titles.create')
        : t('pages.config.mailAccount.form.titles.edit')
    "
    :width="dialogWidth"
    align-center
    class="mail-account-dialog"
    :before-close="beforeClose"
    @close="clearPassword"
    @closed="handleDialogClosed"
  >
    <ElForm
      ref="formRef"
      :model="formModel"
      :rules="formRules"
      :label-width="formLabelWidth"
      label-position="right"
      class="mail-account-form"
      autocomplete="off"
      :inert="submitting || undefined"
      :aria-busy="submitting"
      @submit.prevent="handleSubmit"
    >
      <ElRow :gutter="16">
        <ElCol :span="formHalfSpan">
          <ElFormItem :label="t('pages.config.mailAccount.form.fields.name')" prop="name">
            <ElInput
              v-model="formModel.name"
              maxlength="120"
              :placeholder="t('pages.config.mailAccount.form.placeholders.name')"
            />
          </ElFormItem>
        </ElCol>
        <ElCol :span="formHalfSpan">
          <ElFormItem prop="groupId">
            <template #label>
              <LabelTooltip
                :label="t('pages.config.mailAccount.form.fields.group')"
                :tooltip="t('pages.config.mailAccount.form.tooltips.group')"
              />
            </template>
            <ElSelect
              v-model="formModel.groupId"
              :placeholder="t('pages.config.mailAccount.form.placeholders.group')"
            >
              <ElOption
                v-for="option in groupOptions"
                :key="option.id"
                :label="option.name"
                :value="option.id"
              />
            </ElSelect>
          </ElFormItem>
        </ElCol>
      </ElRow>

      <ElRow :gutter="16">
        <ElCol :span="formHalfSpan">
          <ElFormItem :label="t('pages.config.mailAccount.form.fields.username')" prop="username">
            <ElInput
              v-model="formModel.username"
              maxlength="320"
              autocomplete="off"
              :placeholder="t('pages.config.mailAccount.form.placeholders.username')"
            />
          </ElFormItem>
        </ElCol>
        <ElCol :span="formHalfSpan">
          <ElFormItem :label="t('pages.config.mailAccount.form.fields.password')" prop="password">
            <ElInput
              v-model="formModel.password"
              type="password"
              autocomplete="new-password"
              :placeholder="
                t(
                  dialogMode === 'create' || !detail?.passwordSet || loginChanged
                    ? 'pages.config.mailAccount.form.placeholders.passwordCreate'
                    : 'pages.config.mailAccount.form.placeholders.passwordEdit'
                )
              "
            />
          </ElFormItem>
        </ElCol>
      </ElRow>
      <ElRow :gutter="16">
        <ElCol :span="formHalfSpan">
          <ElFormItem
            :label="t('pages.config.mailAccount.form.fields.fromAddress')"
            prop="fromAddress"
          >
            <ElInput
              v-model="formModel.fromAddress"
              maxlength="320"
              :placeholder="t('mail.account.fromHint')"
              @change="prefillProvider"
            />
          </ElFormItem>
        </ElCol>
        <ElCol :span="formHalfSpan">
          <ElFormItem :label="t('pages.config.mailAccount.form.fields.fromName')">
            <ElInput
              v-model="formModel.fromName"
              maxlength="120"
              :placeholder="t('pages.config.mailAccount.form.placeholders.fromName')"
            />
          </ElFormItem>
        </ElCol>
      </ElRow>
      <ElRow :gutter="16">
        <ElCol :span="formHalfSpan">
          <ElFormItem prop="host">
            <template #label
              ><LabelTooltip
                :label="t('pages.config.mailAccount.form.fields.host')"
                :tooltip="t('mail.account.hostHint')"
            /></template>
            <ElInput
              v-model="formModel.host"
              maxlength="255"
              :placeholder="t('mail.account.hostPlaceholder')"
              @input="manual.host = true"
            />
          </ElFormItem>
        </ElCol>
        <ElCol :span="formHalfSpan">
          <ElFormItem prop="port">
            <template #label
              ><LabelTooltip
                :label="t('pages.config.mailAccount.form.fields.port')"
                :tooltip="t('mail.account.portHint')"
            /></template>
            <ElInputNumber
              v-model="formModel.port"
              class="w-full"
              :min="1"
              :max="65535"
              controls-position="right"
              @change="manual.port = true"
            />
          </ElFormItem>
        </ElCol>
      </ElRow>
      <ElRow :gutter="16">
        <ElCol v-for="field in tlsFields" :key="field" :span="formHalfSpan">
          <ElFormItem>
            <template #label>
              <LabelTooltip
                v-if="field === 'tls'"
                :label="t('mail.account.tls')"
                :tooltip="t('mail.account.tlsHint')"
              />
              <span v-else>{{ t('mail.account.starttls') }}</span>
            </template>
            <ElSelect
              :model-value="field === 'tls' ? formModel.sslEnabled : opposite(formModel.sslEnabled)"
              @update:model-value="setTls(field, $event)"
            >
              <ElOption
                :label="t('pages.config.mailAccount.form.options.triState.on')"
                :value="1"
              />
              <ElOption
                :label="t('pages.config.mailAccount.form.options.triState.off')"
                :value="0"
              />
            </ElSelect>
          </ElFormItem>
        </ElCol>
      </ElRow>
      <ElRow :gutter="16">
        <ElCol :span="formHalfSpan">
          <ElFormItem :label="t('mail.account.replyTo')" prop="replyTo"
            ><ElInput v-model="formModel.replyTo" maxlength="320"
          /></ElFormItem>
        </ElCol>
        <ElCol :span="formHalfSpan">
          <ElFormItem prop="priority">
            <template #label
              ><LabelTooltip
                :label="t('mail.account.priority')"
                :tooltip="t('mail.account.priorityHint')"
            /></template>
            <ElInputNumber v-model="formModel.priority" class="w-full" controls-position="right" />
          </ElFormItem>
        </ElCol>
      </ElRow>
      <ElFormItem :label="t('pages.config.mailAccount.form.fields.enabled')">
        <ElSwitch v-model="formModel.enabled" :disabled="dialogMode !== 'create'" />
      </ElFormItem>
      <ElFormItem :label="t('pages.config.mailAccount.form.fields.remark')">
        <ElInput
          v-model="formModel.remark"
          type="textarea"
          :rows="3"
          maxlength="500"
          show-word-limit
          :placeholder="t('pages.config.mailAccount.form.placeholders.remark')"
        />
      </ElFormItem>
    </ElForm>

    <template #footer>
      <ElButton :disabled="submitting" @click="dialogVisible = false">{{
        t('common.cancel')
      }}</ElButton>
      <ElButton type="primary" :aria-busy="submitting" :disabled="submitting" @click="handleSubmit">
        {{ t('table.form.submit') }}
      </ElButton>
    </template>
  </ElDialog>
</template>
<style scoped lang="scss">
  .mail-account-form {
    max-width: 820px;
    margin: 0 auto;
  }

  .mail-account-dialog {
    display: flex;
    flex-direction: column;
    max-height: calc(100dvh - 24px);

    :deep(.el-dialog__body) {
      min-height: 0;
      padding-top: 12px;
      overflow-y: auto;
    }

    :deep(.el-dialog__footer) {
      padding-top: 8px;
    }

    :deep(.el-form-item__label) {
      color: var(--el-text-color-regular);
    }
  }

  @media (width <= 640px) {
    .mail-account-form {
      max-width: 100%;
    }

    .mail-account-dialog {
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

<script setup lang="ts">
  import { QuestionFilled } from '@element-plus/icons-vue'
  import { useWindowSize } from '@vueuse/core'
  import { ElIcon, ElMessage, ElTooltip, type FormInstance, type FormRules } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { useAuth } from '@/hooks/core/useAuth'
  import {
    fetchMailAccountCreate,
    fetchMailAccountUpdate,
    type MailAccount,
    type MailFlag,
    type MailGroupOption,
    type MailProvider
  } from '@/api/mail'
  import { accountFields, accountForm, isMailAddress, opposite, stripAddressSpaces } from '../form'

  const dialogVisible = defineModel<boolean>('visible', { required: true })
  const props = defineProps<{
    dialogMode: 'create' | 'edit'
    detail?: MailAccount
    groupOptions: MailGroupOption[]
    providers: MailProvider[]
  }>()
  const emit = defineEmits<{ saved: [] }>()
  const { hasAuth } = useAuth()
  const { t } = useI18n()
  const { width } = useWindowSize()
  const isMobile = computed(() => width.value <= 640)
  const dialogWidth = computed(() =>
    isMobile.value ? 'calc(100vw - 24px)' : 'min(920px, calc(100% - 24px))'
  )
  const formHalfSpan = computed(() => (isMobile.value ? 24 : 12))
  const formLabelWidth = computed(() => (isMobile.value ? '140px' : 'auto'))
  const submitting = ref(false)
  const formRef = ref<FormInstance>()
  const formModel = reactive(accountForm())
  const manual = reactive({ host: false, port: false, tls: false })
  const tlsFields = ['tls', 'starttls'] as const
  const allowed = computed(() =>
    hasAuth(`system:mail-account:${props.dialogMode === 'create' ? 'create' : 'update'}`)
  )
  let generation = 0

  const LabelTooltip = defineComponent({
    props: { label: { type: String, required: true }, tooltip: { type: String, required: true } },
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

  // Match SaveMailAccount: changing the sender's display details is not a login change.
  const loginChanged = computed(() => {
    const original = props.detail
    return (
      props.dialogMode === 'edit' &&
      !!original &&
      (formModel.host.trim().toLowerCase() !== original.host.toLowerCase() ||
        formModel.port !== original.port ||
        formModel.sslEnabled !== original.sslEnabled ||
        formModel.username.trim() !== original.username)
    )
  })
  const formRules = computed<FormRules<typeof formModel>>(() => ({
    name: [
      {
        required: true,
        whitespace: true,
        message: t('pages.config.mailAccount.messages.enterName'),
        trigger: 'blur'
      }
    ],
    groupId: [
      {
        required: true,
        message: t('pages.config.mailAccount.messages.selectGroup'),
        trigger: 'change'
      }
    ],
    username: [
      {
        required: true,
        whitespace: true,
        message: t('pages.config.mailAccount.messages.enterUsername'),
        trigger: 'blur'
      }
    ],
    password: [
      {
        required: props.dialogMode === 'create' || loginChanged.value,
        message: loginChanged.value
          ? t('mail.account.loginChanged')
          : t('pages.config.mailAccount.messages.enterPassword'),
        trigger: 'blur'
      }
    ],
    fromAddress: [
      {
        required: true,
        validator: (_rule, value: string, done) =>
          done(
            isMailAddress(value)
              ? undefined
              : new Error(t('pages.config.mailAccount.messages.testEmailInvalid'))
          ),
        trigger: 'blur'
      }
    ],
    replyTo: [
      {
        validator: (_rule, value: string, done) =>
          done(
            !value || isMailAddress(value)
              ? undefined
              : new Error(t('pages.config.mailAccount.messages.testEmailInvalid'))
          ),
        trigger: 'blur'
      }
    ],
    host: [
      {
        required: true,
        whitespace: true,
        message: t('mail.account.hostRequired'),
        trigger: 'blur'
      }
    ],
    port: [
      {
        type: 'integer',
        required: true,
        min: 1,
        max: 65535,
        message: t('mail.account.portHint'),
        trigger: 'blur'
      }
    ],
    priority: [
      {
        type: 'integer',
        required: true,
        min: 0,
        max: 9999,
        message: t('mail.account.priorityHint'),
        trigger: 'blur'
      }
    ]
  }))

  watch(
    dialogVisible,
    (open) => {
      generation++
      submitting.value = false
      if (!open) clearPassword()
    },
    { flush: 'sync' }
  )
  // Wait for all props from the parent's opening render before reading detail and options.
  watch(dialogVisible, (open) => {
    if (!open) return
    Object.assign(formModel, accountForm(props.detail))
    const existing = !!props.detail
    Object.assign(manual, { host: existing, port: existing, tls: existing })
    if (!existing) formModel.groupId = props.groupOptions[0]?.id ?? ''
    formRef.value?.clearValidate()
  })
  watch(
    allowed,
    (ok) => {
      if (!ok && dialogVisible.value) dialogVisible.value = false
    },
    { flush: 'sync' }
  )

  function prefillProvider() {
    const address = stripAddressSpaces(formModel.fromAddress)
    const domain = isMailAddress(address)
      ? address.slice(address.lastIndexOf('@') + 1).toLowerCase()
      : ''
    const provider = props.providers.find((p) =>
      p.domains.some((item) => item.toLowerCase() === domain)
    )
    // Clear only auto-filled settings on a domain change. Never invent smtp.<domain> or overwrite overrides.
    if (!manual.host) formModel.host = provider?.host ?? ''
    if (!manual.port) formModel.port = provider?.port
    if (!manual.tls) formModel.sslEnabled = provider?.sslEnabled ?? 1
  }
  function setTls(field: (typeof tlsFields)[number], value: MailFlag) {
    manual.tls = true
    formModel.sslEnabled = field === 'tls' ? value : opposite(value)
  }
  function beforeClose(done: () => void) {
    if (!submitting.value) done()
  }
  function clearPassword() {
    formModel.password = ''
  }
  function handleDialogClosed() {
    if (dialogVisible.value) return
    Object.assign(formModel, accountForm())
    formRef.value?.clearValidate()
  }
  onBeforeUnmount(clearPassword)

  async function handleSubmit() {
    if (!dialogVisible.value || !allowed.value || !formRef.value || submitting.value) return
    const current = generation
    submitting.value = true
    try {
      if (
        !(await formRef.value.validate().catch(() => false)) ||
        generation !== current ||
        !allowed.value ||
        formModel.port == null
      )
        return
      const fields = accountFields(formModel, formModel.port)
      if (props.dialogMode === 'create') {
        await fetchMailAccountCreate({ ...fields, enabled: formModel.enabled ? 1 : 0 })
      } else if (props.detail) {
        await fetchMailAccountUpdate({ ...fields, id: props.detail.id })
      } else return
      if (generation !== current || !allowed.value) return
      clearPassword()
      ElMessage.success(
        t(
          `pages.config.mailAccount.messages.${props.dialogMode === 'create' ? 'createSuccess' : 'updateSuccess'}`
        )
      )
      dialogVisible.value = false
      emit('saved')
    } catch {
      // HTTP presents the safe server error; the current form, including this password, stays in memory.
    } finally {
      if (generation === current) submitting.value = false
    }
  }
</script>
