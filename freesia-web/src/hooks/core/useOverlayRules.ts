import { computed, type MaybeRef, unref } from 'vue'
import type { FormItemRule, FormRules } from 'element-plus'

/**
 * Element Plus restores focus before rendering the closing slot. Read visibility
 * when the field validates, not when the input last rendered. An empty trigger
 * list skips automatic events without removing required marks or submit rules.
 */
export function useOverlayRules(visible: () => boolean, rules: MaybeRef<FormRules>) {
  const guard = (rule: FormItemRule): FormItemRule => ({
    ...rule,
    get trigger() {
      return visible() ? rule.trigger : []
    }
  })
  return computed<FormRules>(() =>
    Object.fromEntries(
      Object.entries(unref(rules)).map(([key, items]) => [
        key,
        Array.isArray(items) ? items.map(guard) : items && guard(items)
      ])
    )
  )
}
