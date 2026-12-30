import type { Ref } from 'vue'
import { useFilterOptions } from '@/hooks/core/useFilterOptions'
import type { LogOptions } from '@/api/log'

interface LogFilterOptions extends Partial<LogOptions> {
  httpStatuses?: number[]
}

export type LogFilterSelect = ReturnType<typeof useLogOptions>['select']

export function useLogOptions(
  active: Readonly<Ref<boolean>>,
  visible: Readonly<Ref<boolean>>,
  load: () => Promise<LogFilterOptions>
) {
  const { options, loading, refresh } = useFilterOptions(active, visible, load)

  function select(field: keyof LogFilterOptions) {
    return {
      options: (options.value?.[field] ?? []).map((value) => ({ label: String(value), value })),
      loading: loading.value,
      clearable: true,
      filterable: true
    }
  }
  return { select, refresh }
}
