import { fetchGetAccessConfig } from '@/api/auth'

// Share only public sign-in options during quick switches between the two login screens.
let cached: Api.Auth.AccessConfig | null = null
let expiresAt = 0
let pending: Promise<Api.Auth.AccessConfig> | undefined

/** Loading or retrying sign-in options must not block password sign-in or recovery. */
export function useAccessConfig() {
  const config = ref(Date.now() < expiresAt ? cached : null)
  const configFailed = ref(false)

  const loadConfig = async () => {
    if (config.value) return
    configFailed.value = false
    try {
      pending ??= fetchGetAccessConfig().finally(() => {
        pending = undefined
      })
      cached = await pending
      expiresAt = Date.now() + 30_000
      config.value = cached
    } catch {
      configFailed.value = true
    }
  }

  onMounted(loadConfig)
  return { config, configFailed, loadConfig }
}
