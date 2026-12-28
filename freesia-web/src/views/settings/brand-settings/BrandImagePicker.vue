<template>
  <input
    ref="input"
    hidden
    type="file"
    accept="image/png,image/webp,image/svg+xml"
    :aria-label="title"
    :disabled="busy"
    @change="select"
  />
  <ElButton :disabled="busy" :aria-busy="decoding" @click="input?.click()">
    {{ t('brand.upload') }}
  </ElButton>
  <ElDialog
    v-model="visible"
    :title="title"
    width="min(584px, 94vw)"
    append-to-body
    destroy-on-close
    align-center
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    @closed="candidate = ''"
  >
    <div class="image-preview" :class="{ night: field.startsWith('dark') }">
      <img v-if="candidate" :src="candidate" :alt="title" class="size-full object-contain" />
    </div>
    <template #footer>
      <ElButton
        type="primary"
        plain
        class="mr-auto"
        :disabled="busy"
        :aria-busy="decoding"
        @click="input?.click()"
      >
        {{ t('brand.upload') }}
      </ElButton>
      <ElButton @click="visible = false">{{ t('common.cancel') }}</ElButton>
      <ElButton type="primary" :disabled="busy || !candidate" @click="confirm">
        {{ t('common.confirmAction') }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { rasterize } from './image'

  const props = defineProps<{ field: string; disabled: boolean }>()
  const model = defineModel<string>({ required: true })
  const { t } = useI18n()
  const title = computed(() => t('brand.' + props.field))
  const input = ref<HTMLInputElement>()
  const visible = ref(false)
  const decoding = ref(false)
  const busy = computed(() => decoding.value || props.disabled)
  const candidate = ref('')

  async function select() {
    const element = input.value
    const file = element?.files?.[0]
    if (!element || !file || busy.value) return
    element.value = ''
    const replacing = visible.value
    const original = model.value
    decoding.value = true
    try {
      const png = await rasterize(file)
      if (
        !element.isConnected ||
        props.disabled ||
        model.value !== original ||
        (replacing && !visible.value)
      )
        return
      candidate.value = png
      visible.value = true
    } catch {
      ElMessage.warning(t('brand.invalidImage'))
    } finally {
      decoding.value = false
    }
  }

  function confirm() {
    if (busy.value || !candidate.value) return
    model.value = candidate.value
    visible.value = false
  }
</script>

<style scoped>
  .image-preview {
    height: min(400px, 52dvh);
    padding: 16px;
    background: #f7f8fa;
    border-radius: var(--el-border-radius-base);
  }

  .night {
    background: #20212a;
  }
</style>
