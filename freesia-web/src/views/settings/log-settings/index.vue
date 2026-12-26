<template>
  <div class="freesia-full-height policy-settings-page">
    <ElCard class="freesia-table-card">
      <div class="page-header">
        <h2 class="page-title">{{ label('title') }}</h2>
        <p class="page-desc">{{ label('description') }}</p>
      </div>
      <div v-stable-loading="loading" class="vs-list" :aria-busy="loading">
        <ElAlert v-if="failed" type="error" :closable="false" :title="label('loadFailed')" />
        <div v-if="policy" class="freesia-data-enter">
          <div v-for="section in sections" :key="section" class="vs-section">
            <div class="vs-section__head">
              <div class="vs-section__title">{{ label(section) }}</div>
              <ElButton
                v-if="canEdit(section)"
                :disabled="!!saving || loading"
                :aria-busy="saving === section"
                @click="save(section)"
                >{{ label('save') }}</ElButton
              >
            </div>
            <p class="vs-section__desc">{{
              section === 'cleanup' ? cleanupDescription : label(`${section}Desc`)
            }}</p>
            <div class="vs-section__fields" :inert="!!saving || undefined">
              <div v-if="section !== 'retention'" class="vs-field">
                <span class="vs-field__label">{{ label(`${section}Switch`) }}</span>
                <ElSwitch
                  v-model="policy[section === 'archive' ? 'autoArchive' : 'cleanupEnabled']"
                  :disabled="!canEdit(section)"
                  :aria-label="label(`${section}Switch`)"
                />
              </div>
              <div v-if="section !== 'archive'" class="vs-field">
                <span class="vs-field__label">{{ label(`${section}Days`) }}</span>
                <ElInputNumber
                  v-model="policy[section === 'retention' ? 'retentionDays' : 'cleanupDays']"
                  controls-position="right"
                  :min="section === 'retention' ? 180 : 181"
                  :max="section === 'retention' ? 364999 : 365000"
                  :disabled="!canEdit(section)"
                  :aria-label="label(`${section}Days`)"
                />
                <span class="vs-field__unit">{{ label('days') }}</span>
              </div>
              <div v-else class="vs-field">
                <span class="vs-field__label">{{ label('destination') }}</span>
                <ElSelect
                  v-model="policy.configId"
                  clearable
                  :value-on-clear="null"
                  :disabled="!canEdit(section)"
                  :aria-label="label('destination')"
                  style="width: min(230px, 49vw)"
                >
                  <ElOption
                    v-if="unavailable && policy.configId"
                    :value="policy.configId"
                    :label="label('unavailable')"
                    disabled
                  />
                  <ElOption
                    v-for="item in targets"
                    :key="item.id"
                    :label="item.name"
                    :value="item.id"
                  />
                </ElSelect>
              </div>
            </div>
          </div>
        </div>
      </div>
    </ElCard>
  </div>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { ElMessage } from 'element-plus'
  import { formatDisplayTime } from '@/utils/time'
  import { useAuth } from '@/hooks/core/useAuth'
  import {
    fetchLogSettings,
    saveLogSettings,
    type PolicySection,
    type LogPolicy
  } from '@/api/log-archive'
  defineOptions({ name: 'LogSettings' })
  const { t } = useI18n()
  const label = (key: string) => t(`pages.settings.logs.${key}`)
  const { hasAuth } = useAuth()
  const sections: PolicySection[] = ['retention', 'cleanup', 'archive']
  const permissions: Record<PolicySection, string> = {
    retention: 'settings:log:retention',
    cleanup: 'settings:log:cleanup',
    archive: 'settings:log:archive'
  }
  const canEdit = (key: PolicySection) => hasAuth(permissions[key])
  const policy = ref<LogPolicy>()
  const stored = ref<LogPolicy>()
  const nextCleanupAt = ref('')
  const cleanupDescription = computed(() =>
    t('pages.settings.logs.cleanupDesc', {
      time: formatDisplayTime(nextCleanupAt.value, { timeStyle: 'short', hourCycle: 'h23' })
    })
  )
  const targets = ref<{ name: string; id: string }[]>([])
  const unavailable = computed(
    () =>
      policy.value?.configId && !targets.value.some((item) => item.id === policy.value?.configId)
  )
  const loading = ref(false)
  const failed = ref(false)
  const saving = ref<PolicySection>()
  async function load() {
    if (loading.value || !hasAuth('settings:log:query')) return
    loading.value = true
    failed.value = false
    try {
      const data = await fetchLogSettings()
      if (!hasAuth('settings:log:query')) return
      nextCleanupAt.value = data.nextCleanupAt
      stored.value = data.policy
      policy.value = { ...data.policy }
      targets.value = data.destinations
    } catch {
      failed.value = true
    } finally {
      loading.value = false
    }
  }
  watch(
    () => hasAuth('settings:log:query'),
    (allowed) => {
      policy.value = undefined
      stored.value = undefined
      targets.value = []
      if (allowed) void load()
    },
    { immediate: true }
  )
  let inactive = false
  onDeactivated(() => {
    inactive = true
  })
  onActivated(() => {
    if (inactive) {
      inactive = false
      void load()
    }
  })
  async function save(key: PolicySection) {
    const draft = policy.value
    const current = stored.value
    if (!draft || !current || !canEdit(key) || saving.value) return
    const next = { ...current }
    if (key === 'retention') next.retentionDays = draft.retentionDays
    else if (key === 'cleanup') {
      next.cleanupEnabled = draft.cleanupEnabled
      next.cleanupDays = draft.cleanupDays
    } else {
      if (unavailable.value || (draft.autoArchive && !draft.configId))
        return ElMessage.warning(label('required'))
      next.configId = draft.configId
      next.autoArchive = draft.autoArchive
    }
    if (
      !Number.isInteger(next.retentionDays) ||
      next.retentionDays < 180 ||
      !Number.isInteger(next.cleanupDays) ||
      next.cleanupDays <= next.retentionDays
    )
      return ElMessage.warning(label('invalid'))
    saving.value = key
    try {
      await saveLogSettings(key, next)
      stored.value = next
      ElMessage.success(t('pages.settings.accessControl.saveSuccess'))
    } catch {
      /* HTTP errors retain the draft. */
    } finally {
      saving.value = undefined
    }
  }
</script>
<style scoped lang="scss" src="../policy-settings.scss"></style>
