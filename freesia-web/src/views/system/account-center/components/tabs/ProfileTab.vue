<script setup lang="ts">
  import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
  import type { FormInstance, FormRules } from 'element-plus'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { savePersonalProfile } from '@/api/profile'
  import { captureSession, isSameSession } from '@/utils/http/browser-session'
  import { useAccountStore } from '@/store/modules/user'

  const props = defineProps<{ detail: Api.Profile.Detail }>()
  const emit = defineEmits<{ (e: 'saved', patch: Api.Profile.Update): void }>()
  const accountStore = useAccountStore()
  const { t } = useI18n({
    useScope: 'local',
    messages: {
      zh: {
        profileValidation: {
          length: '最多 {max} 个字符',
          email: '请输入有效的联系邮箱',
          phone: '请输入有效的手机号码',
          failed: '资料未保存，请重试。'
        }
      },
      en: {
        profileValidation: {
          length: 'Use at most {max} characters',
          email: 'Enter a valid contact email',
          phone: 'Enter a valid mobile phone number',
          failed: 'Profile was not saved. Please try again.'
        }
      }
    }
  })
  const ruleFormRef = ref<FormInstance>()
  const submitting = ref(false)
  const saveError = ref('')
  const form = reactive({
    realName: '',
    nickname: '',
    email: '',
    mobile: '',
    address: '',
    sex: null as number | null,
    des: '',
    signature: '',
    position: '',
    company: '',
    tags: [] as string[]
  })
  const baseline = ref('')
  const original = shallowRef<Api.Profile.Fields>({
    realName: null,
    nickname: null,
    email: null,
    phone: null,
    gender: null,
    address: null,
    introduction: null,
    signature: null,
    position: null,
    company: null,
    tags: []
  })
  let owner = ''
  let mounted = true
  onBeforeUnmount(() => {
    mounted = false
  })
  const dirty = computed(() => JSON.stringify(form) !== baseline.value)

  const syncForm = () => {
    original.value = {
      realName: props.detail.realName,
      nickname: props.detail.nickname,
      email: props.detail.email,
      phone: props.detail.phone,
      address: props.detail.address,
      gender: props.detail.gender,
      introduction: props.detail.introduction,
      signature: props.detail.signature,
      position: props.detail.position,
      company: props.detail.company,
      tags: [...props.detail.tags]
    }
    Object.assign(form, {
      realName: original.value.realName ?? '',
      nickname: original.value.nickname ?? '',
      email: original.value.email ?? '',
      mobile: original.value.phone ?? '',
      address: original.value.address ?? '',
      sex: original.value.gender,
      des: original.value.introduction ?? '',
      signature: original.value.signature ?? '',
      position: original.value.position ?? '',
      company: original.value.company ?? '',
      tags: [...original.value.tags]
    })
    owner = props.detail.accountId
    baseline.value = JSON.stringify(form)
    saveError.value = ''
  }
  watch(
    () => props.detail,
    () => {
      if (owner !== props.detail.accountId || !dirty.value) syncForm()
    },
    { immediate: true }
  )

  const options = computed(() => [
    { value: 0, label: t('pages.system.accountCenter.sex.unknown') },
    { value: 1, label: t('pages.system.accountCenter.sex.male') },
    { value: 2, label: t('pages.system.accountCenter.sex.female') },
    { value: 3, label: t('pages.system.accountCenter.sex.other') }
  ])
  const avatarInitial = computed(
    () => Array.from((props.detail.nickname || props.detail.userName || '').trim())[0] || '?'
  )
  const lengthRule = (max: number) => ({
    max,
    transform: (value: unknown) => (typeof value === 'string' ? value.trim() : value),
    message: t('profileValidation.length', { max }),
    trigger: 'blur'
  })
  const rules = computed<FormRules>(() => ({
    realName: form.realName === (original.value.realName ?? '') ? [] : [lengthRule(50)],
    nickname: form.nickname === (original.value.nickname ?? '') ? [] : [lengthRule(50)],
    email:
      form.email === (original.value.email ?? '')
        ? []
        : [
            lengthRule(100),
            {
              type: 'email',
              transform: (value: string) => value.trim(),
              message: t('profileValidation.email'),
              trigger: 'blur'
            }
          ],
    mobile:
      form.mobile === (original.value.phone ?? '')
        ? []
        : [
            {
              pattern: /^$|^1[3-9]\d{9}$/,
              transform: (value: string) => value.trim(),
              message: t('profileValidation.phone'),
              trigger: 'blur'
            }
          ],
    address: [lengthRule(255)],
    des: [lengthRule(1000)],
    signature: [lengthRule(255)],
    position: [lengthRule(50)],
    company: [lengthRule(100)]
  }))
  const validateTags = () => {
    if (form.tags.length > 10) {
      ElMessage.error(t('pages.system.accountCenter.basicSettings.validation.tagsLimit'))
      return false
    }
    if (form.tags.some((tag) => tag.length > 16)) {
      ElMessage.error(t('pages.system.accountCenter.basicSettings.validation.tagLength'))
      return false
    }
    return true
  }
  const text = (value: string, previous: string | null) =>
    value === (previous ?? '') ? previous : value.trim() || null
  const save = async () => {
    if (submitting.value) return
    const session = captureSession()
    const accountId = owner
    if (!session || !mounted || accountStore.activeUserId !== accountId) return
    submitting.value = true
    saveError.value = ''
    try {
      const valid = await ruleFormRef.value?.validate().catch(() => false)
      if (
        !mounted ||
        !isSameSession(session) ||
        accountStore.activeUserId !== accountId ||
        !valid ||
        !validateTags()
      )
        return
      const values: Api.Profile.Fields = {
        realName: text(form.realName, original.value.realName),
        nickname: text(form.nickname, original.value.nickname),
        email: text(form.email, original.value.email),
        phone: text(form.mobile, original.value.phone),
        address: text(form.address, original.value.address),
        gender: form.sex ?? null,
        introduction: text(form.des, original.value.introduction),
        signature: text(form.signature, original.value.signature),
        position: text(form.position, original.value.position),
        company: text(form.company, original.value.company),
        tags:
          JSON.stringify(form.tags) === JSON.stringify(original.value.tags)
            ? original.value.tags
            : [...new Set(form.tags.map((tag) => tag.trim()).filter(Boolean))]
      }
      const payload: Api.Profile.Update = Object.fromEntries(
        Object.entries(values).filter(
          ([key, value]) =>
            JSON.stringify(value) !==
            JSON.stringify(original.value[key as keyof Api.Profile.Fields])
        )
      )
      if (!Object.keys(payload).length) return
      const saved = await savePersonalProfile(payload)
      if (!mounted || !isSameSession(session) || props.detail.accountId !== accountId) return
      if (!saved) throw new Error(t('profileValidation.failed'))
      original.value = values
      baseline.value = JSON.stringify(form)
      emit('saved', payload)
      ElMessage.success(t('pages.system.accountCenter.messages.profileSaveSuccess'))
    } catch (error) {
      if (mounted && isSameSession(session) && props.detail.accountId === accountId) {
        saveError.value = error instanceof Error ? error.message : t('profileValidation.failed')
      }
    } finally {
      submitting.value = false
    }
  }
</script>

<template>
  <div class="github-profile-settings">
    <header class="border-b border-g-300 pb-3">
      <h1 class="text-xl font-medium leading-8 text-g-900">
        {{ t('pages.system.accountCenter.basicSettings.title') }}
      </h1>
      <p class="mt-1 text-sm leading-6 text-g-600">
        {{ t('pages.system.accountCenter.profile.formDesc') }}
      </p>
    </header>

    <ElForm
      ref="ruleFormRef"
      :model="form"
      class="profile-form"
      :rules="rules"
      :disabled="submitting"
      label-width="86px"
      label-position="top"
    >
      <section
        class="grid grid-cols-[minmax(0,680px)_220px] gap-10 border-b border-g-300 py-6 max-lg:grid-cols-1"
      >
        <div class="min-w-0 max-lg:order-2">
          <div class="mb-4">
            <h2 class="text-base font-medium leading-6 text-g-900">
              {{ t('pages.system.accountCenter.profile.sections.public') }}
            </h2>
          </div>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.nickname')"
            prop="nickname"
          >
            <ElInput v-model="form.nickname" />
          </ElFormItem>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.signature')"
            prop="signature"
          >
            <ElInput
              v-model="form.signature"
              :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.signature')"
            />
          </ElFormItem>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.description')"
            prop="des"
          >
            <ElInput type="textarea" :rows="5" v-model="form.des" />
          </ElFormItem>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.tags')"
            prop="tags"
          >
            <ElSelect
              v-model="form.tags"
              multiple
              filterable
              allow-create
              default-first-option
              :max-collapse-tags="3"
              :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.tags')"
              class="w-full"
            />
          </ElFormItem>
        </div>

        <aside class="profile-picture-panel max-lg:order-1 max-lg:max-w-70">
          <h2 class="mb-3 text-base font-medium leading-6 text-g-900">
            {{ t('pages.system.accountCenter.profile.avatar.title') }}
          </h2>
          <div
            class="profile-avatar flex-cc size-50 rounded-full bg-g-200 text-6xl text-g-800"
            role="img"
            :aria-label="props.detail.nickname || props.detail.userName"
          >
            {{ avatarInitial }}
          </div>
        </aside>
      </section>

      <section class="border-b border-g-300 py-6">
        <div class="mb-4">
          <h2 class="text-base font-medium leading-6 text-g-900">
            {{ t('pages.system.accountCenter.profile.sections.private') }}
          </h2>
        </div>

        <div class="grid max-w-170 grid-cols-2 gap-x-5 max-md:grid-cols-1">
          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.realName')"
            prop="realName"
          >
            <ElInput v-model="form.realName" />
          </ElFormItem>
          <ElFormItem :label="t('pages.system.accountCenter.basicSettings.fields.sex')" prop="sex">
            <ElSelect
              v-model="form.sex"
              clearable
              :value-on-clear="null"
              :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.sex')"
            >
              <ElOption
                v-for="item in options"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </ElSelect>
          </ElFormItem>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.email')"
            prop="email"
          >
            <ElInput v-model="form.email" />
          </ElFormItem>
          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.mobile')"
            prop="mobile"
          >
            <ElInput v-model="form.mobile" />
          </ElFormItem>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.position')"
            prop="position"
          >
            <ElInput
              v-model="form.position"
              :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.position')"
            />
          </ElFormItem>
          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.company')"
            prop="company"
          >
            <ElInput
              v-model="form.company"
              :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.company')"
            />
          </ElFormItem>

          <ElFormItem
            :label="t('pages.system.accountCenter.basicSettings.fields.address')"
            prop="address"
            class="col-span-2 max-md:col-span-1"
          >
            <ElInput v-model="form.address" />
          </ElFormItem>
        </div>
      </section>

      <ElAlert v-if="saveError" :title="saveError" type="error" :closable="false" />
      <div class="pt-4">
        <ElButton
          type="primary"
          v-ripple
          :disabled="submitting"
          :aria-busy="submitting"
          @click="save"
        >
          {{ t('pages.system.accountCenter.actions.save') }}
        </ElButton>
      </div>
    </ElForm>
  </div>
</template>

<style scoped>
  .profile-form :deep(.el-select) {
    width: 100%;
  }

  .profile-form :deep(.el-input),
  .profile-form :deep(.el-textarea) {
    width: 100%;
  }

  .github-profile-settings :deep(.el-form-item) {
    margin-bottom: 16px;
  }

  .github-profile-settings :deep(.el-form-item__label) {
    margin-bottom: 6px;
    font-size: 14px;
    font-weight: 500;
    line-height: 20px;
    color: var(--freesia-text-color);
  }

  .github-profile-settings {
    padding-bottom: 80px;
  }
</style>
