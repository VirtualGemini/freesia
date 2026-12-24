<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import RecentDevices from './RecentDevices.vue'
  import RebindEmailDialog from './dialogs/RebindEmailDialog.vue'
  import QualifyEmailDialog from './dialogs/QualifyEmailDialog.vue'
  import EnableMfaEmailDialog from './dialogs/EnableMfaEmailDialog.vue'
  import EnableMfaTotpDialog from './dialogs/EnableMfaTotpDialog.vue'
  import DisableMfaTotpDialog from './dialogs/DisableMfaTotpDialog.vue'
  import ResetPasswordDialog from './dialogs/ResetPasswordDialog.vue'
  import { fetchPersonalSecurityStatus } from '@/api/security'
  import { isPendingEmail } from '@/views/system/security-email'
  import { browserSessionId, subscribeBrowserSession } from '@/utils/http/browser-session'
  import { securityMessages } from './dialogs/security-messages'
  import { formatDisplayTime } from '@/utils/time'

  defineProps<{ detail: Partial<Api.Auth.AccountDetail> }>()
  const emit = defineEmits<{
    (e: 'detail-updated', patch: Partial<Api.Auth.AccountDetail>): void
    (e: 'account-tab-updated', patch: Partial<Api.Auth.AccountTabInfo>): void
  }>()
  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const status = ref<Api.SecurityV2.Status | null>(null)
  const loading = ref(false)
  const rebindEmailVisible = ref(false)
  const qualificationVisible = ref(false)
  const resetPasswordVisible = ref(false)
  const mfaDialogVisible = ref(false)
  const mfaTargetEnabled = ref(false)
  const mfaTotpEnableVisible = ref(false)
  const mfaTotpDisableVisible = ref(false)
  const totpMode = ref<'enable' | 'regenerate'>('enable')
  const emailPending = computed(() =>
    isPendingEmail(status.value?.email, status.value?.emailVerifiedAt)
  )
  const emailMfaOn = computed(() => status.value?.mfa.email ?? false)
  const totpMfaOn = computed(() => status.value?.mfa.totp ?? false)
  const dialogOpen = computed(
    () =>
      qualificationVisible.value ||
      rebindEmailVisible.value ||
      resetPasswordVisible.value ||
      mfaDialogVisible.value ||
      mfaTotpEnableVisible.value ||
      mfaTotpDisableVisible.value
  )
  let generation = 0
  let loadedSession = ''
  const refresh = async (background = false) => {
    if (!browserSessionId.value) return
    const current = ++generation
    if (!background) loading.value = true
    try {
      const fresh = await fetchPersonalSecurityStatus()
      if (current === generation && (!background || !dialogOpen.value)) status.value = fresh
    } catch (error) {
      // A failed authoritative refresh must not leave outdated security controls active.
      if (current === generation && !background) status.value = null
      throw error
    } finally {
      if (current === generation) loading.value = false
    }
  }
  watch(
    browserSessionId,
    (session) => {
      if (!session || session === loadedSession) return
      loadedSession = session
      status.value = null
      void refresh().catch(() => {})
    },
    { immediate: true }
  )
  const unsubscribe = subscribeBrowserSession(({ type }) => {
    if (type === 'credentials') return
    generation++
    loadedSession = ''
    status.value = null
    rebindEmailVisible.value = false
    qualificationVisible.value = false
    resetPasswordVisible.value = false
    mfaDialogVisible.value = false
    mfaTotpEnableVisible.value = false
    mfaTotpDisableVisible.value = false
  })
  // The address may have changed in another tab while this session stayed signed in.
  const refreshOnFocus = () => {
    if (loading.value || dialogOpen.value) return
    void refresh(true).catch(() => {})
  }
  window.addEventListener('focus', refreshOnFocus)
  onBeforeUnmount(() => {
    window.removeEventListener('focus', refreshOnFocus)
    generation++
    status.value = null
    unsubscribe()
  })
  const openTotp = (mode: 'enable' | 'regenerate') => {
    totpMode.value = mode
    mfaTotpEnableVisible.value = true
  }
  const onMfaTotpSwitchChange = (enabled: boolean) => {
    if (enabled) openTotp('enable')
    else mfaTotpDisableVisible.value = true
  }
  const onMfaEmailSwitchClick = () => {
    if (!status.value?.emailVerifiedAt) {
      ElMessage.warning(t(status.value?.email ? 'security.qualifyHint' : 'security.unavailable'))
      return
    }
    mfaTargetEnabled.value = !emailMfaOn.value
    mfaDialogVisible.value = true
  }
  const onEmailRebound = (email: string) => {
    emit('detail-updated', { securityEmail: email })
    emit('account-tab-updated', { securityEmail: email })
    void refresh().catch(() => {})
  }
</script>

<template>
  <div v-if="loading && !status" v-loading="true" class="absolute inset-0" aria-busy="true" />
  <div v-else class="github-security-settings">
    <header class="border-b border-g-300 pb-3">
      <h1 class="text-xl font-medium leading-8 text-g-900">
        {{ t('pages.system.accountCenter.security.title') }}
      </h1>
      <p class="mt-1 text-sm leading-6 text-g-600">
        {{ t('pages.system.accountCenter.security.desc') }}
      </p>
    </header>

    <div :aria-busy="loading" :inert="(loading && !!status) || undefined">
      <div v-if="status" class="freesia-data-enter">
        <section class="setting-section">
          <div class="setting-main">
            <h2 class="setting-title">
              {{ t('pages.system.accountCenter.security.passwordReset.entryTitle') }}
            </h2>
            <p class="setting-desc">
              {{ t('pages.system.accountCenter.security.passwordReset.entryDesc') }}
            </p>
            <div v-if="status?.lastPasswordChangeAt" class="mt-2 text-sm text-g-600">
              {{
                t('pages.system.accountCenter.security.passwordReset.lastChangedAt', {
                  time: formatDisplayTime(status.lastPasswordChangeAt)
                })
              }}
            </div>
          </div>
          <div class="setting-action">
            <ElButton @click="resetPasswordVisible = true">
              {{ t('pages.system.accountCenter.security.passwordReset.action') }}
            </ElButton>
          </div>
        </section>

        <section class="setting-section">
          <div class="setting-main">
            <h2 class="setting-title">
              {{ t('pages.system.accountCenter.security.email.title') }}
            </h2>
            <p class="setting-desc">
              {{
                emailPending
                  ? t('security.qualifyHint')
                  : t('pages.system.accountCenter.security.email.desc')
              }}
            </p>
            <div class="mt-2 flex flex-wrap items-center gap-2 text-sm">
              <span>{{
                status.email || t('pages.system.accountCenter.security.email.unbound')
              }}</span>
              <ElTag v-if="emailPending" type="warning" size="small">{{
                t('pages.system.accountCenter.security.email.pending')
              }}</ElTag>
            </div>
          </div>
          <div class="setting-action">
            <ElSpace wrap>
              <ElButton v-if="emailPending" @click="qualificationVisible = true">
                {{ t('security.qualify') }}
              </ElButton>
              <ElButton @click="rebindEmailVisible = true">
                {{
                  status.email
                    ? t('pages.system.accountCenter.security.email.rebind')
                    : t('pages.system.accountCenter.security.email.bind')
                }}
              </ElButton>
            </ElSpace>
          </div>
        </section>

        <section class="setting-section block-section">
          <div class="mb-4">
            <h2 class="setting-title">
              {{ t('pages.system.accountCenter.security.mfa.title') }}
            </h2>
            <p class="setting-desc">
              {{ t('pages.system.accountCenter.security.mfa.desc') }}
            </p>
          </div>

          <div class="setting-list">
            <div class="setting-row">
              <div class="setting-main">
                <div class="flex items-center gap-2 text-sm font-medium">
                  {{ t('pages.system.accountCenter.security.mfa.items.totp') }}
                  <span class="px-1.5 py-0.5 text-[10px] rounded bg-theme/10 text-theme">
                    {{ t('pages.system.accountCenter.security.mfa.recommended') }}
                  </span>
                </div>
                <div class="mt-1 text-xs text-g-500">
                  {{ t('pages.system.accountCenter.security.mfa.totp.desc') }}
                </div>
              </div>
              <ElSwitch
                :model-value="totpMfaOn"
                :aria-label="t('pages.system.accountCenter.security.mfa.items.totp')"
                @click.stop
                @change="(val: string | number | boolean) => onMfaTotpSwitchChange(Boolean(val))"
              />
            </div>

            <div v-if="totpMfaOn" class="setting-row">
              <div class="setting-main">
                <div class="flex items-center gap-1 text-sm font-medium">
                  {{ t('security.recoveryCount') }}
                  <ElTag
                    size="small"
                    :type="
                      status.recoveryRemaining >= 9
                        ? 'success'
                        : status.recoveryRemaining >= 5
                          ? 'warning'
                          : 'danger'
                    "
                  >
                    {{ status.recoveryRemaining }}
                  </ElTag>
                </div>
                <div class="mt-1 text-xs text-g-500">{{ t('security.recoveryDescription') }}</div>
              </div>
              <ElButton @click="openTotp('regenerate')">{{ t('security.regenerate') }}</ElButton>
            </div>

            <div class="setting-row">
              <div class="setting-main">
                <div class="text-sm font-medium">
                  {{ t('pages.system.accountCenter.security.mfa.items.email') }}
                </div>
                <div class="mt-1 text-xs text-g-500">
                  {{ t('pages.system.accountCenter.security.mfa.email.hint') }}
                </div>
              </div>
              <ElSwitch
                :model-value="emailMfaOn"
                :aria-label="t('pages.system.accountCenter.security.mfa.items.email')"
                @click.stop
                @change="onMfaEmailSwitchClick"
              />
            </div>
          </div>
        </section>

        <RecentDevices class="setting-section block-section" />
      </div>
    </div>

    <RebindEmailDialog
      v-model:visible="rebindEmailVisible"
      :current-email="status?.email"
      :totp-enabled="status?.mfa?.totp ?? false"
      :email-mfa-enabled="emailMfaOn"
      @success="onEmailRebound"
    />
    <QualifyEmailDialog
      v-if="status?.email && emailPending"
      :key="status.securityVersion"
      v-model:visible="qualificationVisible"
      :email="status.email"
      :security-version="status.securityVersion"
      @refresh="refresh"
    />
    <ResetPasswordDialog
      v-model:visible="resetPasswordVisible"
      :email-mfa-enabled="status?.mfa?.email ?? false"
      :totp-mfa-enabled="status?.mfa?.totp ?? false"
      @success="refresh"
    />
    <EnableMfaEmailDialog
      v-model:visible="mfaDialogVisible"
      :enable="mfaTargetEnabled"
      :totp-enabled="totpMfaOn"
      @success="refresh"
    />
    <EnableMfaTotpDialog
      v-model:visible="mfaTotpEnableVisible"
      :mode="totpMode"
      :email-mfa-enabled="emailMfaOn"
      @success="refresh"
    />
    <DisableMfaTotpDialog v-model:visible="mfaTotpDisableVisible" @success="refresh" />
  </div>
</template>

<style scoped>
  .setting-section {
    display: flex;
    gap: 24px;
    align-items: flex-start;
    justify-content: space-between;
    padding: 24px 0;
    border-bottom: 1px solid var(--freesia-gray-300);
  }

  .block-section {
    display: block;
  }

  .setting-main {
    min-width: 0;
    overflow-wrap: anywhere;
  }

  .setting-title {
    font-size: 16px;
    font-weight: 500;
    line-height: 24px;
    color: var(--freesia-text-color);
  }

  .setting-desc {
    margin-top: 4px;
    font-size: 13px;
    line-height: 20px;
    color: var(--freesia-gray-600);
  }

  .setting-action {
    flex: 0 0 auto;
    margin-left: auto;
  }

  .setting-list {
    width: 100%;
  }

  .setting-row {
    display: flex;
    gap: 24px;
    align-items: center;
    justify-content: space-between;
    padding: 14px 0;
  }

  .github-security-settings {
    padding-bottom: 80px;
  }

  @media only screen and (width <= 640px) {
    .setting-section {
      display: block;
    }

    .setting-action {
      margin-top: 12px;
      margin-left: 0;
    }
  }
</style>
