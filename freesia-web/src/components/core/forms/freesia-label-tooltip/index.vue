<template>
  <span class="flex items-center">
    <span>{{ label }}</span>
    <ElTooltip v-bind="overflowTooltipOptions" :content="tooltip">
      <ElIcon class="ml-0.5 cursor-help text-[var(--el-text-color-secondary)]">
        <QuestionFilled />
      </ElIcon>
    </ElTooltip>
  </span>
</template>

<script setup lang="ts">
  import { QuestionFilled } from '@element-plus/icons-vue'
  import { overflowTooltipOptions } from '@/components/core/base/freesia-overflow-tooltip/index.vue'

  defineProps<{ label: string; tooltip: string }>()
</script>
