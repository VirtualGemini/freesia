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
    :data="rendered"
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
  import { rowWindow, transitionRows, visibleRows, type TreeItem } from './window'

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
    return rows.value.slice(start, end).map(({ row, depth }) => ({
      ...row,
      children: undefined,
      depth,
      // A deep table watcher must not traverse offscreen descendants.
      original: () => row
    }))
  })
  const folding = shallowRef<typeof page.value>()
  const rendered = computed(() => folding.value ?? page.value)
  const spacers = computed(() => {
    const extraHeight = (rendered.value.length - page.value.length) * size.value
    return {
      '--tree-before': `${windowRange.value.before}px`,
      '--tree-after': `${Math.max(0, windowRange.value.after - extraHeight)}px`
    }
  })
  const wrap = computed(() =>
    root.value?.querySelector<HTMLElement>('.el-table__body-wrapper .el-scrollbar__wrap')
  )
  const firstRow = shallowRef<HTMLElement>()
  watch(
    [root, rendered],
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
  let interrupted: { ids: (string | undefined)[]; time: number; opening: boolean } | undefined
  // Only animate a real branch toggle. Scrolling, sorting and loading data must
  // replace the window immediately, including halfway through an animation.
  watch(
    [page, () => props.expandedKeys, () => props.data],
    async ([next, keys, data], [previous, oldKeys, oldData], cleanup) => {
      const last = interrupted
      interrupted = undefined
      const body = wrap.value
      if (!body || data !== oldData || keys.length === oldKeys.length || !props.windowed) return
      const style = getComputedStyle(body)
      const duration = Number(style.getPropertyValue('--freesia-expand-ms'))
      if (!duration) return
      const opening = keys.length > oldKeys.length
      const plan = transitionRows(previous, next, opening)
      if (!plan) return
      const ids = plan.moving.map((row) => row.id)
      const reverse =
        last &&
        last.opening !== opening &&
        last.ids.length === ids.length &&
        ids.every((id, i) => id === last.ids[i])
      const animations: Animation[] = []
      cleanup(() => {
        if (folding.value !== plan.rows) return
        interrupted = { ids, time: Number(animations[0]?.currentTime ?? 0), opening }
        animations.forEach((animation) => animation.cancel())
        folding.value = undefined
      })
      folding.value = plan.rows
      await nextTick()
      if (folding.value !== plan.rows) return
      const elements = body.querySelectorAll<HTMLElement>('.el-table__body tr')
      const moving = new Set(plan.moving)
      const timing = {
        duration,
        easing: style.getPropertyValue('--freesia-expand-easing'),
        fill: 'both',
        direction: opening ? 'normal' : 'reverse'
      } as const
      let offset = 0
      for (const [i, row] of plan.rows.entries()) {
        const el = elements[i]
        if (!el) continue
        const child = moving.has(row)
        if (child || offset) {
          const folded = {
            transform: `translateY(${-offset}px) scaleY(${child ? 0 : 1})`,
            opacity: child ? 0 : 1
          }
          const expanded = { transform: 'translateY(0) scaleY(1)', opacity: 1 }
          const animation = el.animate([folded, expanded], timing)
          if (reverse) animation.currentTime = duration - last.time
          animations.push(animation)
        }
        if (child) offset += size.value
      }
      await Promise.allSettled(animations.map((animation) => animation.finished))
      if (folding.value === plan.rows) {
        folding.value = undefined
        animations.forEach((animation) => animation.cancel())
        animations.length = 0
      }
    }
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
        const original = item.original()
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

  .windowed-tree :deep(.el-table__body tr) {
    transform-origin: top;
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
