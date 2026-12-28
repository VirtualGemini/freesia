<template>
  <ElDropdown
    popper-class="langDropDownStyle"
    :aria-busy="saving"
    @visible-change="onVisible"
    @command="select"
  >
    <slot />
    <template #dropdown>
      <ElDropdownMenu v-spring="'.el-dropdown-menu__item'" data-language-static>
        <div v-for="item in languageOptions" :key="item.value" class="lang-btn-item">
          <ElDropdownItem :command="item.value" :aria-current="selected === item.value">
            <span class="menu-txt flex-1">{{ item.label }}</span>
            <FreesiaSvgIcon v-if="selected === item.value" icon="ri:check-fill" />
          </ElDropdownItem>
        </div>
      </ElDropdownMenu>
    </template>
  </ElDropdown>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { languageOptions } from '@/locales'
  import type { LanguageEnum } from '@/enums/appEnum'

  const props = defineProps<{ saving?: boolean; language?: string }>()
  const emit = defineEmits<{ select: [language: LanguageEnum] }>()
  const { locale } = useI18n()
  // Keep the check mark still while the previous menu is closing.
  const selected = ref(locale.value)
  function onVisible(visible: boolean) {
    if (visible) selected.value = props.language ?? locale.value
  }
  function select(language: LanguageEnum) {
    if (!props.saving) emit('select', language)
  }
</script>
