<template>
  <ElDialog
    :before-close="(done) => !saving && done()"
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    :title="dialogTitle"
    :model-value="visible"
    @update:model-value="handleCancel"
    :width="width > 892 ? '860px' : 'calc(100vw - 32px)'"
    align-center
    class="menu-dialog"
    @closed="resetForm"
  >
    <FreesiaForm
      ref="formRef"
      v-model="form"
      :items="formItems"
      :rules="rules"
      :validate-on-rule-change="false"
      :span="width > 640 ? 12 : 24"
      :gutter="20"
      label-width="auto"
      :show-reset="false"
      :show-submit="false"
    >
      <template #menuType>
        <ElRadioGroup v-model="form.menuType" :disabled="isEdit">
          <ElRadioButton v-for="type in availableTypes" :key="type" :value="type">
            {{ t(`pages.system.menu.types.${type}`) }}
          </ElRadioButton>
        </ElRadioGroup>
      </template>

      <template #name>
        <MenuTitleField
          :key="String(visible)"
          v-model="form.name"
          v-model:translations="form.titleI18n"
          :placeholder="t('pages.system.menu.dialog.placeholders.name', { type: typeName })"
        />
      </template>
      <template #authName>
        <MenuTitleField
          :key="String(visible)"
          v-model="form.authName"
          v-model:translations="form.titleI18n"
          :placeholder="t('pages.system.menu.dialog.placeholders.authName')"
        />
      </template>

      <!-- 图标选择器 -->
      <template #icon>
        <FreesiaIconPicker v-model="form.icon" />
      </template>
    </FreesiaForm>

    <template #footer>
      <span class="dialog-footer">
        <ElButton :disabled="saving" @click="handleCancel">{{ t('common.cancel') }}</ElButton>
        <ElButton type="primary" :aria-busy="saving" :disabled="saving" @click="handleSubmit">{{
          t('common.confirm')
        }}</ElButton>
      </span>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import type { FormRules } from 'element-plus'
  import { ElIcon, ElTooltip } from 'element-plus'
  import { QuestionFilled } from '@element-plus/icons-vue'
  import MenuTitleField from './menu-title-field.vue'
  import { menuNodeType, type MenuNodeType } from '../menu-node'
  import type { AppRouteRecord } from '@/types/router'
  import type { FormItem } from '@/components/core/forms/freesia-form/index.vue'
  import FreesiaForm from '@/components/core/forms/freesia-form/index.vue'
  import FreesiaIconPicker from '@/components/core/forms/freesia-icon-picker/index.vue'
  import { useWindowSize } from '@vueuse/core'
  import { useI18n } from 'vue-i18n'

  const { width } = useWindowSize()
  const { t } = useI18n()

  /**
   * 创建带 tooltip 的表单标签
   * @param label 标签文本
   * @param tooltip 提示文本
   * @returns 渲染函数
   */
  const createLabelTooltip = (label: string, tooltip: string) => {
    return () =>
      h('span', { class: 'flex items-center' }, [
        h('span', label),
        h(
          ElTooltip,
          {
            content: tooltip,
            placement: 'top'
          },
          () => h(ElIcon, { class: 'ml-0.5 cursor-help' }, () => h(QuestionFilled))
        )
      ])
  }

  export interface MenuFormData {
    parentId: string
    menuType: MenuNodeType
    name: string
    titleI18n: Record<string, string>
    path: string
    label: string
    menuAuthMark: string
    component: string
    icon: string
    isEnable: boolean
    sort: number
    keepAlive: boolean
    isHide: boolean
    isHideTab: boolean
    link: string
    isIframe: boolean
    showBadge: boolean
    showTextBadge: string
    fixedTab: boolean
    activePath: string
    isFullPage: boolean
    authName: string
    authLabel: string
    authSort: number
  }

  interface Props {
    visible: boolean
    editData?: AppRouteRecord | null
    parentData?: AppRouteRecord | null
    saving?: boolean
  }

  interface Emits {
    (e: 'update:visible', value: boolean): void
    (e: 'submit', data: MenuFormData, initial?: MenuFormData): void
  }

  const props = withDefaults(defineProps<Props>(), {
    visible: false,
    saving: false
  })

  const emit = defineEmits<Emits>()

  const formRef = ref()
  const isEdit = computed(() => Boolean(props.editData))
  const availableTypes = computed<MenuNodeType[]>(() =>
    props.parentData || isEdit.value ? ['menu', 'directory', 'button'] : ['menu', 'directory']
  )

  const form = reactive<MenuFormData>({
    parentId: '',
    menuType: 'menu',
    name: '',
    titleI18n: {},
    path: '',
    label: '',
    menuAuthMark: '',
    component: '',
    icon: '',
    isEnable: true,
    sort: 1,
    keepAlive: true,
    isHide: false,
    isHideTab: false,
    link: '',
    isIframe: false,
    showBadge: false,
    showTextBadge: '',
    fixedTab: false,
    activePath: '',
    isFullPage: false,
    authName: '',
    authLabel: '',
    authSort: 1
  })

  const typeName = computed(() => t(`pages.system.menu.types.${form.menuType}`))
  const rules = computed<FormRules>(() => ({
    name: [
      {
        required: true,
        message: t('pages.system.menu.dialog.validation.nameRequired', { type: typeName.value }),
        trigger: 'blur'
      },
      {
        min: 2,
        max: 120,
        message: t('pages.system.menu.dialog.validation.nameLength', { type: typeName.value }),
        trigger: 'blur'
      }
    ],
    path: [
      {
        required: true,
        message: t('pages.system.menu.dialog.validation.pathRequired', { type: typeName.value }),
        trigger: 'blur'
      }
    ],
    label: [
      {
        required: true,
        message: t('pages.system.menu.dialog.validation.labelRequired'),
        trigger: 'blur'
      }
    ],
    authName: [
      {
        required: true,
        message: t('pages.system.menu.dialog.validation.authNameRequired'),
        trigger: 'blur'
      }
    ],
    authLabel: [
      {
        required: true,
        message: t('pages.system.menu.dialog.validation.authLabelRequired'),
        trigger: 'blur'
      }
    ]
  }))

  /**
   * 表单项配置
   */
  const formItems = computed<FormItem[]>(() => {
    const baseItems: FormItem[] = [
      { label: t('pages.system.menu.dialog.fields.menuType'), key: 'menuType', span: 24 }
    ]

    // Switch 组件的 span：小屏幕 12，大屏幕 6
    const switchSpan = width.value < 640 ? 12 : 6
    const switchLabelWidth = width.value < 640 ? '82px' : undefined

    if (form.menuType !== 'button') {
      return [
        ...baseItems,
        {
          label: t('pages.system.menu.dialog.fields.name', { type: typeName.value }),
          key: 'name'
        },
        {
          label: createLabelTooltip(
            t('pages.system.menu.dialog.fields.path'),
            t('pages.system.menu.dialog.tooltips.path')
          ),
          key: 'path',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.path') }
        },
        {
          label: t('pages.system.menu.dialog.fields.label'),
          key: 'label',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.label') }
        },
        {
          label: createLabelTooltip(
            t('pages.system.menu.dialog.fields.menuAuthMark'),
            t('pages.system.menu.dialog.tooltips.menuAuthMark')
          ),
          key: 'menuAuthMark',
          type: 'input',
          span: width.value > 640 ? 12 : 24,
          props: { placeholder: t('pages.system.menu.dialog.placeholders.menuAuthMark') }
        },
        {
          label: createLabelTooltip(
            t('pages.system.menu.dialog.fields.component'),
            t('pages.system.menu.dialog.tooltips.component')
          ),
          key: 'component',
          hidden: form.menuType === 'directory' && !isEdit.value,
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.component') }
        },
        {
          label: createLabelTooltip(
            t('pages.system.menu.dialog.fields.icon'),
            t('pages.system.menu.dialog.tooltips.icon')
          ),
          key: 'icon',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.icon') }
        },
        {
          label: t('pages.system.menu.dialog.fields.sort', { type: typeName.value }),
          key: 'sort',
          type: 'number',
          props: { min: 1, controlsPosition: 'right', style: { width: '100%' } }
        },
        {
          label: t('pages.system.menu.dialog.fields.link'),
          key: 'link',
          hidden: form.menuType === 'directory',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.link') }
        },
        {
          label: t('pages.system.menu.dialog.fields.showTextBadge'),
          key: 'showTextBadge',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.showTextBadge') }
        },
        {
          label: createLabelTooltip(
            t('pages.system.menu.dialog.fields.activePath'),
            t('pages.system.menu.dialog.tooltips.activePath')
          ),
          key: 'activePath',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.activePath') }
        },
        {
          label: t('pages.system.menu.dialog.fields.isEnable'),
          key: 'isEnable',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.keepAlive'),
          key: 'keepAlive',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.isHide'),
          key: 'isHide',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.isIframe'),
          key: 'isIframe',
          hidden: form.menuType === 'directory',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.showBadge'),
          key: 'showBadge',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.fixedTab'),
          key: 'fixedTab',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.isHideTab'),
          key: 'isHideTab',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        },
        {
          label: t('pages.system.menu.dialog.fields.isFullPage'),
          key: 'isFullPage',
          type: 'switch',
          labelWidth: switchLabelWidth,
          span: switchSpan
        }
      ]
    } else {
      return [
        ...baseItems,
        {
          label: t('pages.system.menu.dialog.fields.authName'),
          key: 'authName'
        },
        {
          label: t('pages.system.menu.dialog.fields.authLabel'),
          key: 'authLabel',
          type: 'input',
          props: { placeholder: t('pages.system.menu.dialog.placeholders.authLabel') }
        },
        {
          label: t('pages.system.menu.dialog.fields.authSort'),
          key: 'authSort',
          type: 'number',
          props: { min: 1, controlsPosition: 'right', style: { width: '100%' } }
        }
      ]
    }
  })

  const dialogTitle = computed(() => {
    if (props.parentData) return t('pages.system.menu.actions.addChild')
    const action = isEdit.value ? 'edit' : 'create'
    return t(`pages.system.menu.actions.${action}.${form.menuType}`)
  })

  /**
   * 重置表单数据
   */
  const resetForm = (): void => {
    formRef.value?.reset()
    form.titleI18n = {}
    form.parentId = ''
    form.menuType = 'menu'
  }

  /**
   * 加载表单数据（编辑模式）
   */
  let initial: MenuFormData | undefined
  const loadFormData = (): void => {
    if (!props.editData) return

    const row = props.editData
    form.titleI18n = { ...row.meta.titleI18n }
    form.parentId = row.parentId || ''
    if (form.menuType !== 'button') {
      form.name = row.meta.title || ''
      form.path = row.path || ''
      form.label = String(row.name ?? '')
      form.menuAuthMark = row.meta?.authMark || ''
      form.component = typeof row.component === 'string' ? row.component : ''
      form.icon = row.meta?.icon || ''
      form.sort = row.meta?.sort ?? 1
      form.keepAlive = row.meta?.keepAlive ?? false
      form.isHide = row.meta?.isHide ?? false
      form.isHideTab = row.meta?.isHideTab ?? false
      form.isEnable = row.meta?.isEnable ?? true
      form.link = row.meta?.link || ''
      form.isIframe = row.meta?.isIframe ?? false
      form.showBadge = row.meta?.showBadge ?? false
      form.showTextBadge = row.meta?.showTextBadge || ''
      form.fixedTab = row.meta?.fixedTab ?? false
      form.activePath = row.meta?.activePath || ''
      form.isFullPage = row.meta?.isFullPage ?? false
    } else {
      form.authName = row.meta.title || ''
      form.authLabel = row.meta.authMark || ''
      form.authSort = row.meta.sort ?? 1
      form.isEnable = row.meta.isEnable ?? true
    }
    initial = { ...form, titleI18n: { ...form.titleI18n } }
  }

  /**
   * 提交表单
   */
  const handleSubmit = async (): Promise<void> => {
    if (!formRef.value) return

    if (!(await formRef.value.validate().catch(() => false))) return
    if (
      form.menuType === 'menu' &&
      !props.editData?.redirect &&
      !form.link?.trim() &&
      (!form.component?.trim() || form.component.trim() === '/index/index')
    ) {
      ElMessage.error(t('pages.system.menu.dialog.validation.destinationRequired'))
      return
    }
    // Never send a previous page draft's destination when creating a directory.
    if (form.menuType === 'directory' && !isEdit.value) {
      emit('submit', { ...form, component: '', link: '', isIframe: false })
      return
    }
    emit('submit', { ...form }, initial)
  }

  /**
   * 取消操作
   */
  const handleCancel = (): void => {
    emit('update:visible', false)
  }

  /**
   * 监听对话框显示状态
   */
  watch(
    () => props.visible,
    (newVal) => {
      if (newVal) {
        initial = undefined
        form.menuType = props.editData
          ? menuNodeType(props.editData)
          : props.parentData
            ? 'button'
            : 'menu'
        form.parentId = props.parentData?.id || ''
        if (props.editData) nextTick(loadFormData)
      }
    }
  )

  watch(
    () => form.menuType,
    () => formRef.value?.ref?.clearValidate(),
    { flush: 'post' }
  )

  // An empty link must not leave a stale iframe selection in the existing form.
  watch(
    () => form.link,
    (link) => {
      if (!link?.trim()) form.isIframe = false
    }
  )
</script>
