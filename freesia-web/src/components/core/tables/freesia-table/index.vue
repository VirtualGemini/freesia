<!-- 表格组件 -->
<!-- 支持：el-table 全部属性、事件、插槽，同官方文档写法 -->
<!-- 扩展功能：分页组件、渲染自定义列、loading、表格全局边框、斑马纹、表格尺寸、表头背景配置 -->
<!-- 获取 ref：默认暴露了 elTableRef 外部通过 ref.value.elTableRef 可以调用 el-table 方法 -->
<template>
  <div
    ref="tableRootRef"
    class="freesia-table"
    :class="{
      'is-empty': isEmpty,
      'is-mobile-table': isMobileTable,
      'fit-content-columns': fitContentColumns
    }"
    :style="containerHeight"
    v-stable-loading="showLoading && isEmpty"
  >
    <div class="table-content" :class="awaitingRows ? 'is-awaiting-rows' : 'freesia-data-enter'">
      <ElTable ref="elTableRef" v-bind="mergedTableProps">
        <template v-for="col in displayedColumns" :key="col.prop || col.type">
          <!-- 渲染全局序号列 -->
          <ElTableColumn v-if="col.type === 'globalIndex'" v-bind="resolveColumnProps(col)">
            <template #default="{ $index }">
              <span>{{ getGlobalIndex($index) }}</span>
            </template>
          </ElTableColumn>

          <!-- 渲染展开行 -->
          <ElTableColumn v-else-if="col.type === 'expand'" v-bind="cleanColumnProps(col)">
            <template #default="{ row }">
              <component :is="col.formatter ? col.formatter(row) : null" />
            </template>
          </ElTableColumn>

          <!-- 渲染普通列 -->
          <ElTableColumn v-else v-bind="cleanColumnProps(col)">
            <template v-if="col.useHeaderSlot && col.prop" #header="headerScope">
              <slot
                :name="col.headerSlotName || `${col.prop}-header`"
                v-bind="{ ...headerScope, prop: col.prop, label: resolveColumnLabel(col) }"
              >
                {{ resolveColumnLabel(col) }}
              </slot>
            </template>
            <template v-if="col.useSlot && col.prop" #default="slotScope">
              <slot
                v-if="shouldRenderSlotScope(slotScope)"
                :name="col.slotName || col.prop"
                v-bind="{
                  ...slotScope,
                  prop: col.prop,
                  value: col.prop ? slotScope.row[col.prop] : undefined
                }"
              />
            </template>
          </ElTableColumn>
        </template>

        <template v-if="$slots.default" #default><slot /></template>

        <template #empty>
          <div v-if="!active || loading"></div>
          <ElEmpty v-else :description="resolvedEmptyText" :image-size="120" />
        </template>
      </ElTable>

      <div
        class="pagination custom-pagination"
        v-if="showPagination"
        :class="mergedPaginationOptions?.align"
        :aria-busy="loading"
        ref="paginationRef"
      >
        <ElPagination
          v-bind="mergedPaginationOptions"
          :total="pagination?.total"
          :page-size="pagination?.size"
          :current-page="pagination?.current"
          @size-change="handleSizeChange"
          @current-change="handleCurrentChange"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import {
    ref,
    computed,
    nextTick,
    watchEffect,
    getCurrentInstance,
    inject,
    type Ref,
    useAttrs,
    watch,
    onMounted,
    onActivated,
    onDeactivated,
    onBeforeUnmount
  } from 'vue'
  import type { ElTable, TableProps } from 'element-plus'
  import { storeToRefs } from 'pinia'
  import { useI18n } from 'vue-i18n'
  import { ColumnOption } from '@/types'
  import { overflowTooltipOptions } from '@/components/core/base/freesia-overflow-tooltip/index.vue'
  import { measureColumns } from '@/utils/table/column-width'
  import { displayTimeZone } from '@/utils/time'
  import { useTableStore } from '@/store/modules/table'
  import { useCommon } from '@/hooks/core/useCommon'
  import { useTableHeight } from '@/hooks/core/useTableHeight'
  import { useResizeObserver, useTimeoutFn } from '@vueuse/core'

  defineOptions({ name: 'FreesiaTable' })

  const { width } = useViewportSize()
  const { t, te, locale } = useI18n()
  const elTableRef = ref<InstanceType<typeof ElTable> | null>(null)
  const tableRootRef = ref<HTMLElement>()
  const paginationRef = ref<HTMLElement>()
  const tableHeaderRef = ref<HTMLElement>()
  const tableStore = useTableStore()
  const { isBorder, isZebra, tableSize, isFullScreen, isHeaderBackground } = storeToRefs(tableStore)

  /** 分页配置接口 */
  interface PaginationConfig {
    /** 当前页码 */
    current: number
    /** 每页显示条目个数 */
    size: number
    /** 总条目数 */
    total: number
  }

  /** 分页器配置选项接口 */
  interface PaginationOptions {
    /** 每页显示个数选择器的选项列表 */
    pageSizes?: number[]
    /** 分页器的对齐方式 */
    align?: 'left' | 'center' | 'right'
    /** 分页器的布局 */
    layout?: string
    /** 是否显示分页器背景 */
    background?: boolean
    /** 只有一页时是否隐藏分页器 */
    hideOnSinglePage?: boolean
    /** 分页器的大小 */
    size?: 'small' | 'default' | 'large'
    /** 分页器的页码数量 */
    pagerCount?: number
  }

  /** FreesiaTable 组件的 Props 接口 */
  interface FreesiaTableProps extends TableProps<Record<string, any>> {
    /** 加载状态 */
    loading?: boolean
    /** 列渲染配置 */
    columns?: ColumnOption[]
    /** Also measure the visible page of formatted cell content. */
    fitContentColumns?: boolean
    /** 分页状态 */
    pagination?: PaginationConfig
    /** 分页配置 */
    paginationOptions?: PaginationOptions
    /** 空数据表格高度 */
    emptyHeight?: string
    /** 空数据时显示的文本 */
    emptyText?: string
    /** 是否开启 FreesiaTableHeader，解决表格高度自适应问题 */
    showTableHeader?: boolean
  }

  const props = withDefaults(defineProps<FreesiaTableProps>(), {
    columns: () => [],
    fit: true,
    showHeader: true,
    stripe: undefined,
    border: undefined,
    size: undefined,
    emptyHeight: '100%',
    emptyText: 'table.emptyText',
    showTableHeader: true
  })
  const instance = getCurrentInstance()
  const attrs = useAttrs()
  // 页面挂载时才发起查询，缓存页退出时又会先清空列表。这两段过渡都没有空查询结果。
  const active = ref(false)
  const showLoading = ref(false)
  const { start: startLoading, stop: stopLoading } = useTimeoutFn(
    () => {
      showLoading.value = true
    },
    150,
    { immediate: false }
  )
  watch(
    () => active.value && props.loading,
    (loading) => {
      stopLoading()
      if (loading) startLoading()
      else showLoading.value = false
    },
    { immediate: true }
  )

  const LAYOUT = {
    MOBILE: 'prev, pager, next, sizes, jumper, total',
    IPAD: 'prev, pager, next, jumper, total',
    DESKTOP: 'total, prev, pager, next, sizes, jumper'
  }

  const layout = computed(() => {
    if (width.value < 768) {
      return LAYOUT.MOBILE
    } else if (width.value < 1024) {
      return LAYOUT.IPAD
    } else {
      return LAYOUT.DESKTOP
    }
  })

  const isMobileTable = computed(() => width.value < 768)

  const pagerCount = computed(() => (width.value > 1200 ? 7 : 5))

  // 默认分页常量
  const DEFAULT_PAGINATION_OPTIONS: PaginationOptions = {
    pageSizes: [10, 20, 30, 50, 100],
    align: 'center',
    background: true,
    hideOnSinglePage: false,
    size: 'default'
  }

  // 合并分页配置
  const mergedPaginationOptions = computed(() => ({
    ...DEFAULT_PAGINATION_OPTIONS,
    layout: layout.value,
    pagerCount: pagerCount.value,
    ...props.paginationOptions
  }))

  const resolveLocaleText = (text?: string) => {
    if (!text) return ''
    void locale.value
    return te(text) ? t(text) : text
  }

  const resolveColumnLabel = (col: ColumnOption) => resolveLocaleText(col.label)

  const resolvedEmptyText = computed(() => {
    return resolveLocaleText(props.emptyText) || t('table.emptyText')
  })

  // 边框 (优先级：props > store)
  const border = computed(() => props.border ?? isBorder.value)
  // 斑马纹
  const stripe = computed(() => props.stripe ?? isZebra.value)
  // 表格尺寸
  const size = computed(() => props.size ?? tableSize.value)
  // Clearing a cached list also shrinks data-fitted columns. Keep both until the
  // last visible frame so the browser does not clamp the horizontal scroll offset.
  const leavingPage = inject<Ref<Element | undefined> | null>('freesia-leaving-page', null)
  const leaving = computed(
    () => props.pagination && leavingPage?.value?.contains(tableRootRef.value ?? null)
  )
  const displayedRows = computed<FreesiaTableProps['data']>((previous) =>
    leaving.value && previous ? previous : props.data
  )
  const displayedColumns = computed<ColumnOption[]>((previous) =>
    leaving.value && previous ? previous : props.columns
  )
  const isEmpty = computed(() => displayedRows.value?.length === 0)

  // The parent starts its query in mounted/activated. Resolve entry only once
  // per visit, after the parent has passed down its first loading state.
  // Keep the outgoing view intact while KeepAlive deactivates it.
  const awaitingRows = ref(true)
  watch([active, () => props.loading, isEmpty], ([current, loading, empty], [previous]) => {
    if (current && (!previous || awaitingRows.value)) awaitingRows.value = !!loading && empty
  })

  const paginationHeight = ref(0)
  const tableHeaderHeight = ref(0)

  // Drop page-specific targets while KeepAlive owns the detached view.
  useResizeObserver(
    () => (active.value ? [paginationRef.value, tableHeaderRef.value] : []),
    (entries) => {
      if (!active.value) return
      for (const { target, contentRect } of entries) {
        if (target === paginationRef.value) paginationHeight.value = contentRect.height
        if (target === tableHeaderRef.value) tableHeaderHeight.value = contentRect.height
      }
    }
  )

  // 分页器与表格之间的间距常量（计算属性，响应 showTableHeader 变化）
  const PAGINATION_SPACING = computed(() => (props.showTableHeader ? 6 : 15))

  // 使用表格高度计算 Hook
  const { containerHeight } = useTableHeight({
    showTableHeader: computed(() => props.showTableHeader),
    paginationHeight,
    tableHeaderHeight,
    paginationSpacing: PAGINATION_SPACING
  })

  // 表格高度逻辑
  const height = computed(() => {
    // 全屏模式下占满全屏
    if (isFullScreen.value) return '100%'
    // 空数据且非加载状态时固定高度
    if (isEmpty.value && !props.loading) return props.emptyHeight
    // 使用传入的高度
    if (props.height) return props.height
    // 默认占满容器高度
    return '100%'
  })

  // 表头背景颜色样式
  const headerCellStyle = computed(() => ({
    background: isHeaderBackground.value
      ? 'var(--el-fill-color-lighter)'
      : 'var(--default-box-color)',
    ...(props.headerCellStyle || {}) // 合并用户传入的样式
  }))

  // 只有显式传入时才覆盖 ElTable 的原生默认值，避免继承的 Boolean props 把官方默认值冲掉。
  const hasExplicitTableProp = (propName: string): boolean => {
    const rawProps = (instance?.vnode.props || {}) as Record<string, unknown>
    const kebabName = propName.replace(/[A-Z]/g, (match) => `-${match.toLowerCase()}`)
    return propName in rawProps || kebabName in rawProps
  }

  const mergedTableProps = computed(() => {
    const tableProps: FreesiaTableProps = { ...props }
    delete tableProps.fitContentColumns
    return {
      ...attrs,
      ...tableProps,
      data: displayedRows.value,
      tooltipOptions: {
        ...overflowTooltipOptions,
        effect: props.tooltipEffect ?? overflowTooltipOptions.effect,
        ...props.tooltipOptions
      },
      height: height.value,
      stripe: stripe.value,
      border: border.value,
      size: size.value,
      headerCellStyle: headerCellStyle.value,
      // Element Plus 默认值为 true，未显式传入时不应被 FreesiaTable 覆盖成 false。
      selectOnIndeterminate: hasExplicitTableProp('selectOnIndeterminate')
        ? props.selectOnIndeterminate
        : undefined
    }
  })

  // 是否显示分页器
  const showPagination = computed(() => props.pagination && !isEmpty.value)

  // Element Plus 在部分场景会先用 $index = -1 进行预渲染。
  // 这对普通展示无影响，但会让 ElForm 错误注册出 lineList.-1.xxx 这类字段。
  const shouldRenderSlotScope = (slotScope: { $index?: number }) => {
    return slotScope.$index === undefined || slotScope.$index >= 0
  }

  const shouldUseOverflowTooltip = (col: ColumnOption) => {
    if (col.type || col.prop === 'operation' || col.fixed === 'right') return false
    return col.showOverflowTooltip !== false
  }

  const measured = ref<Record<string, number>>({})
  const measureVisibleColumns = () => {
    const root = tableRootRef.value
    if (!root || !props.columns.length) return
    const widths = measureColumns(root, props.fitContentColumns)
    if (widths.length !== props.columns.length) return
    const next: Record<string, number> = {}
    props.columns.forEach((col, index) => {
      const key = col.prop || col.type
      if (key && col.type !== 'selection') next[key] = widths[index]
    })
    if (
      Object.keys(next).length !== Object.keys(measured.value).length ||
      Object.keys(next).some((key) => next[key] !== measured.value[key])
    ) {
      measured.value = next
    }
  }

  const resolveColumnProps = (col: ColumnOption) => {
    const columnProps = { ...col, label: resolveColumnLabel(col) } as ColumnOption
    const width = measured.value[col.prop || col.type || '']
    if (width) {
      const dimension = col.width == null ? 'minWidth' : 'width'
      columnProps[dimension] = Math.max(parseFloat(String(col[dimension] ?? 80)), width)
    }
    if (props.fitContentColumns) columnProps.showOverflowTooltip = false
    if (columnProps.showOverflowTooltip === undefined && shouldUseOverflowTooltip(col)) {
      columnProps.showOverflowTooltip = true
    }
    if (isMobileTable.value) {
      columnProps.align = 'left'
      columnProps.headerAlign = 'left'
    }
    return columnProps
  }

  // 清理列属性，移除插槽相关的自定义属性，确保它们不会被 ElTableColumn 错误解释
  const cleanColumnProps = (col: ColumnOption) => {
    const columnProps = resolveColumnProps(col)
    // 删除自定义的插槽控制属性
    delete columnProps.available
    delete columnProps.useHeaderSlot
    delete columnProps.headerSlotName
    delete columnProps.useSlot
    delete columnProps.slotName
    return columnProps
  }

  let tableLayoutScheduled = false
  let waitingForWidth = false

  const scheduleTableLayout = () => {
    if (tableLayoutScheduled || !active.value) return
    tableLayoutScheduled = true

    nextTick(() => {
      tableLayoutScheduled = false
      if (!active.value) return
      waitingForWidth = !tableRootRef.value?.offsetWidth
      if (waitingForWidth) return
      measureVisibleColumns()
      nextTick(() => {
        if (active.value) elTableRef.value?.doLayout()
      })
    })
  }

  // 分页大小变化
  const handleSizeChange = (val: number) => {
    emit('pagination:size-change', val)
  }

  // 分页当前页变化
  const handleCurrentChange = (val: number) => {
    emit('pagination:current-change', val)
    scrollToTop() // 页码改变后滚动到表格顶部
  }

  const { scrollToTop: scrollPageToTop } = useCommon()

  // 滚动表格内容到顶部，并可以联动页面滚动到顶部
  const scrollToTop = () => {
    nextTick(() => {
      elTableRef.value?.setScrollTop(0) // 滚动 ElTable 内部滚动条到顶部
      scrollPageToTop() // 调用公共 composable 滚动页面到顶部
    })
  }

  // 全局序号
  const getGlobalIndex = (index: number) => {
    if (!props.pagination) return index + 1
    const { current, size } = props.pagination
    return (current - 1) * size + index + 1
  }

  const emit = defineEmits<{
    (e: 'pagination:size-change', val: number): void
    (e: 'pagination:current-change', val: number): void
  }>()

  // 查找并绑定表格头部元素 - 使用 VueUse 优化
  const findTableHeader = () => {
    if (!props.showTableHeader) {
      tableHeaderRef.value = undefined
      return
    }

    const tableHeader = tableRootRef.value
      ?.closest('.el-card__body')
      ?.querySelector<HTMLElement>('#freesia-table-header')
    if (tableHeader) {
      tableHeaderRef.value = tableHeader
      tableHeaderHeight.value = tableHeader.offsetHeight
    } else {
      // 如果找不到表格头部，设置为 undefined，useElementSize 会返回 0
      tableHeaderRef.value = undefined
    }
  }

  watchEffect(
    () => {
      if (!active.value) return
      void isEmpty.value
      findTableHeader()
    },
    { flush: 'post' }
  )

  watch(
    [active, paginationRef],
    ([current, element]) => {
      if (current) paginationHeight.value = element?.offsetHeight ?? 0
    },
    { flush: 'post' }
  )

  // Element Plus fits columns to the container. Only remeasure intrinsic widths
  // when their inputs change, not on every frame of a sidebar or search animation.
  watch(
    () =>
      active.value && [
        isMobileTable.value,
        locale.value,
        size.value,
        props.fitContentColumns ? displayedRows.value : isEmpty.value,
        props.columns,
        props.fitContentColumns && displayTimeZone()
      ],
    scheduleTableLayout,
    { deep: true, flush: 'post' }
  )
  useResizeObserver(
    () => (active.value ? tableRootRef.value : undefined),
    ([entry]) => {
      if (waitingForWidth && entry?.contentRect.width) scheduleTableLayout()
    }
  )

  function activate() {
    if (active.value) return
    active.value = true
    document.fonts?.addEventListener('loadingdone', scheduleTableLayout)
  }

  function deactivate() {
    active.value = false
    document.fonts?.removeEventListener('loadingdone', scheduleTableLayout)
  }

  onMounted(activate)
  onActivated(activate)
  onDeactivated(deactivate)
  onBeforeUnmount(deactivate)

  defineExpose({
    scrollToTop,
    elTableRef
  })
</script>

<style lang="scss" scoped>
  @use './style';
</style>
