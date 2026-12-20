<template>
  <section class="freesia-icon-panel" @keydown.esc.stop="escape">
    <strong v-if="title">{{ title }}</strong>
    <span v-if="subtitle">{{ subtitle }}</span>
    <div class="freesia-icon-panel__search">
      <ElInput
        ref="input"
        v-model="keyword"
        clearable
        :placeholder="t('common.iconPicker.searchPlaceholder')"
        :aria-label="t('common.iconPicker.searchPlaceholder')"
        @keydown="onSearchKey"
      >
        <template #prefix><FreesiaSvgIcon icon="ri:search-line" /></template>
      </ElInput>
      <button
        type="button"
        class="freesia-icon-panel__close"
        :aria-label="t('common.cancel')"
        @click="emit('cancel')"
        ><FreesiaSvgIcon icon="ri:close-large-fill"
      /></button>
    </div>
    <div class="freesia-icon-panel__controls">
      <ElSelect
        v-model="category"
        :aria-label="t('common.iconPicker.category')"
        :empty-values="[null, undefined]"
        :teleported="false"
        :validate-event="false"
        @visible-change="categoryOpen = $event"
        @keydown.esc.capture="!categoryOpen && escape($event)"
      >
        <template #prefix><FreesiaSvgIcon icon="ri:layout-grid-line" /></template>
        <ElOption value="" :label="t('common.iconPicker.allCategories')" />
        <ElOption
          v-for="(_, key) in library?.categories"
          :key="key"
          :value="key"
          :label="categoryLabel(key)"
        />
      </ElSelect>
      <ElSegmented v-model="style" :options="styles" :aria-label="t('common.iconPicker.style')" />
    </div>
    <span v-if="library && modelValue && !selected" class="freesia-icon-panel__warning">{{
      t('common.iconPicker.unmatched')
    }}</span>
    <div class="freesia-icon-panel__info">
      <strong>{{
        keyword.trim()
          ? t('common.iconPicker.results')
          : category
            ? categoryLabel(category)
            : 'Remix Icon'
      }}</strong>
      <span aria-live="polite">{{
        library
          ? t('common.iconPicker.count', { count: results.length.toLocaleString(locale) })
          : ''
      }}</span>
    </div>
    <IconPickerGrid
      v-if="results.length"
      ref="grid"
      :entries="results"
      :selected="modelValue"
      :page-size="pageSize"
      @select="choose"
      @preview="preview = $event"
      @search="focusSearch"
    />
    <div v-else class="freesia-icon-panel__empty" role="status">
      <template v-if="failed"
        >{{ t('common.iconPicker.failed')
        }}<ElButton link type="primary" @click="load">{{
          t('common.iconPicker.retry')
        }}</ElButton></template
      >
      <template v-else-if="!library">{{ t('common.loading') }}</template>
      <template v-else
        ><FreesiaSvgIcon icon="ri:search-line" />{{ t('common.iconPicker.empty')
        }}<ElButton link type="primary" @click="reset">{{
          t('common.iconPicker.reset')
        }}</ElButton></template
      >
    </div>
    <footer>
      <FreesiaSvgIcon :icon="current?.id || 'ri:apps-2-line'" />
      <span :title="current?.id || modelValue">{{
        current?.id || modelValue || t('common.iconPicker.none')
      }}</span>
      <span v-if="current">{{ categoryLabel(current.category) }}</span>
    </footer>
  </section>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import type { InputInstance } from 'element-plus'
  import IconPickerGrid from './IconPickerGrid.vue'
  import type { Category, Entry, Style } from './icons'

  const props = defineProps<{
    modelValue?: string
    title?: string
    subtitle?: string
    icons?: readonly string[]
    pageSize?: number
  }>()
  const emit = defineEmits<{ select: [id: string]; cancel: [] }>()
  const { t, locale } = useI18n()
  const library = shallowRef<typeof import('./icons')>()
  const failed = ref(false)
  const input = ref<InputInstance>()
  const grid = ref<InstanceType<typeof IconPickerGrid>>()
  const keyword = ref('')
  const category = ref<Category | ''>('')
  const categoryOpen = ref(false)
  const style = ref<Style>('all')
  const preview = shallowRef<Entry>()
  const styles = computed(() =>
    ['all', 'line', 'fill'].map((value) => ({ value, label: t(`common.iconPicker.${value}`) }))
  )
  const entries = computed(() => {
    const catalog = library.value?.catalog ?? []
    if (!props.icons) return catalog
    const allowed = new Set(props.icons)
    return catalog.filter((entry) => allowed.has(entry.id))
  })
  const byId = computed(() => new Map(entries.value.map((entry) => [entry.id, entry])))
  const selected = computed(() => byId.value.get(props.modelValue ?? ''))
  const current = computed(() => preview.value ?? selected.value)
  const results = computed(
    () => library.value?.search(entries.value, keyword.value, category.value, style.value) ?? []
  )
  watch(results, () => {
    preview.value = undefined
  })
  function categoryLabel(key: Category) {
    return locale.value === 'zh' ? library.value?.categories[key] : key
  }
  async function load() {
    failed.value = false
    try {
      library.value = await import('./icons')
    } catch {
      failed.value = true
    }
  }
  function focusSearch() {
    input.value?.input?.focus({ preventScroll: true })
  }
  onMounted(() => {
    load()
    nextTick(focusSearch)
  })
  defineExpose({ focusSearch })
  function reset() {
    keyword.value = ''
    category.value = ''
    style.value = 'all'
    focusSearch()
  }
  function choose(entry: Entry) {
    if (byId.value.has(entry.id)) emit('select', entry.id)
  }
  function escape(event: KeyboardEvent) {
    if (!event.isComposing && event.keyCode !== 229) emit('cancel')
  }
  function onSearchKey(event: Event) {
    if (!(event instanceof KeyboardEvent)) return
    if (event.isComposing || event.keyCode === 229) return
    if (event.key === 'ArrowDown' || event.key === 'Enter') {
      event.preventDefault()
      if (event.key === 'ArrowDown') grid.value?.focus(0)
      else if (results.value[0]) choose(results.value[0])
    }
  }
</script>
