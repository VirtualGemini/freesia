<template>
  <div v-spring.active class="mail-viewport-switch">
    <template v-for="(width, device) in PAPER_WIDTHS" :key="device">
      <button
        v-if="device === 'mobile' || availableWidth === undefined || width <= availableWidth"
        type="button"
        :class="{ 'is-active': viewport === device }"
        :title="t(`pages.config.mailTemplate.editor.${device}`)"
        :aria-label="t(`pages.config.mailTemplate.editor.${device}`)"
        :aria-pressed="viewport === device"
        @click="viewport = device"
      >
        <ElIcon>
          <Monitor v-if="device === 'desktop'" />
          <Cellphone v-else-if="device === 'tablet'" />
          <svg
            v-else
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <rect x="6" y="3.5" width="12" height="17" rx="2" />
            <path d="M9.5 6.5h5M12 17.5h.01" />
          </svg>
        </ElIcon>
      </button>
    </template>
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { ElIcon } from 'element-plus'
  import { Cellphone, Monitor } from '@element-plus/icons-vue'
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { PAPER_WIDTHS, type MailViewport } from '../editor-constants'

  defineProps<{ availableWidth?: number }>()
  const viewport = defineModel<MailViewport>({ required: true })
  const { t } = useI18n()
</script>

<style scoped lang="scss">
  .mail-viewport-switch {
    --spring-background: var(--el-color-primary-light-9);
    --spring-radius: 5px;

    display: flex;
    gap: 8px;
    align-items: center;
    transition: transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);

    button {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 32px;
      height: 32px;
      padding: 0;
      font-size: 16px;
      color: var(--el-text-color-regular);
      cursor: pointer;
      background: transparent;
      border: none;
      border-radius: 5px;
      transition: color 100ms ease-out;

      &.is-active {
        color: var(--el-color-primary);
      }
    }
  }
</style>
