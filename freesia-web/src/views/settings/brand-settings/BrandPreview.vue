<template>
  <ElDialog
    v-model="visible"
    :title="t('brand.preview')"
    width="min(1100px,94vw)"
    align-center
    append-to-body
    destroy-on-close
    @closed="target = undefined"
  >
    <div class="flex flex-wrap items-center justify-center gap-4 mb-4">
      <ViewportSwitch v-model="device" :widths="widths" />
      <ElSwitch v-model="dark" :active-text="t('brand.dark')" :inactive-text="t('brand.light')" />
    </div>
    <div ref="screen" class="preview-screen">
      <div
        class="preview-frame"
        :style="{ width: width * scale + 'px', height: height * scale + 'px' }"
      >
        <iframe
          :title="t('brand.preview')"
          sandbox="allow-same-origin"
          tabindex="-1"
          inert
          srcdoc="<!doctype html><html><head></head><body></body></html>"
          :style="{ width: width + 'px', height: height + 'px', transform: 'scale(' + scale + ')' }"
          @load="mountFrame"
        />
        <Teleport v-if="target" :to="target">
          <Login :preview="{ values: draft, dark }" />
        </Teleport>
      </div>
    </div>
  </ElDialog>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { useElementSize } from '@vueuse/core'
  import { type BrandValues } from '@/config/product'
  import { freesiaViolet } from '@/config/modules/themeColors'
  import { setElementThemeColor } from '@/utils/ui/colors'
  import { useSettingStore } from '@/store/modules/setting'
  import Login from '@/views/auth/login/index.vue'

  const visible = defineModel<boolean>({ required: true })
  const props = defineProps<{ draft: BrandValues }>()
  const { t } = useI18n()
  const widths = { desktop: 1440, tablet: 820, mobile: 390 }
  const heights = { desktop: 900, tablet: 1080, mobile: 844 }
  const device = ref<keyof typeof widths>('desktop')
  const dark = ref(useSettingStore().isDark)
  const screen = ref<HTMLElement>()
  const target = shallowRef<HTMLElement>()
  const size = useElementSize(screen)
  const width = computed(() => widths[device.value])
  const height = computed(() => heights[device.value])
  const scale = computed(() =>
    Math.min(1, size.width.value / width.value, size.height.value / height.value)
  )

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
  .preview-screen {
    display: grid;
    place-items: center;
    height: 68dvh;
  }

  .preview-frame {
    overflow: hidden;
    border-radius: var(--el-border-radius-base);
    box-shadow: 0 0 0 1px var(--el-border-color);
  }

  iframe {
    display: block;
    pointer-events: none;
    border: 0;
    transform-origin: top left;
  }

  @media (prefers-reduced-motion: no-preference) {
    .preview-frame,
    iframe {
      transition:
        width 0.28s ease,
        height 0.28s ease,
        transform 0.28s ease;
    }
  }
</style>
