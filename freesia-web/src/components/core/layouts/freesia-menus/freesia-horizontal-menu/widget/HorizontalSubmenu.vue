<template>
  <ElSubMenu v-menu-spring v-if="hasChildren" :index="item.path || item.meta.title" class="!p-0">
    <template #title>
      <FreesiaSvgIcon
        v-if="item.meta.icon"
        :icon="item.meta.icon"
        :color="theme?.iconColor"
        class="mr-1 text-lg"
      />
      <span class="text-md">{{ formatMenuTitle(item.meta.title, item.meta.titleI18n) }}</span>
      <div v-if="item.meta.showBadge" class="freesia-badge freesia-badge-horizontal" />
      <div v-if="item.meta.showTextBadge" class="freesia-text-badge">
        {{ item.meta.showTextBadge }}
      </div>
    </template>

    <!-- 递归调用自身处理子菜单 -->
    <HorizontalSubmenu
      v-for="child in filteredChildren"
      :key="child.path"
      :item="child"
      :theme="theme"
      :is-mobile="isMobile"
      :level="level + 1"
      @close="closeMenu"
    />
  </ElSubMenu>

  <ElMenuItem
    v-menu-spring
    v-else-if="isNavigableRoute"
    :index="isExternalLink(item) ? undefined : item.path || item.meta.title"
    @click="goPage(item)"
  >
    <FreesiaSvgIcon
      v-if="item.meta.icon"
      :icon="item.meta.icon"
      :color="theme?.iconColor"
      class="mr-1 text-lg"
      :style="{ color: theme.iconColor }"
    />
    <span class="text-md">{{ formatMenuTitle(item.meta.title, item.meta.titleI18n) }}</span>
    <div
      v-if="item.meta.showBadge"
      class="freesia-badge"
      :style="{ right: level === 0 ? '10px' : '20px' }"
    />
    <div v-if="item.meta.showTextBadge && level !== 0" class="freesia-text-badge">
      {{ item.meta.showTextBadge }}
    </div>
  </ElMenuItem>
</template>

<script lang="ts" setup>
  import { vMenuSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { computed, type PropType } from 'vue'
  import { AppRouteRecord } from '@/types/router'
  import { handleMenuJump, isExternalLink, isVisibleNavigableRoute } from '@/utils/navigation'
  import { formatMenuTitle } from '@/utils/router'

  const props = defineProps({
    item: {
      type: Object as PropType<AppRouteRecord>,
      required: true
    },
    theme: {
      type: Object,
      default: () => ({})
    },
    isMobile: Boolean,
    level: {
      type: Number,
      default: 0
    }
  })

  const emit = defineEmits(['close'])

  // 过滤后的子菜单项（不包含隐藏的）
  const filteredChildren = computed(() => {
    return props.item.children?.filter((child) => !child.meta.isHide) || []
  })

  // 父菜单如果本身就是页面，则即使没有可见子菜单也应该保留为菜单项。
  const isNavigableRoute = computed(() => isVisibleNavigableRoute(props.item))

  // 计算当前项是否有可见的子菜单
  const hasChildren = computed(() => {
    return filteredChildren.value.length > 0
  })

  const goPage = (item: AppRouteRecord) => {
    closeMenu()
    // 内部页面由 ElMenu 在路由确认后高亮，外链不参与路由导航。
    if (isExternalLink(item)) handleMenuJump(item)
  }

  const closeMenu = () => {
    emit('close')
  }
</script>

<style scoped>
  :deep(.el-sub-menu__title .el-sub-menu__icon-arrow) {
    right: 10px !important;
  }
</style>
