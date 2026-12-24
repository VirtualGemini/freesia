<template>
  <FreesiaDetailDrawer
    v-if="record"
    v-model:visible="visible"
    :title="resolveLabel(title)"
    :hero-icon="icon"
    :hero-title="heroTitle"
    :hero-title-prefix="heroTitlePrefix"
    :hero-subtitle="heroSubtitle"
    :first-tab="detailTabs[0]?.name || 'overview'"
    modal-class="log-drawer-modal"
    class="log-detail-drawer"
  >
    <template #status>
      <ElTag v-if="record.result != null" :type="resultTagType">{{ resultText }}</ElTag>
    </template>
    <ElTabPane
      v-for="tab in detailTabs"
      :key="tab.name"
      :label="resolveLabel(tab.label)"
      :name="tab.name"
    >
      <FreesiaDetailFields :fields="tab.rows" />
    </ElTabPane>
  </FreesiaDetailDrawer>
</template>

<script setup lang="ts">
  import FreesiaDetailDrawer from '@/components/core/layouts/freesia-detail-drawer/index.vue'
  import FreesiaDetailFields from '@/components/core/layouts/freesia-detail-drawer/FreesiaDetailFields.vue'
  import type { TagProps } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { formatFallback, getLogResultTagType, getResultLabelKey } from '../utils'
  import { formatDisplayTime } from '@/utils/time'

  export interface DetailField {
    label: string
    prop: string
    code?: boolean
    tag?: boolean
    full?: boolean
    section?: string
    time?: boolean
    formatter?: (record?: Record<string, unknown>) => string
    tagType?: (record?: Record<string, unknown>) => TagProps['type']
  }

  export interface DetailTab {
    name: string
    label: string
  }

  const visible = defineModel<boolean>('visible', { default: false })
  const { t, te, locale } = useI18n()

  const props = withDefaults(
    defineProps<{
      title: string
      record?: Record<string, unknown>
      fields: DetailField[]
      tabs?: DetailTab[]
      icon?: string
      heroTitleProp?: string
      heroTitleFormatter?: (record?: Record<string, unknown>) => string
      heroTitlePrefixProp?: string
      heroSubtitleProp?: string
    }>(),
    {
      heroTitleProp: 'username'
    }
  )

  const heroTitle = computed(() =>
    props.heroTitleFormatter
      ? props.heroTitleFormatter(props.record)
      : formatFallback(props.record?.[props.heroTitleProp])
  )
  const heroTitlePrefix = computed(() =>
    props.heroTitlePrefixProp ? formatFallback(props.record?.[props.heroTitlePrefixProp]) : ''
  )
  const heroSubtitle = computed(() =>
    props.heroSubtitleProp ? formatFallback(props.record?.[props.heroSubtitleProp]) : ''
  )
  const resultTagType = computed(() =>
    getLogResultTagType(props.record?.result as 0 | 1 | undefined)
  )
  const resultText = computed(() => t(getResultLabelKey(props.record?.result as 0 | 1 | undefined)))
  const tabDefinitions = computed<DetailTab[]>(() =>
    props.tabs?.length
      ? props.tabs
      : [
          { name: 'overview', label: 'pages.system.log.common.sections.overview' },
          { name: 'request', label: 'pages.system.log.common.sections.request' },
          { name: 'environment', label: 'pages.system.log.common.sections.environment' }
        ]
  )
  const detailTabs = computed(() =>
    tabDefinitions.value
      .map((tab) => ({
        ...tab,
        rows: props.fields
          .filter((field) =>
            tab.name === 'overview'
              ? !field.section || field.section === 'overview'
              : field.section === tab.name
          )
          .map((row) => ({
            label: resolveLabel(row.label),
            value: formatRow(row),
            full: row.full,
            id: row.prop === 'id' || row.prop.endsWith('Id'),
            code: row.code,
            tag: row.tag ? row.tagType?.(props.record) || 'info' : undefined
          }))
      }))
      .filter((tab) => tab.rows.length > 0)
  )
  function resolveLabel(label: string) {
    void locale.value
    return te(label) ? t(label) : label
  }

  function formatRow(row: DetailField) {
    if (row.formatter) return row.formatter(props.record)
    if (row.time) {
      const value = props.record?.[row.prop]
      return formatDisplayTime(
        typeof value === 'string' || typeof value === 'number' || value instanceof Date
          ? value
          : null
      )
    }
    return formatFallback(props.record?.[row.prop])
  }
</script>
