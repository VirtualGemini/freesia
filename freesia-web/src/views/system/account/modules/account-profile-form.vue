<template>
  <ElForm
    ref="profileFormRef"
    :model="profileForm"
    :rules="activeProfileRules"
    :validate-on-rule-change="false"
    :disabled="disabled"
    label-position="top"
    class="edit-form edit-form--compact"
  >
    <ElFormItem
      :label="t('pages.system.accountCenter.basicSettings.fields.nickname')"
      prop="nickname"
    >
      <ElInput
        v-model="profileForm.nickname"
        :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.nickname')"
      />
    </ElFormItem>
    <div class="form-grid">
      <ElFormItem
        :label="t('pages.system.accountCenter.basicSettings.fields.realName')"
        prop="realName"
      >
        <ElInput
          v-model="profileForm.realName"
          :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.realName')"
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.accountCenter.basicSettings.fields.sex')" prop="gender">
        <ElSelect
          v-model="profileForm.gender"
          clearable
          :value-on-clear="null"
          class="w-full"
          :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.sex')"
        >
          <ElOption
            v-for="opt in genderOptions"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </ElSelect>
      </ElFormItem>
      <ElFormItem :label="t('pages.system.accountCenter.basicSettings.fields.email')" prop="email">
        <ElInput
          v-model="profileForm.email"
          :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.email')"
        />
      </ElFormItem>
      <ElFormItem :label="t('pages.system.accountCenter.basicSettings.fields.mobile')" prop="phone">
        <ElInput
          v-model="profileForm.phone"
          :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.mobile')"
        />
      </ElFormItem>
      <ElFormItem
        :label="t('pages.system.accountCenter.basicSettings.fields.position')"
        prop="position"
      >
        <ElInput
          v-model="profileForm.position"
          :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.position')"
        />
      </ElFormItem>
      <ElFormItem
        :label="t('pages.system.accountCenter.basicSettings.fields.company')"
        prop="company"
      >
        <ElInput
          v-model="profileForm.company"
          :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.company')"
        />
      </ElFormItem>
    </div>
    <ElFormItem
      :label="t('pages.system.accountCenter.basicSettings.fields.address')"
      prop="address"
    >
      <ElInput
        v-model="profileForm.address"
        :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.address')"
      />
    </ElFormItem>
    <ElFormItem
      :label="t('pages.system.accountCenter.basicSettings.fields.signature')"
      prop="signature"
    >
      <ElInput
        v-model="profileForm.signature"
        :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.signature')"
      />
    </ElFormItem>
    <ElFormItem
      :label="t('pages.system.accountCenter.basicSettings.fields.description')"
      prop="introduction"
    >
      <ElInput
        v-model="profileForm.introduction"
        type="textarea"
        :rows="4"
        :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.description')"
      />
    </ElFormItem>
    <ElFormItem :label="t('pages.system.accountCenter.basicSettings.fields.tags')" prop="tags">
      <ElSelect
        v-model="profileForm.tags"
        :multiple-limit="10"
        multiple
        filterable
        allow-create
        default-first-option
        :max-collapse-tags="3"
        class="w-full"
        :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.tags')"
      />
    </ElFormItem>
  </ElForm>
</template>

<script setup lang="ts">
  import { useOverlayRules } from '@/hooks/core/useOverlayRules'
  import { computed, ref } from 'vue'
  import type { FormInstance, FormRules } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { profileLengthRule, type ProfileDraft } from '../../profile-fields'

  const props = defineProps<{ disabled: boolean; visible: boolean }>()
  const profileForm = defineModel<ProfileDraft>({ required: true })
  const profileFormRef = ref<FormInstance>()
  const { t } = useI18n()
  const genderOptions = computed(() => [
    { value: 0, label: t('pages.system.accountCenter.sex.unknown') },
    { value: 1, label: t('pages.system.accountCenter.sex.male') },
    { value: 2, label: t('pages.system.accountCenter.sex.female') },
    { value: 3, label: t('pages.system.accountCenter.sex.other') }
  ])

  const lengthRule = (max: number) => profileLengthRule(max, t)
  const profileRules = computed<FormRules>(() => ({
    realName: [lengthRule(50)],
    nickname: [lengthRule(100)],
    email: [lengthRule(254)],
    phone: [lengthRule(32)],
    address: [lengthRule(255)],
    introduction: [lengthRule(1000)],
    signature: [lengthRule(255)],
    position: [lengthRule(50)],
    company: [lengthRule(100)],
    tags: [
      {
        validator: (_, tags: string[]) => tags.every((tag) => tag.trim().length <= 16),
        message: t('pages.system.accountCenter.basicSettings.validation.tagLength'),
        trigger: 'change'
      }
    ]
  }))
  const activeProfileRules = useOverlayRules(() => props.visible, profileRules)

  defineExpose({
    clearValidate: () => profileFormRef.value?.clearValidate(),
    validate: () => profileFormRef.value?.validate() ?? Promise.resolve(false)
  })
</script>

<style scoped>
  .form-grid {
    display: grid;

    /* 响应式：每列至少 220px，容器更窄时自动降为单列，避免输入框被无限压缩 */
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
    column-gap: 20px;
  }

  @media (width <= 640px) {
    .form-grid {
      grid-template-columns: 1fr;
    }
  }
</style>
