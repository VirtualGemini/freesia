<template>
  <div class="freesia-full-height policy-settings-page">
    <ElCard class="freesia-table-card">
      <header class="border-b border-g-300 pb-3">
        <h1 class="text-xl font-medium leading-8 text-g-900">{{ t('menus.config.brand') }}</h1>
        <p class="mt-1 text-sm leading-6 text-g-600">{{ label('hint') }}</p>
      </header>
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
          <ElForm label-position="top" :inert="busy || undefined" :aria-busy="busy" @submit.prevent>
            <section
              v-for="(page, group) in sections"
              :key="group"
              class="border-b border-g-300 py-6"
            >
              <h2 class="text-base font-medium leading-6 text-g-900 mb-4">{{ label(group) }}</h2>
              <div class="brand-grid grid max-w-220 grid-cols-2 gap-x-5 max-md:grid-cols-1">
                <ElFormItem v-for="key in page.text" :key="key" :data-field="key">
                  <template #label>
                    <span class="inline-flex items-center gap-2">
                      {{ label(key) }}
                      <FreesiaLanguageMenu
                        v-if="shouldShowLanguage"
                        trigger="click"
                        :language="language(key)"
                        @select="languages[key] = $event"
                      >
                        <button type="button" class="inline-flex cursor-pointer" @click.prevent>
                          <ElTag size="small" effect="light">
                            {{
                              languageOptions.find((item) => item.value === language(key))?.label
                            }}
                            <FreesiaSvgIcon icon="ri:arrow-down-s-line" />
                          </ElTag>
                        </button>
                      </FreesiaLanguageMenu>
                    </span>
                  </template>
                  <ElInput
                    v-model="draft[field(key)]"
                    :readonly="!editable"
                    :maxlength="120"
                    :aria-label="label(key)"
                    :placeholder="placeholder(key)"
                    clearable
                  />
                </ElFormItem>
                <ElFormItem v-for="key in page.inputs" :key="key" :label="label(key)">
                  <ElInput
                    :disabled="!editable"
                    v-model="draft[key]"
                    clearable
                    :maxlength="
                      key === 'year' ? 4 : ['icp', 'police', 'copyright'].includes(key) ? 120 : 2048
                    "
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
                <ElFormItem v-for="key in page.images" :key="key" :label="label(key)">
                  <div class="flex flex-wrap items-center gap-2">
                    <div class="brand-art" :class="{ night: key.startsWith('dark') }">
                      <BrandIllustration
                        v-if="key === 'illustration' || key === 'darkIllustration'"
                        :draft="draft"
                        :dark="key === 'darkIllustration'"
                      />
                      <img
                        v-else
                        :src="
                          key === 'favicon'
                            ? brandFavicon(draft)
                            : brandImage('logo', key === 'darkLogo', draft)
                        "
                        :alt="label(key)"
                        class="size-full object-contain"
                      />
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
              </div>
            </section>
          </ElForm>
          <ElAlert v-if="stale" type="warning" :closable="false" :title="label('stale')">
            <ElButton :disabled="busy" @click="reload">{{ label('retry') }}</ElButton>
          </ElAlert>
          <div class="brand-actions flex flex-wrap items-center gap-2 py-4">
            <ElButton :disabled="busy" @click="preview = true">{{ label('preview') }}</ElButton>
            <template v-if="editable">
              <ElButton :disabled="busy" @click="reset">{{ label('reset') }}</ElButton>
              <ElButton
                type="primary"
                :disabled="busy || stale || !pending"
                :aria-busy="saving"
                @click="save"
                >{{ label('save') }}</ElButton
              >
            </template>
          </div>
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
  import { brandFavicon, brandImage, defaults, published, type BrandValues } from '@/config/product'
  import { sections, colors, changes, draftFrom, valid } from './draft'
  import { useHeaderBar } from '@/hooks/core/useHeaderBar'
  import { languageOptions } from '@/locales'
  import FreesiaLanguageMenu from '@/components/core/layouts/freesia-language-menu/index.vue'
  import { rasterize } from './image'
  import BrandIllustration from './BrandIllustration.vue'
  import BrandPreview from './BrandPreview.vue'

  defineOptions({ name: 'BrandSettings' })
  const { t, locale } = useI18n()
  const { shouldShowLanguage } = useHeaderBar()
  const languages = ref<Record<string, string>>({})
  const language = (key: string) => languages.value[key] || locale.value
  const field = (key: string) => key + (language(key) === 'en' ? 'En' : 'Zh')
  watch([locale, shouldShowLanguage], () => {
    languages.value = {}
  })
  const label = (key: string) => t('brand.' + key)
  const { hasAuth } = useAuth()
  const readable = computed(() => hasAuth('settings:brand:query'))
  const editable = computed(() => readable.value && hasAuth('settings:brand:update'))
  const snapshot = shallowRef<BrandSnapshot>()
  const draft = ref<BrandValues>({})
  const baseline = shallowRef<BrandValues>({})
  const pending = computed(
    () => snapshot.value && changes(draft.value, baseline.value, snapshot.value.values)
  )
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
      return t(
        'login.leftView.' + (key === 'headline' ? 'title' : 'subTitle'),
        {},
        { locale: language(key) }
      )
    return defaults[key] || label('optional')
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
      draft.value = draftFrom(result.values)
      baseline.value = { ...draft.value }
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
    try {
      await confirmAction(label('confirmReset'), label('reset'), {
        confirmButtonText: t('common.confirmAction'),
        cancelButtonText: t('common.cancel')
      })
    } catch {
      return
    }
    if (editable.value) draft.value = draftFrom({})
  }
  async function save() {
    const previous = snapshot.value
    if (!previous || !editable.value || busy.value || stale.value) return
    const patch = pending.value
    if (!patch) return
    if (Object.entries(patch.fields).some(([key, value]) => !valid(key, value)))
      return ElMessage.warning(label('invalid'))
    saving.value = true
    try {
      const saved = await saveBrand(previous.revision, patch.fields, patch.images)
      if (previous !== snapshot.value) return
      snapshot.value = saved
      published.value = saved.values
      // Keep the rendered form and decoded upload previews in place on success.
      for (const key of Object.keys(patch.fields)) draft.value[key] = patch.fields[key]
      baseline.value = { ...draft.value }
      ElMessage.success(label('saved'))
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
  .brand-grid :deep(.el-form-item) {
    min-width: 0;
    margin-bottom: 16px;
  }

  .brand-grid :deep(.el-form-item__label) {
    margin-bottom: 6px;
    font-size: 14px;
    font-weight: 500;
    line-height: 20px;
    color: var(--freesia-text-color);
  }

  .brand-grid :deep(.el-tag__content) {
    display: inline-flex;
    gap: 2px;
    align-items: center;
  }

  .brand-actions :deep(.el-button + .el-button),
  .brand-grid :deep(.el-button + .el-button) {
    margin-left: 0;
  }

  .brand-art {
    display: grid;
    grid-template: minmax(0, 1fr) / minmax(0, 1fr);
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
