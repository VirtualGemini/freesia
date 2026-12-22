<template>
  <ElButton @click="open" v-ripple
    ><FreesiaSvgIcon icon="ri:archive-line" class="mr-1" />{{ label('action') }}</ElButton
  >
  <ElDialog
    v-model="visible"
    :title="t('pages.system.log.archive.title', { kind: t(`menus.log.${kind}`) })"
    width="min(500px, 92vw)"
    align-center
    append-to-body
    destroy-on-close
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    :before-close="(done) => !saving && done()"
  >
    <ElForm label-position="top" :inert="saving || undefined" :aria-busy="saving">
      <ElFormItem :label="label('rangeUtc')">
        <ElDatePicker
          v-model="range"
          type="daterange"
          value-format="YYYY-MM-DD"
          :disabled-date="disableDate"
          :clearable="false"
          :range-separator="t('pages.system.log.common.search.rangeSeparator')"
          style="width: 100%"
          @change="estimate"
        />
      </ElFormItem>
      <p class="mb-4 text-sm text-g-500">{{ label('note') }}</p>
      <p v-if="loading" role="status">{{ t('common.loading') }}</p>
      <template v-else-if="preview?.destination">
        <ElDescriptions :column="1" label-width="120px">
          <ElDescriptionsItem :label="label('destination')">
            {{ preview.destination.name }}
          </ElDescriptionsItem>
          <ElDescriptionsItem :label="label('count')">
            {{ preview.count }}
          </ElDescriptionsItem>
        </ElDescriptions>
        <p v-if="preview.busy || !preview.count">{{ label(preview.busy ? 'busy' : 'empty') }}</p>
      </template>
      <p v-else-if="preview"
        >{{ label(preview.configured ? 'unavailable' : 'missing') }}
        <ElButton v-if="hasAuth('settings:log:query')" link type="primary" @click="configure">{{
          label('configure')
        }}</ElButton>
        <span v-else>{{ label('contact') }}</span>
      </p>
      <ElButton v-else link type="primary" @click="estimate">{{ label('reload') }}</ElButton>
    </ElForm>
    <template #footer>
      <ElButton :disabled="saving" @click="visible = false">{{ t('common.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="!ready" :aria-busy="saving" @click="submit">{{
        label('submit')
      }}</ElButton>
    </template>
  </ElDialog>
</template>
<script setup lang="ts">
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { useAuth } from '@/hooks/core/useAuth'
  import type { LogKind } from '@/api/log'
  import { previewArchive, createArchive, type ArchivePreview } from '@/api/log-archive'
  const { kind } = defineProps<{ kind: LogKind }>()
  const { hasAuth } = useAuth()
  const { t } = useI18n()
  const router = useRouter()
  const label = (key: string) => t(`pages.system.log.archive.${key}`)
  const visible = ref(false)
  const loading = ref(false)
  const saving = ref(false)
  const range = ref<[string, string]>(['', ''])
  const preview = ref<ArchivePreview>()
  const ready = computed(
    () =>
      !saving.value &&
      !loading.value &&
      preview.value?.destination &&
      !preview.value.busy &&
      preview.value.count > 0
  )
  const date = (ms: number) => new Date(ms).toISOString().slice(0, 10)
  const disableDate = (day: Date) =>
    date(Date.UTC(day.getFullYear(), day.getMonth(), day.getDate())) >= date(Date.now())
  let requestId = 0
  function open() {
    const now = new Date(),
      year = now.getUTCFullYear(),
      month = now.getUTCMonth()
    range.value = [date(Date.UTC(year, month - 1, 1)), date(Date.UTC(year, month, 0))]
    visible.value = true
    void estimate()
  }
  function configure() {
    visible.value = false
    void router.push('/config/log-settings')
  }
  function period() {
    return { kind, from: range.value[0], to: range.value[1] }
  }
  async function estimate() {
    const id = ++requestId
    preview.value = undefined
    loading.value = true
    const result = await previewArchive(period()).catch(() => undefined)
    if (requestId === id) {
      preview.value = result
      loading.value = false
    }
  }
  async function submit() {
    if (!ready.value || !preview.value?.destination) return
    saving.value = true
    try {
      await createArchive({ ...period(), configId: preview.value.destination.id })
      visible.value = false
      ElMessage.success(label('queued'))
    } catch {
      void estimate()
    } finally {
      saving.value = false
    }
  }
  onDeactivated(() => {
    visible.value = false
    requestId++
  })
</script>
