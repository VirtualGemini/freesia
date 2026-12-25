import { inject, provide, ref, watch, type InjectionKey, type Ref } from 'vue'
import { useRoute } from 'vue-router'

const visibility: InjectionKey<Map<string, Ref<boolean>>> = Symbol('search-bar-visibility')

// Tab lifetime is independent of KeepAlive. Never persist filters or cache a page to keep its bar open.
export function provideSearchBarVisibility(openedPaths: () => string[]) {
  const bars = new Map<string, Ref<boolean>>()
  provide(visibility, bars)
  watch(openedPaths, (paths) => {
    for (const path of bars.keys()) {
      if (!paths.includes(path)) bars.delete(path)
    }
  })
}

export function useSearchBarVisibility() {
  const bars = inject(visibility, null)
  const path = useRoute().path
  const visible = bars?.get(path) ?? ref(false)
  bars?.set(path, visible)
  return visible
}
