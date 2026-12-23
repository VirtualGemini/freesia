import { ElLoading } from 'element-plus'
import type { ObjectDirective } from 'vue'

// Keep the outgoing mask centered on the loading layout. Rows, pagination and
// form fields can all resize its host before Element Plus finishes fading out.
export const stableLoading: ObjectDirective<HTMLElement, boolean> = {
  ...ElLoading.directive,
  beforeUpdate(el, { oldValue, value }) {
    if (!oldValue || value) return
    const mask = el.querySelector<HTMLElement>(':scope > .el-loading-mask:last-child')
    if (!mask) return
    const { width, height } = mask.getBoundingClientRect()
    mask.style.width = `${width}px`
    mask.style.height = `${height}px`
  }
}
