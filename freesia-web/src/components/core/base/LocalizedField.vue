<template>
  <div class="w-full">
    <div class="flex items-center gap-2">
      <ElInput :readonly="readonly" v-model="title" :placeholder="placeholder" :maxlength="120" />
      <ElButton link type="primary" :aria-expanded="expanded" @click="expanded = !expanded">
        {{ t('common.translations') }}
        <FreesiaSvgIcon :icon="expanded ? 'ri:arrow-up-s-line' : 'ri:arrow-down-s-line'" />
      </ElButton>
    </div>
    <ElCollapseTransition>
      <div v-show="expanded">
        <div v-for="lang in languageOptions" :key="lang.value" class="flex items-center gap-2 pt-2">
          <span class="shrink-0 text-g-600">{{ lang.label }}</span>
          <ElInput
            :readonly="readonly"
            :model-value="translations[lang.value]"
            :aria-label="lang.label"
            clearable
            :maxlength="120"
            :placeholder="title || placeholder"
            @update:model-value="translations = { ...translations, [lang.value]: $event }"
          />
        </div>
      </div>
    </ElCollapseTransition>
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { languageOptions } from '@/locales'

  defineProps<{ placeholder: string; readonly?: boolean }>()
  const title = defineModel<string>({ required: true })
  const translations = defineModel<Record<string, string>>('translations', { required: true })
  const { t } = useI18n()
  const expanded = ref(false)
</script>
