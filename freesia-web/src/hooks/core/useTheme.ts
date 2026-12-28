/**
 * useTheme - 系统主题管理
 *
 * 提供完整的主题切换和管理功能，支持亮色、暗色和自动模式。
 * 自动处理主题切换时的过渡效果，确保切换流畅无闪烁。
 *
 * ## 主要功能
 *
 * 1. 主题切换 - 支持亮色、暗色、自动三种主题模式
 * 2. 自动模式 - 根据系统偏好自动切换主题
 * 3. 颜色适配 - 自动调整主题色的明暗变体（9 个层级）
 * 4. 过渡优化 - 切换时临时禁用过渡效果，避免闪烁
 * 5. 状态持久化 - 主题设置自动保存到 store
 *
 * ## 使用示例
 *
 * ```typescript
 * const { switchThemeStyles } = useTheme()
 *
 * // 切换到暗色主题
 * switchThemeStyles(SystemThemeEnum.DARK)
 *
 * // 切换到亮色主题
 * switchThemeStyles(SystemThemeEnum.LIGHT)
 *
 * // 切换到自动模式（跟随系统）
 * switchThemeStyles(SystemThemeEnum.AUTO)
 * ```
 *
 * @module useTheme
 */

import { useSettingStore } from '@/store/modules/setting'
import { SystemThemeEnum } from '@/enums/appEnum'
import AppConfig from '@/config'
import { isValidHexColor } from '@/utils/ui'
import { logger } from '@/utils/sys/logger'
import { $t } from '@/locales'
import { useEventListener } from '@vueuse/core'

// A damaged saved preference is not an input error. Try the existing default before notifying.
export function applyThemeColor(color: string, source: 'saved' | 'selection'): boolean {
  if (!isValidHexColor(color)) {
    logger.error('invalidHex')
    if (source === 'selection') {
      ElMessage.warning($t('common.colorInvalid'))
      return false
    }
    color = AppConfig.systemMainColor[0]
  }
  try {
    useSettingStore().setElementTheme(`#${color.trim().replace(/^#/, '').toUpperCase()}`, source)
    return true
  } catch (error) {
    logger.error('themeColorApply', error instanceof Error ? error.name : undefined)
    ElMessage.warning($t('common.colorApplyFailed'))
    return false
  }
}

let switchVersion = 0

// Read the preference on demand. Only the app root subscribes to OS changes.
export function useTheme() {
  const settingStore = useSettingStore()
  const preferredTheme = () =>
    window.matchMedia('(prefers-color-scheme: dark)').matches
      ? SystemThemeEnum.DARK
      : SystemThemeEnum.LIGHT

  const switchThemeStyles = (mode: SystemThemeEnum, finished?: Promise<unknown>) => {
    const theme = mode === SystemThemeEnum.AUTO ? preferredTheme() : mode
    const root = document.documentElement
    if (root.classList.contains('dark') !== (theme === SystemThemeEnum.DARK)) {
      // Restoring transitions restyles the entire page. Keep it out of the moving frames.
      const version = ++switchVersion
      const restore = () => {
        if (version === switchVersion) root.removeAttribute('data-theme-switching')
      }
      root.setAttribute('data-theme-switching', '')
      root.className = AppConfig.systemThemeStyles[theme].className
      if (finished) void finished.then(restore, restore)
      else requestAnimationFrame(() => requestAnimationFrame(restore))
    }
    settingStore.setGlopTheme(theme, mode)
    applyThemeColor(settingStore.systemThemeColor, 'saved')
  }

  return { switchThemeStyles, preferredTheme }
}

export function initializeTheme() {
  const store = useSettingStore()
  const { switchThemeStyles } = useTheme()
  switchThemeStyles(store.systemThemeMode)
  document.documentElement.style.setProperty('--custom-radius', `${store.customRadius}rem`)

  useEventListener(window.matchMedia('(prefers-color-scheme: dark)'), 'change', () => {
    if (store.systemThemeMode === SystemThemeEnum.AUTO) switchThemeStyles(SystemThemeEnum.AUTO)
  })
}
