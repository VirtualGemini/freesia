<template>
  <ElDialog
    v-model="visible"
    :title="t('brand.preview')"
    width="min(94vw, calc(121dvh + 40px))"
    align-center
    append-to-body
    destroy-on-close
    @open="dark = settings.isDark"
    @closed="target = undefined"
  >
    <div class="flex justify-center mb-4">
      <ViewportSwitch v-model="device" :widths="widths" />
    </div>
    <div ref="screen" class="preview-screen">
      <iframe
        class="preview-frame"
        :class="{ ready: target }"
        :title="t('brand.preview')"
        sandbox="allow-same-origin"
        srcdoc="<!doctype html><html><head></head><body></body></html>"
        :style="frameStyle"
        @load="mountFrame"
      />
      <Teleport v-if="target" :to="target">
        <Login :preview="{ values: draft, dark, toggleTheme }" />
      </Teleport>
    </div>
  </ElDialog>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { useElementSize } from '@vueuse/core'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { type BrandValues } from '@/config/product'
  import { freesiaViolet } from '@/config/modules/themeColors'
  import { setElementThemeColor } from '@/utils/ui/colors'
  import { useSettingStore } from '@/store/modules/setting'
  import Login from '@/views/auth/login/index.vue'

  const visible = defineModel<boolean>({ required: true })
  const props = defineProps<{ draft: BrandValues }>()
  const { t } = useI18n()
  const settings = useSettingStore()
  const dark = ref(settings.isDark)
  function toggleTheme() {
    dark.value = !dark.value
  }
  const screen = ref<HTMLElement>()
  const target = shallowRef<HTMLElement>()
  const size = useElementSize(screen)
  const viewport = useViewportSize()
  // Keep the desktop layout even on hosts below the login page's mobile breakpoint.
  const widths = computed(() => ({
    desktop: Math.max(1280, viewport.width.value),
    tablet: 820,
    mobile: 390
  }))
  const device = ref<'desktop' | 'tablet' | 'mobile'>('desktop')
  const frameStyle = computed(() => {
    const width = widths.value[device.value]
    const height = { desktop: (width * 9) / 16, tablet: 1080, mobile: 844 }[device.value]
    const scale = Math.min(1, size.width.value / width, size.height.value / height)
    return {
      '--brand-width': width * scale,
      '--brand-height': height * scale,
      '--brand-scale': scale || 1
    }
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
      root.classList.toggle('dark', dark.value)
      root.style.setProperty(
        '--custom-radius',
        document.documentElement.style.getPropertyValue('--custom-radius')
      )
      setElementThemeColor(
        freesiaViolet,
        dark.value,
        props.draft[dark.value ? 'darkColor' : 'lightColor'] || undefined,
        root.style
      )
    },
    { flush: 'sync' }
  )
</script>
<style scoped lang="scss">
  @property --brand-width {
    syntax: '<number>';
    inherits: false;
    initial-value: 0;
  }

  @property --brand-height {
    syntax: '<number>';
    inherits: false;
    initial-value: 0;
  }

  @property --brand-scale {
    syntax: '<number>';
    inherits: false;
    initial-value: 1;
  }

  .preview-screen {
    position: relative;
    height: min(68dvh, max(140px, 100dvh - 180px));
    overflow: clip;
    overflow-clip-margin: 2px;
  }

  // Derive the layout viewport from the interpolated visible rectangle.
  // No separate clipping box can outpace the page inside.
  .preview-frame {
    position: absolute;
    top: 50%;
    left: 50%;
    width: calc(var(--brand-width) * 1px / var(--brand-scale));
    max-width: none;
    height: calc(var(--brand-height) * 1px / var(--brand-scale));
    border: 0;
    border-radius: calc(var(--el-border-radius-base) / var(--brand-scale));
    box-shadow: 0 0 0 calc(1px / var(--brand-scale)) var(--el-border-color);
    transform: translate(-50%, -50%) scale(var(--brand-scale));

    @media (prefers-reduced-motion: no-preference) {
      &.ready {
        transition-timing-function: cubic-bezier(0.22, 1, 0.36, 1);
        transition-duration: 0.32s;
        transition-property: --brand-width, --brand-height, --brand-scale;
      }
    }
  }
</style>
