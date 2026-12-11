<template>
  <ElDialog
    :model-value="modelValue"
    :title="t('title')"
    width="560px"
    align-center
    destroy-on-close
    :close-on-click-modal="false"
    @update:model-value="close"
  >
    <ElAlert :title="t('description')" type="info" :closable="false" class="mb-5" />
    <ElForm v-if="!provision && !recovery.length" label-position="top" @submit.prevent="begin">
      <ElFormItem :label="t('username')"
        ><ElInput v-model="account" autocomplete="username"
      /></ElFormItem>
      <ElFormItem :label="t('password')"
        ><ElInput v-model="password" type="password" show-password autocomplete="current-password"
      /></ElFormItem>
      <ElFormItem :label="t('recovery')"
        ><ElInput v-model="code" maxlength="9" placeholder="XXXX-XXXX" autocomplete="off"
      /></ElFormItem>
      <ElButton type="primary" :disabled="busy || !account || !password || !code" @click="begin">{{
        t('next')
      }}</ElButton>
    </ElForm>
    <div v-else-if="provision">
      <ElAlert :title="t('signOutWarning')" type="warning" :closable="false" class="mb-5" />
      <div class="flex justify-center mb-5"
        ><QrcodeVue :value="provision.otpAuthUri" :size="180" level="M"
      /></div>
      <ElForm label-position="top" @submit.prevent="confirm">
        <ElFormItem :label="t('secret')"
          ><ElInput :model-value="provision.secret" readonly
        /></ElFormItem>
        <ElFormItem :label="t('newCode')"
          ><ElInput v-model="newCode" inputmode="numeric" maxlength="6" autocomplete="off"
        /></ElFormItem>
        <ElButton type="primary" :disabled="busy || newCode.length !== 6" @click="confirm">{{
          t('confirm')
        }}</ElButton>
      </ElForm>
    </div>
    <div v-else>
      <ElAlert :title="t('once')" type="warning" :closable="false" class="mb-5" />
      <div class="grid grid-cols-2 gap-3 mb-5"
        ><code v-for="value in recovery" :key="value">{{ value }}</code></div
      >
      <ElButton type="primary" @click="close">{{ t('saved') }}</ElButton>
    </div>
  </ElDialog>
</template>
<script setup lang="ts">
  import { onBeforeUnmount, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import QrcodeVue from 'qrcode.vue'
  import { fetchLostTotpProvision, fetchLostTotpConfirm, fetchLostTotpCancel } from '@/api/auth'
  import { subscribeBrowserSession } from '@/utils/http/browser-session'
  const props = defineProps<{ modelValue: boolean; username: string }>()
  const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
  const { t } = useI18n({
    useScope: 'local',
    messages: {
      zh: {
        title: '验证器丢失后换绑',
        description:
          '使用当前密码和一枚未使用的恢复码验证身份，再绑定新验证器。此过程不会登录后台。',
        username: '账号',
        password: '当前密码',
        recovery: '恢复码',
        next: '验证并准备新验证器',
        secret: '手工输入密钥',
        newCode: '新验证器动态码',
        signOutWarning:
          '确认换绑后，所有设备将退出登录，旧验证器和旧恢复码立即失效。请保存随后生成的新恢复码。',
        confirm: '确认换绑',
        once: '换绑成功，所有设备已退出。请保存这 12 枚新恢复码，关闭后不会再次显示；旧恢复码已失效。',
        saved: '已保存，返回登录'
      },
      en: {
        title: 'Replace a lost authenticator',
        description:
          'Verify your current password and one unused recovery code, then bind a new authenticator. This process does not sign you in.',
        username: 'Account',
        password: 'Current password',
        recovery: 'Recovery code',
        next: 'Verify and prepare authenticator',
        secret: 'Manual setup key',
        newCode: 'New authenticator code',
        signOutWarning:
          'Confirming this replacement signs out all devices and immediately invalidates your previous authenticator and recovery codes. Save the new recovery codes shown next.',
        confirm: 'Confirm replacement',
        once: 'Authenticator replaced and all devices signed out. Save these 12 new recovery codes; they will not be shown again. Previous codes are invalid.',
        saved: 'Saved; return to login'
      }
    }
  })
  const account = ref('')
  const password = ref('')
  const code = ref('')
  const newCode = ref('')
  const busy = ref(false)
  const provision = ref<Api.SecurityV2.Provision | null>(null)
  const recovery = ref<string[]>([])
  let generation = 0
  function reset() {
    generation++
    const ticket = provision.value?.proofTicket
    provision.value = null
    password.value = ''
    code.value = ''
    newCode.value = ''
    recovery.value = []
    busy.value = false
    if (ticket) void fetchLostTotpCancel(ticket).catch(() => {})
  }
  watch(
    () => props.modelValue,
    (visible) => {
      reset()
      if (visible) account.value = props.username
    }
  )
  function close() {
    reset()
    emit('update:modelValue', false)
  }
  const unsubscribe = subscribeBrowserSession((event) => {
    if (event.type === 'credentials') close()
  })
  onBeforeUnmount(() => {
    unsubscribe()
    reset()
  })
  async function begin() {
    if (busy.value) return
    busy.value = true
    const current = generation
    try {
      const result = await fetchLostTotpProvision({
        userName: account.value,
        password: password.value,
        recoveryCode: code.value
      })
      if (current !== generation || !props.modelValue) {
        void fetchLostTotpCancel(result.proofTicket).catch(() => {})
        return
      }
      provision.value = result
      password.value = ''
      code.value = ''
    } catch {
      /* Preserve input; no automatic retry. */
    } finally {
      if (current === generation) busy.value = false
    }
  }
  async function confirm() {
    if (busy.value || !provision.value) return
    busy.value = true
    const current = generation
    try {
      const result = await fetchLostTotpConfirm({
        proofTicket: provision.value.proofTicket,
        code: newCode.value
      })
      if (current !== generation || !props.modelValue) return
      provision.value = null
      newCode.value = ''
      recovery.value = result.recoveryCodes
    } catch {
      /* A lost response must never be replayed automatically. */
    } finally {
      if (current === generation) busy.value = false
    }
  }
</script>
