<template>
  <div
    ref="root"
    role="group"
    class="el-tree rights-window"
    v-spring="'.el-tree-node__content'"
    :style="{ height: `${layout.height}px` }"
  >
    <div
      v-for="group in page"
      :key="group.key"
      :data-group="group.key"
      class="rights-group"
      :style="{
        top: `${group.top}px`,
        paddingInlineStart: `${Math.min(group.depth * 18, 120) + (group.actions ? 24 : 0)}px`
      }"
    >
      <div
        v-for="row in group.items"
        :key="row.id"
        class="el-tree-node"
        :class="{ 'permission-action': group.actions }"
      >
        <div class="el-tree-node__content" @click="toggle(row)">
          <button
            v-if="row.children?.length"
            type="button"
            :aria-label="label(row)"
            :aria-expanded="expanded.has(row.id)"
            @click.stop="toggle(row)"
          >
            <ElIcon class="el-tree-node__expand-icon" :class="{ expanded: expanded.has(row.id) }"
              ><CaretRight
            /></ElIcon>
          </button>
          <span v-else-if="!group.actions" class="leaf-space"></span>
          <ElCheckbox
            :model-value="checked.has(row.id) && !partial.has(row.id)"
            :indeterminate="partial.has(row.id)"
            :aria-label="label(row)"
            @click.stop
            @change="ids = checkBranch(row, Boolean($event), ids, index.parents, partial)"
          />
          <span class="el-tree-node__label">{{ label(row) }}</span>
        </div>
      </div>
    </div>
  </div>
</template>
<script setup lang="ts">
  import { CaretRight } from '@element-plus/icons-vue'
  import { useEventListener, useResizeObserver } from '@vueuse/core'
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { visibleRows } from '@/components/core/tables/freesia-tree-table/window'
  import { formatMenuTitle } from '@/utils/router'
  import { checkBranch, indexRights, partialRights, type Right } from './rights-tree'

  const props = defineProps<{ data: Right[]; defaultExpandAll?: boolean }>()
  const ids = defineModel<string[]>({ required: true })
  const index = computed(() => indexRights(props.data))
  const branches = computed(() =>
    index.value.nodes.filter((node) => node.children?.length).map((node) => node.id)
  )
  const expanded = shallowRef(new Set<string>(props.defaultExpandAll ? branches.value : []))
  const allOpen = computed(
    () => branches.value.length > 0 && branches.value.every((id) => expanded.value.has(id))
  )
  const checked = computed(() => new Set(ids.value))
  const partial = computed(() => partialRights(index.value.nodes, checked.value))
  const label = (row: Right) =>
    row.title ? formatMenuTitle(row.title, row.titleI18n ?? {}) : (row.name ?? '')
  function toggle(row: Right) {
    if (!row.children?.length) return
    const next = new Set(expanded.value)
    if (next.has(row.id)) next.delete(row.id)
    else next.add(row.id)
    expanded.value = next
  }
  function toggleExpansion() {
    expanded.value = new Set(allOpen.value ? [] : branches.value)
  }
  defineExpose({ allOpen, toggleExpansion })

  // Keep wrapped siblings together. Measure their real heights instead of assuming one action per row.
  const groups = computed(() => {
    const list: {
      key: string
      depth: number
      actions: boolean
      items: Right[]
      parent?: string
    }[] = []
    for (const { row, depth, parent } of visibleRows(props.data, expanded.value)) {
      const last = list.at(-1)
      const actions = row.menuType === 'button'
      if (actions && last?.actions && last.parent === parent && last.items.length < 32)
        last.items.push(row)
      else list.push({ key: row.id, depth, actions, items: [row], parent })
    }
    return list
  })
  const root = ref<HTMLElement>()
  const wrap = computed(() => root.value?.closest<HTMLElement>('.el-scrollbar__wrap'))
  const top = ref(0),
    height = ref(700)
  const sizes = shallowRef(new Map<string, number>())
  const layout = computed(() => {
    let offset = 0
    const rows = groups.value.map((group) => {
      const top = offset
      offset +=
        sizes.value.get(group.key) ?? (group.actions ? Math.ceil(group.items.length / 5) * 30 : 30)
      return { ...group, top, bottom: offset }
    })
    return { rows, height: offset }
  })
  const page = computed(() => {
    const start = Math.max(0, Math.min(top.value, layout.value.height - height.value))
    return layout.value.rows.filter(
      (group) => group.bottom > start - 100 && group.top < start + height.value + 100
    )
  })
  function measureViewport() {
    if (!wrap.value || !root.value || !wrap.value.clientHeight) return
    top.value = wrap.value.getBoundingClientRect().top - root.value.getBoundingClientRect().top
    height.value = wrap.value.clientHeight
  }
  useEventListener(wrap, 'scroll', measureViewport, { passive: true })
  useResizeObserver(wrap, () => {
    sizes.value = new Map()
    measureViewport()
  })
  useResizeObserver(root, measureViewport)
  const mountedGroups = shallowRef<HTMLElement[]>([])
  watch(
    [root, page],
    () => {
      mountedGroups.value = Array.from(
        root.value?.querySelectorAll<HTMLElement>('[data-group]') ?? []
      )
    },
    { flush: 'post' }
  )
  useResizeObserver(mountedGroups, (entries) => {
    let changed = false
    for (const entry of entries) {
      const el = entry.target as HTMLElement
      const id = el.dataset.group!
      if (el.offsetHeight && sizes.value.get(id) !== el.offsetHeight) {
        sizes.value.set(id, el.offsetHeight)
        changed = true
      }
    }
    if (changed) {
      const anchor = layout.value.rows.find((group) => group.bottom > top.value)
      const atEnd =
        wrap.value && wrap.value.scrollHeight - wrap.value.scrollTop - wrap.value.clientHeight < 2
      triggerRef(sizes)
      if (anchor && top.value > 0) {
        const offset = layout.value.rows.find((group) => group.key === anchor.key)!.top - anchor.top
        nextTick(() => {
          const viewport = wrap.value
          if (viewport)
            viewport.scrollTop = atEnd ? viewport.scrollHeight : viewport.scrollTop + offset
        })
      }
    }
  })
  watch(
    expanded,
    () => {
      measureViewport()
      if (!root.value || matchMedia('(prefers-reduced-motion: reduce)').matches) return
      root.value
        .getAnimations()
        .filter((a) => a.id === 'tree-reveal')
        .forEach((a) => a.cancel())
      root.value.animate([{ opacity: 0.78 }, { opacity: 1 }], {
        duration: 260,
        easing: 'ease-out',
        id: 'tree-reveal'
      })
    },
    { flush: 'post' }
  )
</script>
<style scoped>
  .rights-window {
    position: relative;
    width: 100%;
    overflow-anchor: none;
  }

  .rights-group {
    position: absolute;
    inset-inline: 0;
    display: flex;
    flex-wrap: wrap;
    column-gap: 20px;
  }

  .el-tree-node {
    min-width: 0;
    max-width: 100%;
  }

  .el-tree-node:not(.permission-action) {
    width: 100%;
  }

  .el-tree-node__content {
    height: auto;
    min-height: var(--el-tree-node-content-height);
  }

  .el-tree-node__label {
    overflow-wrap: anywhere;
    white-space: normal;
  }

  button,
  .leaf-space {
    display: inline-flex;
    flex: none;
    align-items: center;
    justify-content: center;
    width: 24px;
  }

  button {
    cursor: pointer;
  }

  .permission-action .el-tree-node__content {
    padding-inline: 8px;
    margin-inline: -8px;
  }
</style>
