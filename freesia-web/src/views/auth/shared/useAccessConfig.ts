import { fetchGetAccessConfig } from '@/api/auth'

/** Loading or retrying sign-in options must not block password sign-in or recovery. */
export function useAccessConfig() {
  const config = ref<Api.Auth.AccessConfig | null>(null)
  const loadingConfig = ref(false)
  const configFailed = ref(false)

  const loadConfig = async () => {
    if (loadingConfig.value) return
    loadingConfig.value = true
    configFailed.value = false
    try {
      config.value = await fetchGetAccessConfig()
    } catch {
      configFailed.value = true
    } finally {
      loadingConfig.value = false
    }
  }

  onMounted(loadConfig)
  return { config, loadingConfig, configFailed, loadConfig }
}
