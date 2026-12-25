import {
  computed,
  onActivated,
  onBeforeUnmount,
  onDeactivated,
  onMounted,
  ref,
  watch,
  type CSSProperties
} from 'vue'
import { PAPER_WIDTHS, type MailViewport } from './editor-constants'

const DEFAULT_LEFT_SIDEBAR_WIDTH = 248
const DEFAULT_RIGHT_SIDEBAR_WIDTH = 360
const SIDEBAR_MIN_WIDTH = 200
const LEFT_SIDEBAR_MAX_WIDTH = 360
const RIGHT_SIDEBAR_MAX_WIDTH = 480
const RESIZE_HANDLE_TOTAL_WIDTH = 12
const CANVAS_GUTTER_WIDTH = 48

export function useEditorWorkspace() {
  const viewport = ref<MailViewport>('desktop')

  const workspaceRef = ref<HTMLElement | null>(null)
  const toolbarRef = ref<HTMLElement | null>(null)
  const canvasRef = ref<HTMLElement | null>(null)
  const paperRef = ref<HTMLElement | null>(null)
  const workspaceWidth = ref(0)
  const canvasAvailableWidth = ref(0)
  const deviceSegmentOffset = ref(0)
  const leftSidebarWidth = ref(DEFAULT_LEFT_SIDEBAR_WIDTH)
  const rightSidebarWidth = ref(DEFAULT_RIGHT_SIDEBAR_WIDTH)

  let workspaceResizeObserver: ResizeObserver | null = null
  let layoutMeasureFrame: number | undefined
  let active = false

  let restoredViewport = false

  function restoreWorkspace(state: Record<string, unknown>) {
    if (typeof state.viewport === 'string' && Object.hasOwn(PAPER_WIDTHS, state.viewport)) {
      viewport.value = state.viewport as MailViewport
      restoredViewport = true
    }
    if (typeof state.leftSidebarWidth === 'number') leftSidebarWidth.value = state.leftSidebarWidth
    if (typeof state.rightSidebarWidth === 'number')
      rightSidebarWidth.value = state.rightSidebarWidth
  }

  const currentPaperWidth = computed(() => effectivePaperWidthForViewport(viewport.value))
  const deviceSegmentStyle = computed<CSSProperties>(() => ({
    transform: `translateX(${deviceSegmentOffset.value}px)`
  }))
  const paperStageStyle = computed<CSSProperties>(() => ({
    minWidth: `${currentPaperWidth.value}px`
  }))
  const paperStyle = computed<CSSProperties>(() => ({
    width: `${currentPaperWidth.value}px`
  }))

  function currentWorkspaceWidth() {
    return workspaceWidth.value || workspaceRef.value?.clientWidth || window.innerWidth
  }

  function currentCanvasAvailableWidth() {
    return canvasAvailableWidth.value || readCanvasAvailableWidth()
  }

  function readCanvasAvailableWidth(fallbackWorkspaceWidth = currentWorkspaceWidth()) {
    if (!canvasRef.value) {
      return Math.max(
        0,
        fallbackWorkspaceWidth -
          leftSidebarWidth.value -
          rightSidebarWidth.value -
          RESIZE_HANDLE_TOTAL_WIDTH -
          CANVAS_GUTTER_WIDTH
      )
    }

    const style = window.getComputedStyle(canvasRef.value)
    const paddingLeft = Number.parseFloat(style.paddingLeft) || 0
    const paddingRight = Number.parseFloat(style.paddingRight) || 0
    return Math.max(0, canvasRef.value.clientWidth - paddingLeft - paddingRight)
  }

  function effectivePaperWidthForViewport(mode: MailViewport) {
    const paperWidth = PAPER_WIDTHS[mode]
    if (mode !== 'mobile') return paperWidth

    const availableWidth = currentCanvasAvailableWidth()
    return availableWidth > 0 ? Math.min(paperWidth, availableWidth) : paperWidth
  }

  function requiredCanvasWidth(mode: MailViewport = viewport.value) {
    return effectivePaperWidthForViewport(mode) + CANVAS_GUTTER_WIDTH
  }

  function viewportForWidth(width = currentCanvasAvailableWidth()): MailViewport {
    if (width >= PAPER_WIDTHS.desktop) return 'desktop'
    if (width >= PAPER_WIDTHS.tablet) return 'tablet'
    return 'mobile'
  }

  function normalizeViewportForWidth(forceDefault = false) {
    const width = currentCanvasAvailableWidth()
    if (forceDefault || width < PAPER_WIDTHS[viewport.value]) {
      viewport.value = viewportForWidth(width)
    }
  }

  function maxSidebarWidth(side: 'left' | 'right', otherWidth?: number) {
    const availableWidth = currentWorkspaceWidth()
    const oppositeWidth =
      otherWidth ?? (side === 'left' ? rightSidebarWidth.value : leftSidebarWidth.value)
    const availableSidebarWidth =
      availableWidth - oppositeWidth - RESIZE_HANDLE_TOTAL_WIDTH - requiredCanvasWidth()
    const configuredMax = side === 'left' ? LEFT_SIDEBAR_MAX_WIDTH : RIGHT_SIDEBAR_MAX_WIDTH
    return Math.max(SIDEBAR_MIN_WIDTH, Math.min(configuredMax, availableSidebarWidth))
  }

  function clamp(value: number, min: number, max: number) {
    return Math.min(Math.max(value, min), max)
  }

  function clampSidebarWidths() {
    normalizeViewportForWidth()
    leftSidebarWidth.value = clamp(
      leftSidebarWidth.value,
      SIDEBAR_MIN_WIDTH,
      maxSidebarWidth('left')
    )
    rightSidebarWidth.value = clamp(
      rightSidebarWidth.value,
      SIDEBAR_MIN_WIDTH,
      maxSidebarWidth('right')
    )
  }

  let stopResize: (() => void) | undefined
  function startSidebarResize(side: 'left' | 'right', event: PointerEvent) {
    event.preventDefault()
    stopResize?.()
    const { cursor, userSelect } = document.body.style
    const startX = event.clientX
    const startWidth = side === 'left' ? leftSidebarWidth.value : rightSidebarWidth.value
    const otherWidth = side === 'left' ? rightSidebarWidth.value : leftSidebarWidth.value

    const onMove = (moveEvent: PointerEvent) => {
      const delta = moveEvent.clientX - startX
      const nextWidth = side === 'left' ? startWidth + delta : startWidth - delta
      if (side === 'left') {
        leftSidebarWidth.value = clamp(
          nextWidth,
          SIDEBAR_MIN_WIDTH,
          maxSidebarWidth('left', otherWidth)
        )
      } else {
        rightSidebarWidth.value = clamp(
          nextWidth,
          SIDEBAR_MIN_WIDTH,
          maxSidebarWidth('right', otherWidth)
        )
      }
    }

    const stop = () => {
      document.removeEventListener('pointermove', onMove)
      document.removeEventListener('pointerup', stop)
      document.removeEventListener('pointercancel', stop)
      document.body.style.cursor = cursor
      document.body.style.userSelect = userSelect
      stopResize = undefined
    }

    stopResize = stop
    document.addEventListener('pointercancel', stop)
    document.body.style.cursor = 'col-resize'
    document.body.style.userSelect = 'none'
    document.addEventListener('pointermove', onMove)
    document.addEventListener('pointerup', stop)
  }

  function updateWorkspaceWidth() {
    if (!active) return
    const nextWorkspaceWidth = workspaceRef.value?.clientWidth || window.innerWidth
    workspaceWidth.value = nextWorkspaceWidth
    canvasAvailableWidth.value = readCanvasAvailableWidth(nextWorkspaceWidth)
    scheduleLayoutMeasurement()
  }

  function updateDeviceSegmentOffset() {
    if (!toolbarRef.value || !paperRef.value) {
      deviceSegmentOffset.value = 0
      return
    }

    const toolbarRect = toolbarRef.value.getBoundingClientRect()
    const paperRect = paperRef.value.getBoundingClientRect()
    const toolbarCenter = toolbarRect.left + toolbarRect.width / 2
    const paperCenter = paperRect.left + paperRect.width / 2
    deviceSegmentOffset.value = Math.round(paperCenter - toolbarCenter)
  }

  function scheduleLayoutMeasurement() {
    if (!active || layoutMeasureFrame !== undefined) return
    layoutMeasureFrame = window.requestAnimationFrame(() => {
      layoutMeasureFrame = undefined
      updateDeviceSegmentOffset()
    })
  }

  watch(viewport, () => {
    clampSidebarWidths()
    scheduleLayoutMeasurement()
  })

  watch(workspaceWidth, () => {
    clampSidebarWidths()
    scheduleLayoutMeasurement()
  })

  watch(canvasAvailableWidth, (width, oldWidth) => {
    // The initial measurement is not a breakpoint change for a restored draft.
    normalizeViewportForWidth(
      oldWidth > 0 && viewportForWidth(width) !== viewportForWidth(oldWidth)
    )
    clampSidebarWidths()
    scheduleLayoutMeasurement()
  })

  function observeWorkspace() {
    if (active) return
    active = true
    updateWorkspaceWidth()
    if (typeof ResizeObserver !== 'undefined') {
      workspaceResizeObserver ??= new ResizeObserver(updateWorkspaceWidth)
      for (const element of [workspaceRef, canvasRef, toolbarRef, paperRef]) {
        if (element.value) workspaceResizeObserver.observe(element.value)
      }
    }
    window.addEventListener('resize', updateWorkspaceWidth)
  }

  function pauseWorkspace() {
    active = false
    workspaceResizeObserver?.disconnect()
    if (layoutMeasureFrame !== undefined) {
      window.cancelAnimationFrame(layoutMeasureFrame)
      layoutMeasureFrame = undefined
    }
    window.removeEventListener('resize', updateWorkspaceWidth)
    stopResize?.()
  }

  onMounted(() => {
    observeWorkspace()
    normalizeViewportForWidth(!restoredViewport)
    clampSidebarWidths()
  })
  onActivated(observeWorkspace)
  onDeactivated(pauseWorkspace)
  onBeforeUnmount(pauseWorkspace)

  return {
    workspaceRef,
    toolbarRef,
    canvasRef,
    paperRef,
    leftSidebarWidth,
    rightSidebarWidth,
    viewport,
    currentPaperWidth,
    currentCanvasAvailableWidth,
    deviceSegmentStyle,
    paperStageStyle,
    paperStyle,
    startSidebarResize,
    restoreWorkspace
  }
}
