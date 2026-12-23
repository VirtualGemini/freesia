import { nextTick } from 'vue'
import { useTheme } from '@/hooks/core/useTheme'
import { SystemThemeEnum } from '@/enums/appEnum'
import { useSettingStore } from '@/store/modules/setting'
const { LIGHT, DARK } = SystemThemeEnum

export function themeAnimation() {
  switchThemeWithMotion(useSettingStore().systemThemeType === LIGHT ? DARK : LIGHT)
}

export function switchThemeWithMotion(mode: SystemThemeEnum) {
  const { switchThemeStyles, preferredTheme } = useTheme()
  const target = mode === SystemThemeEnum.AUTO ? preferredTheme() : mode
  if (
    target === useSettingStore().systemThemeType ||
    !document.startViewTransition ||
    window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  ) {
    switchThemeStyles(mode)
    return
  }
  // Capture the new colors only after Vue updates the existing page, without remounting it.
  const transition = document.startViewTransition(() => {
    switchThemeStyles(mode, transition.finished)
    return nextTick()
  })
}

/**
 * 切换主题过渡效果
 * @param enable 是否启用过渡效果
 */
export const toggleTransition = (enable: boolean) => {
  const body = document.body

  if (enable) {
    body.classList.add('theme-change')
  } else {
    setTimeout(() => {
      body.classList.remove('theme-change')
    }, 300)
  }
}
