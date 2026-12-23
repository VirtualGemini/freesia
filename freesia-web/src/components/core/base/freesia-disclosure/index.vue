<template>
  <div>
    <button type="button" :aria-expanded="expanded" @click="expanded = !expanded">
      <slot name="summary" />
      <FreesiaSvgIcon class="toggle" icon="ri:arrow-right-s-line" />
    </button>
    <ElCollapseTransition>
      <div v-show="expanded" class="content"><slot /></div>
    </ElCollapseTransition>
  </div>
</template>

<script setup lang="ts">
  const props = defineProps<{ initialOpen?: boolean }>()
  const expanded = ref(props.initialOpen)
</script>

<style scoped>
  button {
    position: relative;
    display: block;
    width: 100%;
    padding-right: 24px;
    line-height: 22px;
    color: var(--freesia-text-color);
    text-align: start;
    cursor: pointer;
  }

  .content {
    display: flow-root;
  }

  .toggle {
    position: absolute;
    top: 3px;
    right: 0;
    font-size: 18px;
    color: var(--el-text-color-secondary);
    transition: transform var(--freesia-expand);
  }

  button[aria-expanded='true'] .toggle {
    transform: rotate(90deg);
  }
</style>
