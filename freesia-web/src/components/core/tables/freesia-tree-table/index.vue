<template>
  <FreesiaTable
    v-if="!windowed"
    :columns="columns"
    :data="data"
    row-key="id"
    :stripe="false"
    :expand-row-keys="expandedKeys"
    @expand-change="onBranch"
  />
  <FreesiaTable
    v-else
    ref="table"
    class="windowed-tree"
    row-key="id"
    :stripe="false"
    :columns="displayColumns"
    :data="page"
    :style="spacers"
    @scroll="onScroll"
  />
</template>
<script setup lang="ts" generic="T extends TreeItem">
  import { ElIcon } from 'element-plus'
  import { ArrowRight } from '@element-plus/icons-vue'
  import { useResizeObserver } from '@vueuse/core'
  import type { ColumnOption } from '@/types'
  import FreesiaTable from '../freesia-table/index.vue'
  import { rowWindow, visibleRows, type TreeItem } from './window'

  const props = defineProps<{
    data: T[]
    columns: ColumnOption[]
    expandedKeys: string[]
    windowed: boolean
    onBranch: (row: T, expanded: boolean) => void
  }>()
  const table = ref<InstanceType<typeof FreesiaTable>>()
  const root = computed<HTMLElement | undefined>(() => table.value?.$el)
  const top = ref(0)
  const height = ref(640)
  const size = ref(49)
  const open = computed(() => new Set(props.expandedKeys))
  const rows = computed(() => visibleRows(props.data, open.value))
  const windowRange = computed(() =>
    rowWindow(rows.value.length, top.value, height.value, size.value)
  )
  const page = computed(() => {
    const { start, end } = windowRange.value
    // Never pass nested children to ElTable: its tree store would mount even hidden descendants.
    return rows.value.slice(start, end).map(({ row, depth }, offset) => ({
      ...row,
      children: undefined,
      depth,
      position: start + offset
    }))
  })
  const spacers = computed(() => ({
    '--tree-before': `${windowRange.value.before}px`,
    '--tree-after': `${windowRange.value.after}px`
  }))
  const wrap = computed(() =>
    root.value?.querySelector<HTMLElement>('.el-table__body-wrapper .el-scrollbar__wrap')
  )
  const firstRow = shallowRef<HTMLElement>()
  watch(
    [root, page],
    () => {
      firstRow.value = root.value?.querySelector<HTMLElement>('.el-table__body tr') ?? undefined
    },
    { flush: 'post' }
  )
  useResizeObserver(wrap, () => {
    if (wrap.value?.clientHeight) height.value = wrap.value.clientHeight
  })
  useResizeObserver(firstRow, () => {
    const measured = firstRow.value?.getBoundingClientRect().height
    if (measured && measured !== size.value) {
      const offset = top.value / size.value
      size.value = measured
      scrollTo(offset * measured)
    }
  })
  function scrollTo(offset: number) {
    top.value = Math.max(0, offset)
    nextTick(() => table.value?.elTableRef?.setScrollTop(top.value))
  }
  function onScroll(event: { scrollTop: number }) {
    if (Math.floor(top.value / size.value) !== Math.floor(event.scrollTop / size.value))
      top.value = event.scrollTop
  }
  watch(rows, (next, previous) => {
    if (!props.windowed || !top.value) return
    const offset = wrap.value?.scrollTop ?? top.value
    const anchor = previous[Math.floor(offset / size.value)]
    const ids = new Map(next.map((entry, i) => [entry.row.id, i]))
    let id = anchor?.row.id
    if (id && !ids.has(id)) {
      const parents = new Map(previous.map((entry) => [entry.row.id, entry.parent]))
      while (id && !ids.has(id)) id = parents.get(id)
    }
    scrollTo(id ? (ids.get(id) ?? 0) * size.value + (offset % size.value) : 0)
  })
  watch(
    () => props.windowed,
    () => {
      top.value = 0
    }
  )
  watch(
    () => props.expandedKeys,
    () => {
      const body = root.value?.querySelector('.el-table__body-wrapper')
      if (!body || matchMedia('(prefers-reduced-motion: reduce)').matches) return
      body
        .getAnimations()
        .filter((a) => a.id === 'tree-reveal')
        .forEach((a) => a.cancel())
      body.animate([{ opacity: 0.78 }, { opacity: 1 }], {
        duration: 260,
        easing: 'ease-out',
        id: 'tree-reveal'
      })
    },
    { flush: 'post' }
  )

  function prefix(row: T, depth: number, label: string) {
    const expanded = row.id && open.value.has(row.id)
    const indent = h('span', {
      class: 'el-table__indent',
      style: { paddingLeft: `${Math.min(depth * 16, 120)}px` }
    })
    const arrow = row.children?.length
      ? h(
          'button',
          {
            type: 'button',
            class: ['el-table__expand-icon', { 'el-table__expand-icon--expanded': expanded }],
            'aria-expanded': !!expanded,
            'aria-label': label,
            onClick: (event: MouseEvent) => {
              event.stopPropagation()
              props.onBranch(row, !expanded)
            }
          },
          [h(ElIcon, null, () => h(ArrowRight))]
        )
      : h('span', { class: 'el-table__placeholder' })
    return [indent, arrow]
  }
  const displayColumns = computed(() =>
    props.columns.map((col, i) => ({
      ...col,
      formatter: (item: (typeof page.value)[number]) => {
        const original = rows.value[item.position]?.row
        if (!original) return ''
        const content = col.formatter
          ? col.formatter(original)
          : Reflect.get(original, col.prop ?? '')
        return i ? content : [...prefix(original, item.depth, String(content ?? '')), content]
      }
    }))
  )
</script>
<style scoped>
  .windowed-tree :deep(.el-table__body-wrapper .el-scrollbar__view) {
    padding-block: var(--tree-before) var(--tree-after);
    overflow-anchor: none;
  }

  .windowed-tree :deep(button.el-table__expand-icon) {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 20px;
    height: 20px;
    padding: 0;
    color: inherit;
    vertical-align: middle;
    cursor: pointer;
    background: none;
    border: none;
  }
</style>
