import { onMounted, shallowRef } from 'vue'
import { fetchLogOptions, type LogOptions } from '@/api/log'

export function useLogOptions(kind: 'login' | 'operation') {
  const options = shallowRef<LogOptions>()
  let generation = 0
  async function loadOptions() {
    const id = ++generation
    const result = await fetchLogOptions(kind).catch(() => undefined)
    if (id === generation) options.value = result
  }
  function select(field: keyof LogOptions) {
    return {
      options: (options.value?.[field] ?? []).map((value) => ({ label: value, value })),
      clearable: true,
      filterable: true
    }
  }
  onMounted(loadOptions)
  return { loadOptions, select }
}
