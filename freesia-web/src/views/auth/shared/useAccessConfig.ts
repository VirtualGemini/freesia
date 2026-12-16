import { fetchGetAccessConfig } from '@/api/auth'

/** An unavailable configuration is not a decision to disable recovery or a login channel. */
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
