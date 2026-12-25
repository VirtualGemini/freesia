<template>
  <ElDialog
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="visible"
    :title="
      dialogType === 'add'
        ? t('pages.system.role.dialog.addTitle')
        : t('pages.system.role.dialog.editTitle')
    "
    width="30%"
    align-center
    :before-close="() => !busy && handleClose()"
    @closed="handleClosed"
  >
    <ElForm
      :validate-on-rule-change="false"
      :inert="busy || undefined"
      :aria-busy="busy"
      ref="formRef"
      :model="form"
      :rules="activeRules"
      label-width="auto"
    >
      <ElFormItem v-if="dialogType === 'edit'" :label="t('pages.system.role.dialog.fields.type')">
        <ElInput
          :model-value="
            roleData?.typeName ||
            (isSystemRole ? t('common.status.builtin') : t('common.status.custom'))
          "
          disabled
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.role.dialog.fields.roleName')" prop="roleName">
        <ElInput
          v-model="form.roleName"
          :disabled="!canEditDetails"
          :placeholder="t('pages.system.role.dialog.placeholders.roleName')"
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.role.dialog.fields.roleCode')" prop="roleCode">
        <ElInput
          v-model="form.roleCode"
          :disabled="!canEditDetails"
          :placeholder="t('pages.system.role.dialog.placeholders.roleCode')"
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.role.dialog.fields.description')" prop="description">
        <ElInput
          v-model="form.description"
          :disabled="!canEditDetails"
          type="textarea"
          :rows="3"
          :placeholder="t('pages.system.role.dialog.placeholders.description')"
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.role.dialog.fields.enabled')">
        <ElSwitch v-model="form.enabled" :disabled="!canSetStatus" />
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="busy" @click="handleClose">{{ t('common.cancel') }}</ElButton>
      <ElButton
        type="primary"
        :disabled="busy || !canSubmit"
        :aria-busy="busy"
        @click="handleSubmit"
        >{{ t('table.form.submit') }}</ElButton
      >
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import { logger } from '@/utils/sys/logger'
  import type { FormInstance, FormRules } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { useAuth } from '@/hooks/core/useAuth'

  type RoleListItem = Api.SystemManage.RoleListItem

  interface Props {
    modelValue: boolean
    saving: boolean
    dialogType: 'add' | 'edit'
    roleData?: RoleListItem
  }

  interface Emits {
    (e: 'update:modelValue', value: boolean): void
    (e: 'submit', value: Api.SystemManage.RoleSaveCommand): void
  }

  const props = withDefaults(defineProps<Props>(), {
    modelValue: false,
    dialogType: 'add',
    roleData: undefined
  })

  const emit = defineEmits<Emits>()
  const { t } = useI18n()
  const { hasAuth } = useAuth()

  const canEditDetails = computed(() =>
    props.dialogType === 'add'
      ? hasAuth('system:role:create')
      : !isSystemRole.value && hasAuth('system:role:update')
  )
  const canSetStatus = computed(() =>
    props.dialogType === 'add'
      ? canEditDetails.value
      : !isSystemRole.value && hasAuth('system:role:status')
  )
  const canSubmit = computed(
    () => canEditDetails.value || (canSetStatus.value && form.enabled !== props.roleData?.enabled)
  )
  const formRef = ref<FormInstance>()
  const isSystemRole = computed(() => props.dialogType === 'edit' && props.roleData?.type === 0)

  /**
   * 弹窗显示状态双向绑定
   */
  const visible = computed({
    get: () => props.modelValue,
    set: (value) => emit('update:modelValue', value)
  })

  /**
   * 表单验证规则
   */
  const rules = reactive<FormRules>({
    roleName: [
      {
        required: true,
        message: t('pages.system.role.dialog.validation.roleNameRequired'),
        trigger: 'blur'
      },
      {
        min: 2,
        max: 20,
        message: t('pages.system.role.dialog.validation.roleNameLength'),
        trigger: 'blur'
      }
    ],
    roleCode: [
      {
        required: true,
        message: t('pages.system.role.dialog.validation.roleCodeRequired'),
        trigger: 'blur'
      },
      {
        min: 2,
        max: 50,
        message: t('pages.system.role.dialog.validation.roleCodeLength'),
        trigger: 'blur'
      }
    ],
    description: [
      {
        required: true,
        message: t('pages.system.role.dialog.validation.descriptionRequired'),
        trigger: 'blur'
      }
    ]
  })
  const activeRules = useOverlayRules(() => visible.value, rules)

  /**
   * 表单数据
   */
  const emptyRole = () => ({ roleName: '', roleCode: '', description: '', enabled: true })
  const form = reactive<Api.SystemManage.RoleSaveCommand>(emptyRole())

  watch(
    visible,
    (open) => {
      if (!open) return
      const role = props.dialogType === 'edit' ? props.roleData : undefined
      Object.assign(
        form,
        emptyRole(),
        role && {
          roleName: role.roleName,
          roleCode: role.roleCode,
          description: role.description ?? '',
          enabled: role.enabled
        }
      )
      formRef.value?.clearValidate()
    },
    { immediate: true }
  )

  /**
   * 关闭弹窗
   */
  const handleClose = () => {
    visible.value = false
  }

  /**
   * 弹窗关闭动画完成后重置表单
   * 使用 @closed 事件而不是 @close，避免关闭时表单闪烁
   */
  const handleClosed = () => {
    if (visible.value) return
    formRef.value?.clearValidate()
    Object.assign(form, emptyRole())
  }

  /**
   * 提交表单
   * 验证通过后调用接口保存数据
   */
  const { pending: validating, submit: validate } = useFormSubmission(visible)
  const busy = computed(() => validating.value || props.saving)
  const handleSubmit = () =>
    validate(async (current) => {
      if (!formRef.value || props.saving || !canSubmit.value) return

      try {
        if (canEditDetails.value && !(await formRef.value.validate())) return
        if (!current() || props.saving || !canSubmit.value) return
        emit('submit', {
          roleName: form.roleName.trim(),
          roleCode: form.roleCode.trim(),
          description: form.description.trim(),
          enabled: form.enabled
        })
      } catch (error) {
        logger.debug('roleValidation', error instanceof Error ? error.name : undefined)
      }
    })
</script>
