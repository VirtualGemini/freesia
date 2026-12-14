<script setup lang="ts">
  import { computed, reactive, ref } from 'vue'
  import { ElMessage } from 'element-plus'
  import { CopyDocument } from '@element-plus/icons-vue'
  import { useI18n } from 'vue-i18n'
  import QrcodeVue from 'qrcode.vue'
  import {
    fetchEnableMfaTotp,
    fetchProvisionMfaTotp,
    fetchRegenerateRecoveryCodes,
    fetchSendMfaEmailCode,
    fetchCancelSecurityProof
  } from '@/api/security'
  import { useAccountStore } from '@/store/modules/user'
  import { sixDigits } from './security-feedback'
  import { securityMessages } from './security-messages'
  import { useSecurityDialog } from './useSecurityDialog'
  import { HttpError } from '@/utils/http/error'

  const props = withDefaults(
    defineProps<{
      visible: boolean
      mode?: 'enable' | 'rebind' | 'regenerate'
      emailMfaEnabled?: boolean
    }>(),
    { mode: 'enable', emailMfaEnabled: false }
  )
  const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'success'): void }>()
  const { t } = useI18n({ useScope: 'local', messages: securityMessages })
  const account = useAccountStore()
  const form = reactive({ code: '', currentPassword: '', previousCode: '' })
  const submitting = ref(false)
  const loading = ref(false)
  const sending = ref(false)
  const provision = ref<Api.SecurityV2.Provision | null>(null)
  const showSecret = ref(false)
  const recoveryCodes = ref<string[]>([])
  const requiresLogin = ref(false)
  const activeStep = ref<'identity' | 'setup' | 'recovery'>('identity')
  const dialogVisible = computed({
    get: () => props.visible,
    set: (v) => {
      if (!v) close()
      else emit('update:visible', v)
    }
  })
  const title = computed(() =>
    t(
      props.mode === 'regenerate'
        ? 'security.regenerate'
        : props.mode === 'rebind'
          ? 'security.rebindTotp'
          : 'security.enableTotp'
    )
  )
  const formattedSecret = computed(() => provision.value?.secret.match(/.{1,4}/g)?.join(' ') ?? '')
  const formattedRecoveryCodes = computed(() => {
    const rows: string[] = []
    for (let i = 0; i < recoveryCodes.value.length; i += 4)
      rows.push(recoveryCodes.value.slice(i, i + 4).join('  '))
    return rows.join('\n')
  })
  const expectedDigits = 6
  const attempted = ref(false)
  const lifetime = useSecurityDialog(
    () => props.visible,
    () => {
      attempted.value = false
      form.code = ''
      form.currentPassword = ''
      form.previousCode = ''
      provision.value = null
      recoveryCodes.value = []
      showSecret.value = false
      requiresLogin.value = false
      activeStep.value = 'identity'
      submitting.value = false
      sending.value = false
    },
    () => emit('update:visible', false)
  )
  const close = () => {
    if (submitting.value) return
    const proof = provision.value?.proofTicket
    const revoked = requiresLogin.value
    if (proof && activeStep.value === 'setup') void fetchCancelSecurityProof(proof).catch(() => {})
    emit('update:visible', false)
    if (revoked) void account.logOut({ remote: false })
  }
  const sendCode = async () => {
    if (sending.value) return
    const owner = lifetime.capture()
    sending.value = true
    try {
      await fetchSendMfaEmailCode('TOTP_ENABLE')
      if (lifetime.current(owner)) ElMessage.success(t('security.sent'))
    } finally {
      if (lifetime.current(owner)) sending.value = false
    }
  }
  const verifyIdentity = async () => {
    if (submitting.value) return
    attempted.value = true
    if (
      (props.mode !== 'rebind' && !form.currentPassword.trim()) ||
      ((props.mode !== 'enable' || props.emailMfaEnabled) && !sixDigits.test(form.previousCode))
    )
      return
    const owner = lifetime.capture()
    submitting.value = true
    try {
      if (props.mode === 'regenerate') {
        const result = await fetchRegenerateRecoveryCodes({
          currentPassword: form.currentPassword,
          code: form.previousCode
        })
        if (!lifetime.current(owner)) return
        recoveryCodes.value = result.recoveryCodes
        requiresLogin.value = result.requiresLogin
        activeStep.value = 'recovery'
      } else {
        const result = await fetchProvisionMfaTotp({
          mode: props.mode,
          currentPassword: form.currentPassword,
          factor: props.emailMfaEnabled && props.mode === 'enable' ? 'email' : 'totp',
          code: form.previousCode
        })
        if (!lifetime.current(owner)) return
        provision.value = result
        attempted.value = false
        activeStep.value = 'setup'
      }
      form.currentPassword = ''
      form.previousCode = ''
    } catch (error) {
      if (lifetime.current(owner) && error instanceof HttpError && error.code === 10101) {
        provision.value = null
        form.code = ''
        activeStep.value = 'identity'
      }
      throw error
    } finally {
      if (lifetime.current(owner)) submitting.value = false
    }
  }
  const submit = async () => {
    if (submitting.value || !provision.value) return
    attempted.value = true
    if (!sixDigits.test(form.code)) return
    const owner = lifetime.capture()
    submitting.value = true
    try {
      const result = await fetchEnableMfaTotp({
        proofTicket: provision.value.proofTicket,
        code: form.code
      })
      if (!lifetime.current(owner)) return
      recoveryCodes.value = result.recoveryCodes
      requiresLogin.value = result.requiresLogin
      provision.value = null
      form.code = ''
      activeStep.value = 'recovery'
    } catch (error) {
      if (lifetime.current(owner) && error instanceof HttpError && error.code === 10101) {
        provision.value = null
        form.code = ''
        activeStep.value = 'identity'
      }
      throw error
    } finally {
      if (lifetime.current(owner)) submitting.value = false
    }
  }
  const copySecret = async () => {
    if (!provision.value?.secret) return
    try {
      await navigator.clipboard.writeText(provision.value.secret)
      ElMessage.success(t('security.copied'))
    } catch {
      ElMessage.warning(t('security.copyFailed'))
    }
  }
  const copyRecoveryCodes = async () => {
    try {
      await navigator.clipboard.writeText(recoveryCodes.value.join('\n'))
      ElMessage.success(t('security.copied'))
    } catch {
      ElMessage.warning(t('security.copyFailed'))
    }
  }
  const finishEnable = () => {
    const revoked = requiresLogin.value
    emit('update:visible', false)
    if (revoked) void account.logOut({ remote: false })
    else emit('success')
  }
</script>

<template>
  <ElDialog
    v-model="dialogVisible"
    :title="title"
    :show-close="!submitting"
    :close-on-press-escape="!submitting"
    width="520px"
    align-center
    :close-on-click-modal="false"
    :lock-scroll="false"
  >
    <div v-loading="loading" class="space-y-4">
      <p class="text-sm text-g-600">{{
        t(
          mode === 'regenerate'
            ? 'security.regenerated'
            : mode === 'rebind'
              ? 'security.replace'
              : 'security.relogin'
        )
      }}</p>
      <ElForm v-if="activeStep === 'identity'" label-position="top">
        <ElFormItem
          v-if="mode !== 'rebind'"
          :label="t('security.password')"
          :error="attempted && !form.currentPassword.trim() ? t('security.passwordRequired') : ''"
        >
          <ElInput
            v-model="form.currentPassword"
            type="password"
            show-password
            autocomplete="current-password"
          />
        </ElFormItem>
        <ElFormItem
          v-if="mode !== 'enable' || emailMfaEnabled"
          :error="
            attempted && !sixDigits.test(form.previousCode)
              ? t(mode === 'enable' ? 'security.codeFormat' : 'security.totpFormat')
              : ''
          "
          :label="t(mode === 'enable' ? 'security.email' : 'security.currentFactor')"
        >
          <div class="flex gap-2 w-full">
            <ElInput v-model="form.previousCode" inputmode="numeric" autocomplete="one-time-code" />
            <ElButton v-if="mode === 'enable'" :disabled="sending" @click="sendCode">{{
              t('security.send')
            }}</ElButton>
          </div>
        </ElFormItem>
      </ElForm>
      <div v-if="activeStep === 'setup'" class="text-sm text-g-700">
        {{ t('pages.system.accountCenter.security.mfa.totp.tip') }}
      </div>

      <div v-if="activeStep === 'setup' && provision" class="flex flex-col items-center gap-3 py-3">
        <QrcodeVue :value="provision.otpAuthUri" :size="200" level="M" />
        <div class="text-xs text-g-500">
          {{ t('pages.system.accountCenter.security.mfa.totp.scanTip') }}
        </div>
      </div>

      <div v-if="activeStep === 'setup' && provision" class="space-y-1">
        <div class="flex items-center justify-between text-xs text-g-600">
          <span>{{ t('pages.system.accountCenter.security.mfa.totp.secretLabel') }}</span>
          <div class="flex items-center gap-2">
            <ElButton link size="small" @click="showSecret = !showSecret">
              {{
                showSecret
                  ? t('pages.system.accountCenter.security.mfa.totp.hideSecret')
                  : t('pages.system.accountCenter.security.mfa.totp.showSecret')
              }}
            </ElButton>
            <ElButton link size="small" @click="copySecret">
              {{ t('pages.system.accountCenter.security.mfa.totp.copySecret') }}
            </ElButton>
          </div>
        </div>
        <div class="font-mono text-sm bg-g-100 dark:bg-[#26272F] rounded px-3 py-2 break-all">
          {{ showSecret ? formattedSecret : '•••• •••• •••• ••••' }}
        </div>
      </div>

      <ElForm v-if="activeStep === 'setup'" :model="form" label-position="top">
        <ElFormItem
          :label="t('pages.system.accountCenter.security.mfa.totp.code')"
          prop="code"
          :error="attempted && !sixDigits.test(form.code) ? t('security.totpFormat') : ''"
        >
          <ElInput
            v-model="form.code"
            :placeholder="
              t('pages.system.accountCenter.security.mfa.totp.codePlaceholder', {
                digits: expectedDigits
              })
            "
            inputmode="numeric"
          />
        </ElFormItem>
      </ElForm>

      <template v-else-if="activeStep === 'recovery'">
        <div class="text-sm text-g-700">
          {{ t('pages.system.accountCenter.security.mfa.totp.recoveryCodesTip') }}
        </div>
        <p class="text-xs text-g-600">{{ t('security.recoveryLost') }}</p>

        <div class="rounded-lg bg-g-100 px-4 py-4">
          <div class="mb-3 flex items-center justify-between">
            <div class="text-sm font-medium text-g-800">
              {{ t('pages.system.accountCenter.security.mfa.totp.recoveryCodesListTitle') }}
            </div>
            <ElButton link @click="copyRecoveryCodes">
              <ElIcon class="text-base"><CopyDocument /></ElIcon>
            </ElButton>
          </div>
          <pre class="overflow-x-auto font-mono text-sm leading-7 text-g-800"><code>{{
            formattedRecoveryCodes
          }}</code></pre>
        </div>
      </template>
    </div>
    <template #footer>
      <template v-if="activeStep === 'identity'">
        <ElButton :disabled="submitting" @click="close">{{ t('security.cancel') }}</ElButton>
        <ElButton
          type="primary"
          :disabled="submitting"
          :aria-busy="submitting"
          @click="verifyIdentity"
          >{{ t('security.next') }}</ElButton
        >
      </template>
      <template v-else-if="activeStep === 'setup'">
        <ElButton :disabled="submitting" @click="close">{{ t('common.cancel') }}</ElButton>
        <ElButton
          type="primary"
          :disabled="!provision || submitting"
          :aria-busy="submitting"
          @click="submit"
        >
          {{ t('common.confirm') }}
        </ElButton>
      </template>
      <template v-else-if="activeStep === 'recovery'">
        <ElButton type="primary" @click="finishEnable">
          {{ t('pages.system.accountCenter.security.mfa.totp.recoveryCodesConfirm') }}
        </ElButton>
      </template>
    </template>
  </ElDialog>
</template>
