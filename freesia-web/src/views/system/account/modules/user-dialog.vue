<template>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="dialogVisible"
    :title="
      dialogType === 'add'
        ? t('pages.system.account.dialog.addTitle')
        : t('pages.system.account.dialog.editTitle')
    "
    width="520px"
    align-center
    :before-close="beforeClose"
    @closed="handleClosed"
  >
    <ElForm
      :inert="busy || undefined"
      :aria-busy="busy"
      :validate-on-rule-change="false"
      :disabled="!canSubmit"
      ref="formRef"
      :model="formData"
      :rules="activeRules"
      label-width="92px"
    >
      <ElFormItem :label="t('pages.system.account.dialog.fields.username')" prop="username">
        <ElInput
          v-model="formData.username"
          :placeholder="t('pages.system.account.dialog.placeholders.username')"
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.account.dialog.fields.password')" prop="password">
        <ElInput
          v-model="formData.password"
          type="password"
          show-password
          autocomplete="new-password"
          :placeholder="
            dialogType === 'add'
              ? t('pages.system.account.dialog.placeholders.initialPassword')
              : t('pages.system.account.dialog.placeholders.passwordOptional')
          "
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.account.dialog.fields.remark')" prop="remark">
        <ElInput
          v-model="formData.remark"
          type="textarea"
          :rows="4"
          :maxlength="255"
          show-word-limit
          :placeholder="t('pages.system.account.dialog.placeholders.remark')"
        />
      </ElFormItem>
      <ElFormItem :label="english ? 'Organization' : '所属组织'">
        <OrganizationSelect
          v-model="formData.organizationId"
          :nodes="organizations"
          :current="accountData"
        />
      </ElFormItem>
      <ElFormItem
        v-if="canAssign"
        :label="t('pages.system.account.dialog.fields.roleCodes')"
        prop="roleCodes"
      >
        <ElSelect v-model="formData.roleCodes" multiple filterable>
          <ElOption
            v-for="role in roleList"
            :key="role.roleCode"
            :value="role.roleCode"
            :label="role.roleName"
          />
        </ElSelect>
      </ElFormItem>
    </ElForm>
    <template #footer>
      <div class="dialog-footer">
        <ElButton :disabled="busy" @click="dialogVisible = false">{{
          t('common.cancel')
        }}</ElButton>
        <ElButton
          type="primary"
          :disabled="!canSubmit || busy"
          :aria-busy="busy"
          @click="handleSubmit"
          >{{ t('table.form.submit') }}</ElButton
        >
      </div>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import request from '@/utils/http'
  import OrganizationSelect from '../../organization/OrganizationSelect.vue'
  import { getOrganizationOptions, type Organization } from '@/api/organization'
  import { useAuth } from '@/hooks/core/useAuth'
  import type { FormInstance, FormRules } from 'element-plus'
  import { useI18n } from 'vue-i18n'

  interface Props {
    visible: boolean
    type: string
    submitting?: boolean
    accountData?: Partial<Api.SystemManage.AccountListItem> & {
      roleCodes?: string[]
    }
  }

  interface Emits {
    (e: 'update:visible', value: boolean): void
    (e: 'submit', value: Api.SystemManage.AccountSaveCommand): void
    (e: 'closed'): void
  }

  const props = defineProps<Props>()
  const emit = defineEmits<Emits>()
  const { t, locale } = useI18n()
  const english = computed(() => locale.value.startsWith('en'))
  const organizations = ref<Organization[]>([])
  const { hasAuth } = useAuth()
  const canSubmit = computed(() =>
    hasAuth(props.type === 'add' ? 'system:account:create' : 'system:account:update')
  )
  const canAssign = computed(() => hasAuth('system:account:assign-role'))

  const roleList = ref<Api.SystemManage.RoleOption[]>([])

  const dialogVisible = computed({
    get: () => props.visible,
    set: (value) => emit('update:visible', value)
  })

  const dialogType = computed(() => props.type)
  const formRef = ref<FormInstance>()

  const emptyForm = () => ({
    username: '',
    password: '',
    remark: '',
    roleCodes: [] as string[],
    organizationId: null as string | null
  })
  const formData = reactive(emptyForm())
  const rules = computed<FormRules>(() => ({
    username: [
      {
        required: true,
        message: t('pages.system.account.dialog.validation.usernameRequired'),
        trigger: 'blur'
      },
      {
        min: 3,
        max: 50,
        message: t('pages.system.account.dialog.validation.usernameLength'),
        trigger: 'blur'
      }
    ],
    password:
      dialogType.value === 'add'
        ? [
            {
              required: true,
              message: t('pages.system.account.dialog.validation.passwordRequired'),
              trigger: 'blur'
            }
          ]
        : [],
    remark: [
      {
        max: 255,
        message: t('pages.system.account.dialog.validation.remarkLength'),
        trigger: 'blur'
      }
    ]
  }))
  const activeRules = useOverlayRules(() => dialogVisible.value, rules)

  const initFormData = () => {
    const isEdit = props.type === 'edit' && props.accountData
    const row = props.accountData

    Object.assign(formData, {
      username: isEdit && row ? row.username || '' : '',
      password: '',
      remark: isEdit && row ? row.remark || '' : '',
      roleCodes: isEdit && row ? (Array.isArray(row.roleCodes) ? row.roleCodes : []) : [],
      organizationId: row?.organizationId ?? null
    })
  }

  watch(
    [() => props.visible, () => props.type, () => props.accountData, canSubmit, canAssign],
    ([visible], _, onCleanup) => {
      if (!canSubmit.value) {
        formData.password = ''
        if (visible) dialogVisible.value = false
        return
      }
      if (!visible) return
      let current = true
      onCleanup(() => {
        current = false
      })
      initFormData()
      roleList.value = []
      organizations.value = []
      if (canAssign.value) {
        void request
          .get<Api.SystemManage.RoleOption[]>({ url: '/api/role/options' })
          .then((roles) => {
            if (current) roleList.value = roles
          })
          .catch(() => {})
      }
      void getOrganizationOptions('system:account:create')
        .then((nodes) => {
          if (current) organizations.value = nodes
        })
        .catch(() => {})
      nextTick(() => formRef.value?.clearValidate())
    },
    { immediate: true }
  )

  const beforeClose = () => {
    if (!busy.value) dialogVisible.value = false
  }
  const handleClosed = () => {
    if (props.visible) return
    formRef.value?.clearValidate()
    Object.assign(formData, emptyForm())
    roleList.value = []
    organizations.value = []
    emit('closed')
  }
  const { pending: validating, submit: validate } = useFormSubmission(dialogVisible)
  const busy = computed(() => validating.value || props.submitting)
  const handleSubmit = () =>
    validate(async (current) => {
      if (!formRef.value || props.submitting || !canSubmit.value) return
      const valid = await formRef.value.validate().catch(() => false)
      if (!valid || !current() || props.submitting || !canSubmit.value) return

      emit('submit', {
        username: formData.username.trim(),
        password: formData.password || undefined,
        organizationId: formData.organizationId,
        remark: formData.remark.trim() || undefined,
        roleCodes: canAssign.value ? [...formData.roleCodes] : []
      })
    })
</script>
