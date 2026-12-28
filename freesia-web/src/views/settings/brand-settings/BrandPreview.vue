<template>
  <ElDialog
    v-model="visible"
    :title="t('brand.preview')"
    class="brand-preview-dialog"
    :width="dialogWidth"
    align-center
    append-to-body
    destroy-on-close
    @open="resetPreview"
    @closed="target = undefined"
  >
    <div class="flex justify-center mb-4">
      <ViewportSwitch v-model="device" :widths="widths" />
    </div>
    <div ref="screen" class="preview-shell" :style="shellStyle">
      <iframe
        class="preview-frame"
        ref="frame"
        :title="t('brand.preview')"
        sandbox="allow-same-origin"
        srcdoc="<!doctype html><html><head></head><body></body></html>"
        :style="frameStyle"
        @load="mountFrame"
      />
      <Teleport v-if="target" :to="target">
        <Login :preview="preview" />
      </Teleport>
    </div>
  </ElDialog>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { usePreferredReducedMotion } from '@vueuse/core'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { type BrandValues } from '@/config/product'
  import { freesiaViolet } from '@/config/modules/themeColors'
  import { changeLanguageWithMotion } from '@/utils/ui/language-motion'
  import { setElementThemeColor } from '@/utils/ui/colors'
  import { useSettingStore } from '@/store/modules/setting'
  import type { LoginPreview } from '@/components/core/views/login/preview'
  import Login from '@/views/auth/login/index.vue'

  const visible = defineModel<boolean>({ required: true })
  const props = defineProps<{ draft: BrandValues }>()

  const { t, locale } = useI18n()
  const settings = useSettingStore()
  const dark = ref(settings.isDark)
  const language = ref(locale.value)
  const color = ref('')
  function resetPreview() {
    dark.value = settings.isDark
    color.value = ''
    language.value = locale.value
    const { width, height } = viewport
    device.value =
      width.value < 640
        ? 'mobile'
        : width.value <= 1180 && height.value > width.value
          ? 'tablet'
          : 'desktop'
  }
  const preview = computed<LoginPreview>(() => ({
    values: props.draft,
    dark: dark.value,
    color: color.value,
    language: language.value,
    toggleTheme: () => {
      dark.value = !dark.value
    },
    changeLanguage: (value) => {
      if (language.value === value || !target.value) return
      void changeLanguageWithMotion(
        () => {
          language.value = value
        },
        settings.languageTransition,
        target.value.ownerDocument
      )
    },
    changeColor: (value) => {
      color.value = value
    }
  }))
  const screen = ref<HTMLElement>()
  const target = shallowRef<HTMLElement>()
  const viewport = useViewportSize()
  const frame = ref<HTMLIFrameElement>()
  const motion = usePreferredReducedMotion()
  // Keep each device in its actual login breakpoint. A compact 3:4 tablet
  // leaves room for the full form without shrinking it into a 1080px canvas.
  const widths = { desktop: 1280, tablet: 648, mobile: 390 }
  const heights = { desktop: 720, tablet: 864, mobile: 844 }
  type Device = keyof typeof widths
  const device = ref<Device>('desktop')
  const displayed = ref<Device>(device.value)
  function geometry(key: Device) {
    const width = widths[key]
    const height = heights[key]
    // Measure against the host, never the animating dialog. Reserve 12px
    // outside plus 16px inside per side and space for the header and tabs.
    const availableWidth = viewport.width.value - 56
    const availableHeight = viewport.height.value - 144
    const scale = Math.max(0, Math.min(1.125, availableWidth / width, availableHeight / height))
    return { width, height, scale }
  }
  const dialogWidth = computed(() => {
    const { width, scale } = geometry(device.value)
    return Math.max(280, width * scale + 32) + 'px'
  })
  const shellStyle = computed(() => {
    const { width, height, scale } = geometry(device.value)
    return { width: width * scale + 'px', height: height * scale + 'px' }
  })
  const frameStyle = computed(() => {
    const { width, height, scale } = geometry(displayed.value)
    return {
      width: width + 'px',
      height: height + 'px',
      transform: 'translate(-50%, -50%) scale(' + scale + ')'
    }
  })

  // Swap the viewport only at zero opacity. Interrupted switches resume at
  // the current opacity instead of briefly exposing the previous layout.
  watch([device, motion, target], async ([next, preference, body], _, onCleanup) => {
    const node = frame.value
    const opacity = node ? getComputedStyle(node).opacity : '1'
    node?.getAnimations().forEach((animation) => animation.cancel())
    if (!node || !body || preference === 'reduce') {
      displayed.value = next
      return
    }
    if (next === displayed.value && opacity === '1') return
    let cancelled = false
    onCleanup(() => {
      cancelled = true
    })
    const fade = node.animate([{ opacity }, { opacity: 0 }], { duration: 90, fill: 'forwards' })
    await fade.finished.catch(() => {})
    if (cancelled) return
    displayed.value = next
    await nextTick()
    if (cancelled) return
    fade.cancel()
    node.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 230, easing: 'ease-in-out' })
  })

  // A blank viewport runs no app bootstrap or scripts. Vue renders the actual login
  // component here, with its own media queries, stylesheet cascade and theme tokens.
  async function mountFrame(event: Event) {
    const frame = event.target as HTMLIFrameElement
    const doc = frame.contentDocument
    if (!doc) return
    const styles = document.head.querySelectorAll('style,link[rel="stylesheet"]')
    await Promise.all(
      Array.from(styles, (node) => {
        const copy = node.cloneNode(true) as HTMLElement
        const ready =
          copy.tagName === 'LINK'
            ? new Promise<void>((resolve) => {
                copy.onload = copy.onerror = () => resolve()
              })
            : undefined
        doc.head.append(copy)
        return ready
      })
    )
    if (frame.isConnected && frame.contentDocument === doc) target.value = doc.body
  }
  watchEffect(
    () => {
      if (!target.value) return
      const root = target.value.ownerDocument.documentElement
      root.lang = language.value
      root.classList.toggle('dark', dark.value)
      screen.value?.style.setProperty(
        '--preview-bg',
        getComputedStyle(target.value).backgroundColor
      )
      root.style.setProperty(
        '--custom-radius',
        document.documentElement.style.getPropertyValue('--custom-radius')
      )
      setElementThemeColor(
        color.value || freesiaViolet,
        dark.value,
        color.value ? undefined : props.draft[dark.value ? 'darkColor' : 'lightColor'] || undefined,
        root.style
      )
    },
    { flush: 'sync' }
  )
</script>
<style scoped lang="scss">
  :global(.brand-preview-dialog .el-dialog__body) {
    padding: 0 !important;
  }

  :global(.el-dialog.brand-preview-dialog) {
    width: var(--el-dialog-width) !important;
    max-width: calc(100vw - 24px);
  }

  .preview-shell {
    position: relative;
    margin-inline: auto;
    overflow: hidden;
    background: var(--preview-bg);
    border-radius: var(--el-border-radius-base);
    box-shadow: 0 0 0 1px var(--el-border-color);
  }

  @media (prefers-reduced-motion: no-preference) {
    :global(.el-dialog.brand-preview-dialog),
    .preview-shell {
      transition:
        width 320ms cubic-bezier(0.4, 0, 0.2, 1),
        height 320ms cubic-bezier(0.4, 0, 0.2, 1);
    }
  }

  .preview-frame {
    position: absolute;
    top: 50%;
    left: 50%;
    max-width: none;
    border: 0;
  }
</style>
