<!-- 图片裁剪组件 github: https://github.com/acccccccb/vue-img-cutter/tree/master -->
<template>
  <div class="cutter-container" :class="{ 'is-cover': cover, 'canvas-only': canvasOnly }">
    <div
      class="cutter-component"
      :inert="saving"
      @pointerdown="panImage"
      @pointermove="panImage"
      @pointerup="panImage"
      @pointercancel="panImage"
    >
      <div v-if="title" class="title">{{ title }}</div>
      <button
        v-if="cover && !temImgPath"
        type="button"
        class="choose-image"
        :disabled="saving"
        @click="imgCutterModal?.chooseImg()"
      >
        <FreesiaSvgIcon icon="ri:image-add-line" class="text-3xl" />
        {{ chooseLabel }}
      </button>
      <ImgCutter
        ref="imgCutterModal"
        @cutDown="cutDownImg"
        @onPrintImg="cutterPrintImg"
        @onImageLoadComplete="handleImageLoadComplete"
        @onImageLoadError="handleImageLoadError"
        @onClearAll="handleClearAll"
        @onChooseImg="emit('chosen')"
        v-bind="cutterProps"
        class="img-cutter"
      >
        <template #choose>
          <ElButton v-if="!cover || temImgPath" type="primary" plain :disabled="saving" v-ripple>{{
            chooseLabel
          }}</ElButton>
        </template>
        <template #cancel>
          <ElButton type="danger" plain :disabled="saving || (cover && !temImgPath)" v-ripple>{{
            clearLabel
          }}</ElButton>
        </template>
        <template #confirm>
          <ElButton
            v-if="confirmLabel"
            type="primary"
            :disabled="saving || !temImgPath"
            :aria-busy="saving"
            class="ml-2"
            @click="confirmCrop"
            >{{ confirmLabel }}</ElButton
          >
          <div v-else></div>
        </template>
      </ImgCutter>
    </div>

    <div v-if="showPreview" class="preview-container">
      <div class="title">{{ previewTitle }}</div>
      <div
        class="preview-box"
        :style="
          cover
            ? undefined
            : {
                width: `${cutterProps.cutWidth}px`,
                height: `${cutterProps.cutHeight}px`
              }
        "
      >
        <img class="preview-img" :src="temImgPath" :alt="previewTitle" v-if="temImgPath" />
      </div>
      <ElButton
        v-if="!confirmLabel"
        class="download-btn"
        @click="downloadImg"
        :disabled="!temImgPath"
        v-ripple
        >下载图片</ElButton
      >
    </div>
  </div>
</template>

<script setup lang="ts">
  import { logger } from '@/utils/sys/logger'
  import ImgCutter from 'vue-img-cutter'

  defineOptions({ name: 'FreesiaCutterImg' })

  interface CutterProps {
    // 基础配置
    /** 是否模态框 */
    isModal?: boolean
    /** Embed just the crop surface in a parent editor with its own input and actions. */
    canvasOnly?: boolean
    confirmLabel?: string
    clearLabel?: string
    chooseLabel?: string
    saving?: boolean
    /** 是否显示工具栏 */
    tool?: boolean
    /** 工具栏背景色 */
    toolBgc?: string
    /** 标题 */
    title?: string
    /** 预览标题 */
    previewTitle?: string
    /** 是否显示预览 */
    showPreview?: boolean

    // 尺寸相关
    /** 容器宽度 */
    boxWidth?: number
    /** 容器高度 */
    boxHeight?: number
    /** 裁剪宽度 */
    cutWidth?: number
    /** 裁剪高度 */
    cutHeight?: number
    /** 固定选区铺满画布，等比缩放图片，拖动时不露出空白。 */
    cover?: boolean
    /** 是否允许大小调整 */
    sizeChange?: boolean

    // 移动和缩放
    /** 是否允许移动 */
    moveAble?: boolean
    /** 是否允许图片移动 */
    imgMove?: boolean
    /** 是否允许缩放 */
    scaleAble?: boolean

    // 图片相关
    /** 是否显示原始图片 */
    originalGraph?: boolean
    /** 是否允许跨域 */
    crossOrigin?: boolean
    /** 文件类型 */
    fileType?: 'png' | 'jpeg' | 'webp'
    /** 质量 */
    quality?: number

    // 水印
    /** 水印文本 */
    watermarkText?: string
    /** 水印字体大小 */
    watermarkFontSize?: number
    /** 水印颜色 */
    watermarkColor?: string

    // 其他功能
    /** 是否保存裁剪位置 */
    saveCutPosition?: boolean
    /** 是否预览模式 */
    previewMode?: boolean

    // 输入图片
    imgUrl?: string
  }

  interface CutterResult {
    fileName: string
    file?: File
    blob?: Blob
    dataURL: string
  }

  const props = withDefaults(defineProps<CutterProps>(), {
    // 基础配置默认值
    isModal: false,
    clearLabel: '清除',
    chooseLabel: '选择图片',
    tool: true,
    toolBgc: '#fff',
    title: '',
    previewTitle: '',
    showPreview: true,

    // 尺寸相关默认值
    boxWidth: 700,
    boxHeight: 458,
    cutWidth: 470,
    cutHeight: 270,
    sizeChange: true,

    // 移动和缩放默认值
    moveAble: true,
    imgMove: true,
    scaleAble: true,

    // 图片相关默认值
    originalGraph: true,
    crossOrigin: true,
    fileType: 'png',
    quality: 0.9,

    // 水印默认值
    watermarkText: '',
    watermarkFontSize: 20,
    watermarkColor: '#ffffff',

    // 其他功能默认值
    saveCutPosition: true,
    previewMode: true
  })

  const emit = defineEmits<{
    'update:imgUrl': [value: string]
    cropped: [value: Blob]
    preview: [value: string]
    cleared: []
    chosen: []
    error: [error: unknown]
    imageLoadComplete: [result: unknown]
    imageLoadError: [error: unknown]
  }>()

  const temImgPath = ref('')
  const imgCutterModal = ref()

  // 计算属性：整合所有ImgCutter的props
  const cutterProps = computed(() => ({
    ...props,
    ...(props.cover && {
      cutWidth: props.boxWidth,
      cutHeight: props.boxHeight,
      toolBoxOverflow: false,
      saveCutPosition: false,
      sizeChange: false,
      moveAble: false,
      showChooseBtn: false
    }),
    WatermarkText: props.watermarkText,
    WatermarkFontSize: props.watermarkFontSize,
    WatermarkColor: props.watermarkColor
  }))

  // The cutter handles mouse dragging natively. Forward touch and pen drags on the image only.
  function panImage(event: PointerEvent) {
    if (!props.cover || event.pointerType === 'mouse' || !event.isPrimary) return
    const cutter = imgCutterModal.value
    if (!cutter?.drawImg.img || event.target !== cutter.$refs.canvasSelectBox) return
    if (event.type === 'pointerdown') cutter.dropImgOn(event)
    else if (event.type === 'pointermove') cutter.dropImgMove(event)
    else cutter.dropImgOff()
  }

  // 图片预加载
  function preloadImage(url: string): Promise<void> {
    return new Promise((resolve, reject) => {
      const img = new Image()
      img.crossOrigin = 'anonymous'
      img.onload = () => resolve()
      img.onerror = reject
      img.src = url
    })
  }

  // 初始化裁剪器
  async function initImgCutter() {
    if (props.imgUrl) {
      try {
        await preloadImage(props.imgUrl)
        imgCutterModal.value?.handleOpen({
          name: '封面图片',
          src: props.imgUrl
        })
      } catch (error) {
        emit('error', error)
        logger.error('imageLoad', error)
      }
    }
  }

  // 生命周期钩子
  onMounted(() => {
    if (props.imgUrl) {
      temImgPath.value = props.imgUrl
      initImgCutter()
    }
  })

  // 监听图片URL变化
  watch(
    () => props.imgUrl,
    (newVal) => {
      if (newVal) {
        temImgPath.value = newVal
        initImgCutter()
      }
    }
  )

  // 改动 canvas 尺寸会清空两层位图。等新尺寸生效后，按相同位移重绘原图和选区。
  watch(
    () => [props.boxWidth, props.boxHeight] as const,
    ([width, height], [oldWidth, oldHeight]) => {
      const cutter = imgCutterModal.value
      if (!cutter) return
      const { drawImg, toolBox } = cutter
      if (!drawImg.img) {
        // 首次选图前，组件用半个画布的宽高标记尚未初始化的选区。
        if (toolBox.width === oldWidth / 2 && toolBox.height === oldHeight / 2) {
          toolBox.width = width / 2
          toolBox.height = height / 2
        }
        return
      }
      if (props.cover) {
        // Preserve the crop when the square canvas changes size.
        const scale = width / oldWidth
        drawImg.width *= scale
        drawImg.height *= scale
        drawImg.x *= scale
        drawImg.y *= scale
        cutter.putToolBox()
        return
      }
      const x = Math.max(0, Math.min(width - toolBox.width, toolBox.x + (width - oldWidth) / 2))
      const y = Math.max(0, Math.min(height - toolBox.height, toolBox.y + (height - oldHeight) / 2))
      drawImg.x += x - toolBox.x
      drawImg.y += y - toolBox.y
      toolBox.x = x
      toolBox.y = y
      cutter.printImg()
      cutter.drawControlBox(toolBox.width, toolBox.height, x, y)
    },
    { flush: 'post' }
  )

  // 实时预览
  function cutterPrintImg(result: { dataURL: string }) {
    temImgPath.value = result.dataURL
    emit('preview', result.dataURL)
  }

  function snapshot(): string | undefined {
    const cutter = imgCutterModal.value
    if (props.cover && cutter?.drawImg.img) return cutter.$refs.canvas?.toDataURL('image/png')
  }

  defineExpose({ snapshot })

  onBeforeUnmount(() => {
    const cutter = imgCutterModal.value
    if (!cutter) return
    clearTimeout(cutter.onPrintImgTimmer)
    cutter.clearCutImageObj()
  })

  // Cover mode uses the entire canvas. Snapshot it before the library's confirm handler
  // clears the editor, without relying on the debounced preview from the previous drag.
  function confirmCrop(event: MouseEvent) {
    if (!props.cover || props.originalGraph || props.watermarkText) return
    event.stopPropagation()
    const canvas: HTMLCanvasElement | undefined = imgCutterModal.value?.$refs.canvas
    if (!canvas || props.saving || !temImgPath.value) return
    canvas.toBlob(
      (blob) => {
        if (blob) emit('cropped', blob)
        else emit('error', new Error('Unable to export crop'))
      },
      `image/${props.fileType}`,
      props.quality
    )
  }

  // 裁剪完成
  function cutDownImg(result: CutterResult) {
    emit('update:imgUrl', result.dataURL)
    if (props.confirmLabel) {
      const blob = result.blob ?? result.file
      if (blob) emit('cropped', blob)
      else if (result.dataURL.startsWith('data:image/png;base64,')) {
        const bytes = Uint8Array.from(atob(result.dataURL.split(',')[1]), (ch) => ch.charCodeAt(0))
        emit('cropped', new Blob([bytes], { type: 'image/png' }))
      }
    }
  }

  // 图片加载完成
  function handleImageLoadComplete(result: any) {
    emit('imageLoadComplete', result)
  }

  // 图片加载失败
  function handleImageLoadError(error: any) {
    emit('error', error)
    emit('imageLoadError', error)
  }

  // 清除所有
  function handleClearAll() {
    temImgPath.value = ''
    emit('cleared')
  }

  // 下载图片
  function downloadImg() {
    logger.debug('imageDownload')
    const a = document.createElement('a')
    a.href = temImgPath.value
    a.download = 'image.png'
    a.click()
  }
</script>

<style lang="scss" scoped>
  .cutter-container {
    display: flex;
    flex-flow: row wrap;

    .title {
      padding-bottom: 10px;
      font-size: 18px;
      font-weight: 500;
    }

    .cutter-component {
      margin-right: 30px;
    }

    .preview-container {
      .preview-box {
        background-color: var(--freesia-active-color) !important;

        .preview-img {
          width: 100%;
          height: 100%;
          object-fit: contain;
        }
      }

      .download-btn {
        display: block;
        margin: 20px auto;
      }
    }

    :deep(.toolBoxControl) {
      z-index: 100;
    }

    :deep(.dockMain) {
      right: 0;
      bottom: -40px;
      left: 0;
      z-index: 10;
      padding: 0;
      background-color: transparent !important;
      opacity: 1;
    }

    :deep(.copyright) {
      display: none !important;
    }

    :deep(.i-dialog-footer) {
      margin-top: 60px !important;
    }

    :deep(.dockBtn) {
      height: 26px;
      padding: 0 10px;
      font-size: 12px;
      line-height: 26px;
      color: var(--el-color-primary) !important;
      background-color: var(--el-color-primary-light-9) !important;
      border: 1px solid var(--el-color-primary-light-4) !important;
    }

    :deep(.dockBtnScrollBar) {
      margin: 0 10px 0 6px;
      background-color: var(--el-color-primary-light-1);
    }

    :deep(.scrollBarControl) {
      border-color: var(--el-color-primary);
    }

    :deep(.closeIcon) {
      line-height: 15px !important;
    }
  }

  .cutter-container.is-cover.canvas-only :deep(.i-dialog-footer) {
    display: none;
  }

  .cutter-container.is-cover {
    .cutter-component {
      position: relative;
      margin: 0;
    }

    .choose-image {
      position: absolute;
      inset: 0 0 auto;
      z-index: 101;
      display: flex;
      flex-direction: column;
      gap: 8px;
      align-items: center;
      justify-content: center;
      width: 100%;
      aspect-ratio: 1;
      color: var(--el-text-color-secondary);
      cursor: pointer;
      background: var(--el-fill-color-lighter);
      border: 1px dashed var(--el-border-color);
      border-radius: var(--el-border-radius-base);

      &:hover {
        color: var(--el-color-primary);
        border-color: currentcolor;
      }
    }

    :deep(.dialogMain) {
      background: transparent;
    }

    :deep(.toolBox) {
      overflow: hidden;
      cursor: grab;
      background: var(--el-fill-color-light);
      border: 0;
      border-radius: var(--el-border-radius-base);

      &:active {
        cursor: grabbing;
      }
    }

    :deep(.canvasSelectBox) {
      touch-action: none;
    }

    :deep(.toolBoxControl) {
      display: none;
    }

    :deep(.i-dialog-footer) {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      align-items: center;
      height: auto !important;
      margin: 16px 0 0 !important;

      input {
        position: absolute;
      }

      .btn-group {
        margin-left: auto;
      }
    }
  }

  .dark {
    .cutter-container {
      :deep(.toolBox) {
        border: transparent;
      }

      :deep(.dialogMain) {
        background-color: transparent !important;
      }

      :deep(.i-dialog-footer) {
        .btn {
          background-color: var(--el-color-primary) !important;
          border: transparent;
        }
      }
    }
  }
</style>
