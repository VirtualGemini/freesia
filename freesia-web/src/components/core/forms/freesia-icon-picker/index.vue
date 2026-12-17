<template>
  <DefinePanel>
    <IconPickerPanel
      ref="panel"
      v-if="open"
      :model-value="modelValue"
      :icons="icons"
      :title="title"
      :subtitle="subtitle"
      :page-size="pageSize"
      :account-id="accountId"
      @select="select"
      @cancel="close"
    />
  </DefinePanel>
  <ElPopover
    ref="popover"
    v-model:visible="desktopOpen"
    trigger="click"
    placement="bottom-start"
    :width="488"
    :show-arrow="false"
    :hide-after="0"
    :disabled="disabled || mobile"
    :persistent="false"
    :offset="8"
    :trigger-keys="[]"
    :popper-options="popperOptions"
    :popper-class="['freesia-icon-picker-popover', popperClass || '']"
    :popper-style="{ padding: '0', '--picker-room': `${room}px` }"
  >
    <template #reference>
      <div
        class="freesia-icon-picker"
        v-bind="$attrs"
        :class="{ 'is-disabled': disabled, 'is-open': open }"
      >
        <button
          ref="trigger"
          type="button"
          :disabled="disabled"
          :aria-label="`${title || t('common.iconPicker.title')}: ${modelValue || label}`"
          aria-haspopup="dialog"
          :aria-expanded="open"
          @click="openMobile"
        >
          <FreesiaSvgIcon :icon="modelValue?.startsWith('ri:') ? modelValue : defaultIcon" />
          <span :class="{ 'is-placeholder': !modelValue }">{{ modelValue || label }}</span>
          <FreesiaSvgIcon :icon="open ? 'ri:arrow-up-s-line' : 'ri:arrow-down-s-line'" />
        </button>
        <button
          v-if="clearable && modelValue && !disabled"
          type="button"
          class="freesia-icon-picker__clear"
          :aria-label="t('common.iconPicker.clear')"
          @click.stop="select('')"
        >
          <FreesiaSvgIcon icon="ri:close-circle-line" />
        </button>
      </div>
    </template>
    <ReusePanel v-if="!mobile" />
  </ElPopover>
  <ElDrawer
    v-if="mobile"
    v-model="open"
    direction="btt"
    @opened="panel?.focusSearch()"
    :title="title || t('common.iconPicker.title')"
    :with-header="false"
    size="auto"
    append-to-body
    destroy-on-close
    class="freesia-icon-sheet"
    body-class="freesia-icon-sheet__body"
  >
    <ReusePanel />
  </ElDrawer>
</template>

<script setup lang="ts">
  import { createReusableTemplate, useMediaQuery } from '@vueuse/core'
  import type { PopoverInstance } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { useAccountStore } from '@/store/modules/user'
  import IconPickerPanel from './IconPickerPanel.vue'
  import { rememberIcon } from './recent'

  defineOptions({ name: 'FreesiaIconPicker', inheritAttrs: false })
  const props = withDefaults(
    defineProps<{
      modelValue?: string
      placeholder?: string
      disabled?: boolean
      clearable?: boolean
      title?: string
      subtitle?: string
      defaultIcon?: string
      popperClass?: string
      pageSize?: number
      icons?: readonly string[]
    }>(),
    { clearable: true, defaultIcon: 'ri:apps-2-line' }
  )
  const emit = defineEmits<{ 'update:modelValue': [value: string] }>()
  const [DefinePanel, ReusePanel] = createReusableTemplate()
  const { t } = useI18n()
  const account = useAccountStore()
  const accountId = computed(() => (account.canReadUserCache ? account.activeUserId : ''))
  const label = computed(() => props.placeholder || t('common.iconPicker.placeholder'))
  const mobile = useMediaQuery('(max-width: 768px)')
  const open = ref(false)
  const trigger = ref<HTMLButtonElement>()
  const popover = ref<PopoverInstance>()
  const panel = ref<InstanceType<typeof IconPickerPanel>>()
  const { top, bottom, update } = useElementBounding(trigger)
  const { height } = useWindowSize()
  const room = computed(() => Math.max(354, top.value - 20, height.value - bottom.value - 20))
  // The recent row appears after the catalogue resolves and disappears on search.
  useResizeObserver(
    () => panel.value?.$el,
    () => popover.value?.popperRef?.popperInstanceRef?.update()
  )
  const desktopOpen = computed({
    get: () => open.value && !mobile.value,
    set: (value) => {
      if (value) update()
      if (!mobile.value && !props.disabled) open.value = value
    }
  })
  const popperOptions = {
    modifiers: [{ name: 'preventOverflow', options: { altAxis: true, padding: 8, tether: false } }]
  }
  watch([mobile, accountId, () => props.disabled], () => {
    open.value = false
  })

  function openMobile() {
    if (mobile.value && !props.disabled) open.value = true
  }
  function close() {
    open.value = false
    trigger.value?.focus({ preventScroll: true })
  }
  function select(value: string) {
    if (props.disabled) return
    if (value) rememberIcon(accountId.value, value)
    emit('update:modelValue', value)
    close()
  }
</script>

<style lang="scss">
  @use './style';
</style>
