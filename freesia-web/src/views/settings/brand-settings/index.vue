<template>
  <div class="freesia-full-height policy-settings-page">
    <ElCard class="freesia-table-card">
      <div class="page-header">
        <h2 class="page-title">{{ t('menus.config.brand') }}</h2>
        <p class="page-desc">{{ label('hint') }}</p>
      </div>
      <div v-stable-loading="loading" class="vs-list" :aria-busy="loading">
        <ElAlert
          v-if="failed && !snapshot"
          type="error"
          :closable="false"
          :title="label('loadFailed')"
        >
          <ElButton @click="load">{{ label('retry') }}</ElButton>
        </ElAlert>
        <div v-if="snapshot" class="freesia-data-enter">
          <ElAlert v-if="stale" type="warning" :closable="false" :title="label('stale')">
            <ElButton :disabled="busy" @click="reload">{{ label('retry') }}</ElButton>
          </ElAlert>
          <ElTabs v-model="section">
            <ElTabPane
              v-for="(_, key) in tabs"
              :key="key"
              :label="label(key)"
              :name="key"
              :disabled="busy"
            />
          </ElTabs>
          <div class="brand-actions">
            <ElButton :disabled="busy" @click="preview = true">{{ label('preview') }}</ElButton>
            <template v-if="editable">
              <ElButton :disabled="busy" @click="reset">{{ label('reset') }}</ElButton>
              <ElButton
                type="primary"
                :disabled="busy || stale"
                :aria-busy="saving"
                @click="save"
                >{{ label('save') }}</ElButton
              >
            </template>
          </div>
          <ElForm label-position="top" :disabled="busy" class="brand-grid" :key="section">
            <ElFormItem v-for="key in page.text" :key="key" :label="label(key)">
              <LocalizedField
                :readonly="!editable"
                v-model="draft[key]"
                :translations="{ zh: draft[key + 'Zh'], en: draft[key + 'En'] }"
                :placeholder="placeholder(key)"
                @update:translations="setTranslations(key, $event)"
              />
            </ElFormItem>
            <ElFormItem v-for="key in page.inputs" :key="key" :label="label(key)">
              <ElInput
                :disabled="!editable"
                v-model="draft[key]"
                clearable
                :maxlength="key === 'year' ? 4 : ['icp', 'police'].includes(key) ? 120 : 2048"
                :placeholder="label('optional')"
              />
            </ElFormItem>
            <ElFormItem v-for="key in page.switches" :key="key" :label="label(key)">
              <ElSwitch
                :disabled="!editable"
                v-model="draft[key]"
                active-value="true"
                inactive-value="false"
                :aria-label="label(key)"
              />
            </ElFormItem>
            <ElFormItem v-for="key in page.colors" :key="key" :label="label(key)">
              <ElColorPicker
                :disabled="!editable"
                color-format="hex"
                :model-value="draft[key] || colors[key]"
                :aria-label="label(key)"
                @change="draft[key] = $event || ''"
              />
              <span class="ml-2 font-mono">{{ draft[key] || colors[key] }}</span>
            </ElFormItem>
            <p v-if="page.images.length" class="col-span-full text-sm text-g-600">{{
              label('imageHint')
            }}</p>
            <ElFormItem v-for="key in page.images" :key="key" :label="label(key)">
              <div class="flex flex-wrap items-center gap-2">
                <div class="brand-art" :class="{ night: key.startsWith('dark') }">
                  <img
                    v-if="imageFor(key)"
                    :src="imageFor(key)"
                    :alt="label(key)"
                    class="size-full object-contain"
                  />
                  <FreesiaSvgIcon v-else icon="ri:image-line" class="text-2xl text-g-500" />
                </div>
                <template v-if="editable">
                  <input
                    :ref="(el) => bindInput(key, el)"
                    hidden
                    type="file"
                    accept="image/png,image/webp,image/svg+xml"
                    :aria-label="label(key)"
                    @change="upload(key, $event)"
                  />
                  <ElButton @click="inputs.get(key)?.click()">{{ label('upload') }}</ElButton>
                  <ElButton v-if="draft[key]" @click="draft[key] = ''">{{
                    label('remove')
                  }}</ElButton>
                </template>
              </div>
            </ElFormItem>
          </ElForm>
          <BrandPreview v-model="preview" :draft="draft" />
        </div>
      </div>
    </ElCard>
  </div>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { useAuth } from '@/hooks/core/useAuth'
  import { isHttpError } from '@/utils/http/error'
  import { confirmAction } from '@/utils/ui/confirm'
  import { fetchBrand, saveBrand, type BrandSnapshot } from '@/api/brand'
  import { brandImage, defaults, published, type BrandValues } from '@/config/product'
  import { tabs, colors, initial, valid, sectionFields, type Section } from './draft'
  import { rasterize } from './image'
  import BrandPreview from './BrandPreview.vue'

  defineOptions({ name: 'BrandSettings' })
  const { t } = useI18n()
  const label = (key: string) => t('brand.' + key)
  const { hasAuth } = useAuth()
  const readable = computed(() => hasAuth('settings:brand:query'))
  const editable = computed(() => readable.value && hasAuth('settings:brand:update'))
  const section = ref<Section>('basic')
  const page = computed(() => tabs[section.value])
  const snapshot = shallowRef<BrandSnapshot>()
  const draft = ref<BrandValues>({})
  const loading = ref(false)
  const failed = ref(false)
  const stale = ref(false)
  const saving = ref(false)
  const importing = ref(false)
  const busy = computed(() => loading.value || saving.value || importing.value)
  const preview = ref(false)
  let generation = 0
  function placeholder(key: string) {
    if (key === 'headline' || key === 'subtitle')
      return t('login.leftView.' + (key === 'headline' ? 'title' : 'subTitle'))
    return defaults[key] || label('optional')
  }
  function setTranslations(key: string, values: BrandValues) {
    draft.value[key + 'Zh'] = values.zh ?? ''
    draft.value[key + 'En'] = values.en ?? ''
  }
  function imageFor(key: string) {
    if (key === 'favicon')
      return brandImage(key, false, draft.value) || brandImage('logo', false, draft.value)
    return brandImage(
      key.toLowerCase().includes('logo') ? 'logo' : 'illustration',
      key.startsWith('dark'),
      draft.value
    )
  }
  const inputs = new Map<string, HTMLInputElement>()
  function bindInput(key: string, element: unknown) {
    if (element instanceof HTMLInputElement) inputs.set(key, element)
    else inputs.delete(key)
  }
  async function upload(key: string, event: Event) {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    input.value = ''
    if (!file || !editable.value || busy.value) return
    const current = draft.value
    importing.value = true
    try {
      current[key] = await rasterize(file)
    } catch {
      ElMessage.warning(label('invalidImage'))
    } finally {
      importing.value = false
    }
  }
  function populate(key: Section, values: BrandValues) {
    for (const field of [...sectionFields(key), ...tabs[key].images])
      draft.value[field] = values[field] ?? initial(field)
  }
  async function load() {
    if (!readable.value || loading.value) return
    const id = ++generation
    loading.value = true
    failed.value = false
    try {
      const result = await fetchBrand()
      if (id !== generation) return
      stale.value = false
      snapshot.value = result
      published.value = result.values
      for (const key of Object.keys(tabs) as Section[]) populate(key, result.values)
    } catch {
      if (id === generation) failed.value = true
    } finally {
      if (id === generation) loading.value = false
    }
  }
  watch(
    readable,
    (allowed) => {
      generation++
      loading.value = false
      snapshot.value = undefined
      draft.value = {}
      preview.value = false
      if (allowed) void load()
    },
    { immediate: true }
  )
  async function reload() {
    try {
      await confirmAction(label('discard'), label('retry'), {
        confirmButtonText: t('common.confirmAction'),
        cancelButtonText: t('common.cancel')
      })
    } catch {
      return
    }
    await load()
  }
  async function reset() {
    const active = section.value
    try {
      await confirmAction(label('confirmReset'), label('reset'), {
        confirmButtonText: t('common.confirmAction'),
        cancelButtonText: t('common.cancel')
      })
    } catch {
      return
    }
    if (editable.value) populate(active, {})
  }
  async function save() {
    const previous = snapshot.value
    if (!previous || !editable.value || busy.value || stale.value) return
    const active = section.value
    const fields: BrandValues = {}
    const images: BrandValues = {}
    for (const key of sectionFields(active)) {
      const value = draft.value[key].trim()
      if (!valid(key, value)) return ElMessage.warning(label('invalid'))
      if (value !== (previous.values[key] ?? initial(key))) fields[key] = value
    }
    for (const key of tabs[active].images) {
      const image = draft.value[key]
      if (image !== (previous.values[key] ?? '')) images[key] = image.split(',')[1] ?? ''
    }
    if (!Object.keys(fields).length && !Object.keys(images).length) return
    saving.value = true
    try {
      const saved = await saveBrand(previous.revision, fields, images)
      if (previous !== snapshot.value) return
      snapshot.value = saved
      published.value = saved.values
      populate(active, saved.values)
      ElMessage.success(t('pages.settings.accessControl.saveSuccess'))
    } catch (error) {
      if (previous === snapshot.value && isHttpError(error) && error.code === 409)
        stale.value = true
    } finally {
      saving.value = false
    }
  }
</script>
<style scoped lang="scss" src="../policy-settings.scss"></style>
<style scoped lang="scss">
  .brand-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    justify-content: flex-end;
    margin: 4px 0 18px;
  }

  .brand-actions :deep(.el-button + .el-button),
  .brand-grid :deep(.el-button + .el-button) {
    margin-left: 0;
  }

  .brand-grid {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 360px), 1fr));
    gap: 6px 36px;
    max-width: 1060px;
  }

  .brand-art {
    display: grid;
    place-items: center;
    width: 96px;
    height: 68px;
    padding: 8px;
    background: #f7f8fa;
    border-radius: var(--el-border-radius-base);
  }

  .brand-art img {
    max-height: 52px;
  }

  .night {
    background: #20212a;
  }
</style>
