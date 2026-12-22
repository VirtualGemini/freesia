<template>
  <ElDropdown
    ref="dropdown"
    :trigger="touch ? 'click' : 'hover'"
    placement="bottom-end"
    :show-timeout="50"
    :popper-options="{ modifiers: [{ name: 'preventOverflow', options: { padding: 12 } }] }"
    popper-class="langDropDownStyle"
    :aria-busy="saving"
    :persistent="false"
    :hide-on-click="false"
    @visible-change="onVisible"
    @command="choose"
  >
    <FreesiaIconButton icon="ri:time-zone-line" :aria-label="t('label')" :title="preview" />
    <template #dropdown>
      <ElDropdownMenu class="flex flex-row-reverse" @keydown.capture="navigate">
        <ElScrollbar :max-height="height" class="zone-areas" @mouseleave="cancelHover">
          <div v-spring="'.el-dropdown-menu__item'">
            <div v-for="area in groups" :key="area.value" class="lang-btn-item">
              <ElDropdownItem
                :command="area.value"
                :data-area="area.value"
                :aria-current="area === current"
                aria-haspopup="menu"
                :aria-expanded="area === active"
                @mouseenter="!touch && hover(area.value)"
              >
                <span class="menu-txt flex-1">{{ area.label }}</span>
                <FreesiaSvgIcon v-if="area === current" icon="ri:check-fill" />
              </ElDropdownItem>
            </div>
            <div v-if="menuSelected && menuSelected !== 'UTC' && !current" class="lang-btn-item">
              <ElDropdownItem
                :command="menuSelected"
                aria-current="true"
                @mouseenter="!touch && hover()"
              >
                <span class="menu-txt flex-1">{{ menuSelected }}</span>
                <FreesiaSvgIcon icon="ri:check-fill" />
              </ElDropdownItem>
            </div>
          </div>
        </ElScrollbar>
        <ElScrollbar
          v-if="active"
          ref="cityMenu"
          :key="active.value"
          :max-height="height"
          class="zone-cities mr-1.5 border-r-d pr-1.5"
          role="menu"
          :aria-label="active.label"
        >
          <div v-spring="'.el-dropdown-menu__item'">
            <div v-for="city in locations" :key="city.value" class="lang-btn-item">
              <ElDropdownItem
                :command="city.command"
                :title="city.value"
                :disabled="!city.offset"
                :aria-current="city.selected"
              >
                <span class="zone-label flex flex-1 items-center justify-between gap-x-3">
                  <span>{{ city.label }}</span>
                  <span class="shrink-0 text-xs text-g-500 tabular-nums">{{ city.offset }}</span>
                </span>
                <span class="ml-2 w-3.5 shrink-0">
                  <FreesiaSvgIcon v-if="city.selected" icon="ri:check-fill" />
                </span>
              </ElDropdownItem>
            </div>
          </div>
        </ElScrollbar>
      </ElDropdownMenu>
    </template>
  </ElDropdown>
</template>

<script setup lang="ts">
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { useMediaQuery, useTimeoutFn } from '@vueuse/core'
  import type { DropdownInstance, ScrollbarInstance } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { deviceTimeZone, formatDisplayTime } from '@/utils/time'
  import { timeZoneGroups, zoneLabel, zoneOffset } from '@/utils/time-zones'

  const props = defineProps<{ selected: string | null; saving: boolean }>()
  const emit = defineEmits<{ select: [zone: string | null] }>()
  const { t, locale } = useI18n({
    useScope: 'local',
    messages: {
      zh: { label: '显示时区', auto: '自动检测' },
      en: { label: 'Display time zone', auto: 'Auto-detect' }
    }
  })
  const touch = useMediaQuery('(hover: none)')
  const dropdown = ref<DropdownInstance>()
  const cityMenu = ref<ScrollbarInstance>()
  const height = 'min(404px, 65vh)'
  const now = ref(new Date())
  // Keep the departing menu stable even when the preference is saved before it fades out.
  const menuSelected = ref(props.selected)
  const detected = ref(deviceTimeZone())
  const automatic = computed(() => ({
    value: 'auto',
    label: t('auto'),
    children: [{ value: detected.value, label: zoneLabel(detected.value, locale.value) }]
  }))
  const regions = computed(() => timeZoneGroups(menuSelected.value, locale.value))
  const groups = computed(() => [automatic.value, ...regions.value])
  const current = computed(() =>
    menuSelected.value === null
      ? automatic.value
      : regions.value.find((area) =>
          area.children.some((city) => city.value === menuSelected.value)
        )
  )
  const preview = computed(() => {
    const label = props.selected ? zoneLabel(props.selected, locale.value) : t('auto')
    if (props.selected && !zoneOffset(props.selected, now.value)) return props.selected
    return `${t('label')}: ${label} · ${formatDisplayTime(now.value)}`
  })
  const activeKey = ref<string>()
  const active = computed(() => groups.value.find((area) => area.value === activeKey.value))
  const locations = computed(() =>
    active.value?.children.map((city) => {
      // The detected location is a preview, not a fixed account preference.
      const zone = active.value === automatic.value ? null : city.value
      return {
        ...city,
        command: zone ?? '',
        selected: zone === menuSelected.value,
        offset: zoneOffset(city.value, now.value)
      }
    })
  )

  let open = false
  watch(
    () => props.selected,
    (selected) => {
      if (open) menuSelected.value = selected
    }
  )

  // Allow diagonal pointer movement from a group into its submenu.
  const { start: hover, stop: cancelHover } = useTimeoutFn(expand, 60, { immediate: false })

  function onVisible(visible: boolean) {
    cancelHover()
    open = visible
    if (!visible) return
    detected.value = deviceTimeZone()
    menuSelected.value = props.selected
    now.value = new Date()
    activeKey.value = current.value?.value
    nextTick(() => {
      const area = dropdown.value?.contentRef?.querySelector<HTMLElement>('[aria-expanded="true"]')
      area?.scrollIntoView({ block: 'nearest' })
      alignCities()
    })
  }

  function expand(area?: string) {
    if (activeKey.value === area) return
    activeKey.value = area
    nextTick(alignCities)
  }

  function alignCities() {
    dropdown.value?.popperRef?.updatePopper()
    const wrap = cityMenu.value?.wrapRef
    const selected = wrap?.querySelector<HTMLElement>('[aria-current=true]')
    if (wrap && selected)
      wrap.scrollTop = selected.offsetTop - (wrap.clientHeight - selected.offsetHeight) / 2
  }

  function choose(value: string) {
    cancelHover()
    const group = groups.value.find((area) => area.value === value)
    if (group) {
      expand(group.value)
      // Auto-detect applies immediately; leave the detected city visible for confirmation.
      if (group === automatic.value && !props.saving) emit('select', null)
      return
    }
    if (props.saving) return
    open = false
    dropdown.value?.popperRef?.onClose(undefined, 0)
    emit('select', value || null)
  }

  function navigate(event: KeyboardEvent) {
    const item = event.target
    if (!(item instanceof HTMLElement)) return
    if (event.key === 'ArrowLeft' && item.hasAttribute('aria-haspopup')) {
      event.preventDefault()
      event.stopPropagation()
      cancelHover()
      expand(item.dataset.area)
      nextTick(() => {
        const wrap = cityMenu.value?.wrapRef
        const target =
          wrap?.querySelector<HTMLElement>('[aria-current=true]') ??
          wrap?.querySelector<HTMLElement>('[role=menuitem]:not(.is-disabled)')
        target?.focus()
      })
    } else if (event.key === 'ArrowRight' && cityMenu.value?.wrapRef?.contains(item)) {
      event.preventDefault()
      event.stopPropagation()
      dropdown.value?.contentRef?.querySelector<HTMLElement>('[aria-expanded="true"]')?.focus()
    }
  }
</script>

<style lang="scss" scoped>
  .zone-areas {
    --freesia-slide-duration: 180ms;

    width: 148px;
  }

  .zone-cities {
    width: min(284px, calc(100vw - 192px));
    height: auto;
  }

  .zone-label {
    overflow-wrap: anywhere;
    white-space: normal;
  }

  @media (width <= 480px) {
    .zone-label {
      flex-direction: column;
      align-items: flex-start;
    }
  }
</style>
