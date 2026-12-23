<!-- 更多按钮 -->
<template>
  <div>
    <ElDropdown v-if="visibleItems.length" :persistent="false" :trigger="touch ? 'click' : 'hover'">
      <FreesiaIconButton
        role="button"
        :aria-label="t('table.actions.more')"
        icon="ri:more-2-fill"
        class="!size-8 bg-g-200 dark:bg-g-300/45 text-sm"
      />
      <template #dropdown>
        <ElDropdownMenu v-spring="'.el-dropdown-menu__item'">
          <ElDropdownItem
            v-for="item in visibleItems"
            :key="item.key"
            :disabled="item.disabled"
            @click="handleClick(item)"
          >
            <div class="flex-c gap-2" :style="{ color: item.color }">
              <FreesiaSvgIcon v-if="item.icon" :icon="item.icon" />
              <span>{{ resolveLabel(item.label) }}</span>
            </div>
          </ElDropdownItem>
        </ElDropdownMenu>
      </template>
    </ElDropdown>
  </div>
</template>

<script setup lang="ts">
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { useMediaQuery } from '@vueuse/core'
  import { useAuth } from '@/hooks/core/useAuth'
  import { useI18n } from 'vue-i18n'

  defineOptions({ name: 'FreesiaButtonMore' })

  const touch = useMediaQuery('(hover: none)')
  const { hasAuth } = useAuth()
  const { t, te, locale } = useI18n()

  export interface ButtonMoreItem {
    /** 按钮标识，可用于点击事件 */
    key: string | number
    /** 按钮文本 */
    label: string
    onSelect?: () => void
    /** 是否禁用 */
    disabled?: boolean
    /** 权限标识 */
    auth?: string
    /** 图标组件 */
    icon?: string
    /** 文本颜色 */
    color?: string
    /** 图标颜色（优先级高于 color） */
    iconColor?: string
  }

  interface Props {
    /** 下拉项列表 */
    list: ButtonMoreItem[]
    /** 整体权限控制 */
    auth?: string
  }

  const props = withDefaults(defineProps<Props>(), {})

  const visibleItems = computed(() =>
    props.auth && !hasAuth(props.auth)
      ? []
      : props.list.filter((item) => !item.auth || hasAuth(item.auth))
  )

  const emit = defineEmits<{
    (e: 'click', item: ButtonMoreItem): void
  }>()

  const resolveLabel = (label: string) => {
    void locale.value
    return te(label) ? t(label) : label
  }

  const handleClick = (item: ButtonMoreItem) => {
    if (item.disabled || !visibleItems.value.includes(item)) return
    if (item.onSelect) return item.onSelect()
    emit('click', item)
  }
</script>
