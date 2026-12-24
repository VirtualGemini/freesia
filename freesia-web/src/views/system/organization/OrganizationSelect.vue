<template>
  <ElTooltip v-bind="overflowTooltipOptions" :content="path" :disabled="!path || open">
    <div class="w-full min-w-0">
      <ElTreeSelect
        v-model="selection"
        :data="options"
        :loading="loading"
        :disabled="disabled"
        :clearable="!allowRoot"
        :value-on-clear="null"
        :default-expanded-keys="expanded"
        node-key="id"
        filterable
        check-strictly
        popper-class="organization-options"
        @visible-change="open = $event"
      >
        <template #default="{ data }">
          <span class="flex min-w-0 items-center gap-2">
            <span class="truncate">{{ data.name }}</span>
            <span v-if="data.code" class="truncate text-xs text-g-500">{{ data.code }}</span>
          </span>
        </template>
      </ElTreeSelect>
    </div>
  </ElTooltip>
</template>

<script setup lang="ts">
  import type { Organization } from '@/api/organization'
  import { overflowTooltipOptions } from '@/components/core/base/freesia-overflow-tooltip/index.vue'
  import { organizationPath } from './organization-path'

  const selection = defineModel<string | null>({ required: true })
  const props = defineProps<{
    nodes: Organization[]
    current?: { organizationId?: string | null; organizationName?: string | null }
    disabled?: boolean
    loading?: boolean
    allowRoot?: boolean
    exclude?: string
  }>()
  const open = ref(false)
  const ancestors = computed(() => organizationPath(props.nodes, selection.value))
  const path = computed(() => ancestors.value.map((node) => node.name).join(' / '))
  const expanded = computed(() => [
    ...props.nodes.filter((node) => node.root).map((node) => node.id),
    ...ancestors.value.slice(0, -1).map((node) => node.id)
  ])
  interface Option {
    id: string
    name: string
    code?: string
    label: string
    disabled: boolean
    children: Option[]
  }
  function option(node: Organization): Option {
    return {
      id: node.id,
      name: node.name,
      code: node.code,
      label: node.code ? `${node.name} (${node.code})` : node.name,
      disabled: (!props.allowRoot && node.root) || node.id === props.exclude,
      children: (node.children ?? []).map(option)
    }
  }
  const options = computed(() => {
    const items = props.nodes.map(option)
    const id = props.current?.organizationId
    if (id && !organizationPath(props.nodes, id).length) {
      const name = props.current?.organizationName || id
      items.unshift({ id, name, label: name, disabled: true, children: [] })
    }
    return items
  })
</script>

<style lang="scss">
  .organization-options {
    max-width: calc(100vw - 32px);

    .el-tree-node__children .el-tree-node__content::before {
      width: 1px;
      height: 100%;
      margin-right: -1px;
      pointer-events: none;
      content: '';
      background: var(--el-border-color-lighter);
      transform: translateX(-6px);
    }
  }
</style>
