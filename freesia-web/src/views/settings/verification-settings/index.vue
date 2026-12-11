<template>
  <div class="freesia-full-height verification-settings-page">
    <ElCard class="freesia-table-card">
      <div class="page-header">
        <h2 class="page-title">{{ t('title') }}</h2>
        <p class="page-desc">{{ t('description') }}</p>
      </div>
      <div class="vs-list" :aria-busy="loading">
        <ElAlert v-if="loadFailed" type="error" :closable="false" :title="t('loadFailed')" />
        <div v-for="scene in scenes" :key="scene.sceneKey" class="vs-section">
          <div class="vs-section__head">
            <div class="vs-section__title">{{ t(`scenes.${scene.sceneKey}`) }}</div>
            <ElButton v-if="canEdit" :disabled="loading || saving !== ''" @click="save(scene)">{{
              t('save')
            }}</ElButton>
          </div>
          <p class="vs-section__desc">{{
            scene.sceneKey === 'email-code' ? t('emailDescription') : t('pairDescription')
          }}</p>
          <div class="vs-section__fields">
            <div class="vs-field">
              <span class="vs-field__label">{{ t('maxAttempts') }}</span>
              <ElInputNumber
                v-model="scene.maxAttempts"
                :min="1"
                :max="100"
                :disabled="!canEdit || saving !== ''"
                controls-position="right"
              />
              <span class="vs-field__unit">{{ t('times') }}</span>
            </div>
            <template v-if="scene.sceneKey !== 'email-code'">
              <div class="vs-field">
                <span class="vs-field__label">{{ t('window') }}</span>
                <ElInputNumber
                  v-model="scene.windowSeconds"
                  :min="1"
                  :max="86400"
                  :disabled="!canEdit || saving !== ''"
                  controls-position="right"
                />
                <span class="vs-field__unit">{{ t('seconds') }}</span>
              </div>
              <div class="vs-field">
                <span class="vs-field__label">{{ t('pause') }}</span>
                <ElInputNumber
                  v-model="scene.recoverySeconds"
                  :min="1"
                  :max="86400"
                  :disabled="!canEdit || saving !== ''"
                  controls-position="right"
                />
                <span class="vs-field__unit">{{ t('seconds') }}</span>
              </div>
            </template>
          </div>
        </div>
        <div v-if="ip" class="vs-section">
          <div class="vs-section__head">
            <div class="vs-section__title">{{ t('ipTitle') }}</div>
            <ElButton v-if="canEdit" :disabled="loading || saving !== ''" @click="saveIp">{{
              t('save')
            }}</ElButton>
          </div>
          <p class="vs-section__desc">{{ t('ipDescription') }}</p>
          <div class="vs-section__fields">
            <ElCheckbox v-model="ipEnabled" :disabled="!canEdit || saving !== ''">{{
              t('ipEnabled')
            }}</ElCheckbox>
            <div v-if="ipEnabled" class="vs-field">
              <span class="vs-field__label">{{ t('requestLimit') }}</span>
              <ElInputNumber
                v-model="ipMaximum"
                :min="1"
                :disabled="!canEdit || saving !== ''"
                controls-position="right"
              />
              <span class="vs-field__unit">{{ t('times') }}</span>
            </div>
            <div v-if="ipEnabled" class="vs-field">
              <span class="vs-field__label">{{ t('window') }}</span>
              <ElInputNumber
                v-model="ip.windowSeconds"
                :min="1"
                :max="86400"
                :disabled="!canEdit || saving !== ''"
                controls-position="right"
              />
              <span class="vs-field__unit">{{ t('seconds') }}</span>
            </div>
          </div>
        </div>
      </div>
    </ElCard>
  </div>
</template>
<script setup lang="ts">
  import { computed, onMounted, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useAuth } from '@/hooks/core/useAuth'
  import {
    fetchGetVerificationSettings,
    fetchUpdateVerificationScene,
    fetchGetVerificationIpPolicy,
    fetchUpdateVerificationIpPolicy,
    type VerificationPolicyConfig,
    type VerificationIpPolicy
  } from '@/api/settings'
  defineOptions({ name: 'VerificationSettings' })
  const { t } = useI18n({
    useScope: 'local',
    messages: {
      zh: {
        title: '验证设置',
        description: '保存后立即按新规则判断，已有失败记录不会因修改规则而清空。',
        scenes: { password: '密码登录', 'login-mfa': '二次验证', 'email-code': '邮箱验证码' },
        maxAttempts: '错误上限',
        window: '统计窗口',
        pause: '暂停时长',
        seconds: '秒',
        times: '次',
        save: '保存',
        saved: '已保存',
        invalid: '请填写有效的正整数',
        loadFailed: '设置加载失败，请重新进入此页',
        pairDescription: '按账号与可信来源 IP 的组合累计失败；暂停不影响其他来源及已有会话。',
        emailDescription: '同一枚验证码达到错误上限后作废；有效期为 5 分钟，重发间隔为 60 秒。',
        ipTitle: '来源 IP 请求总量',
        ipDescription: '可选。开启后，同一来源跨账号的密码登录请求合并计数。',
        ipEnabled: '限制来源 IP 请求总量',
        requestLimit: '窗口内请求上限'
      },
      en: {
        title: 'Verification settings',
        description: 'Saved rules apply immediately to existing failures without clearing them.',
        scenes: {
          password: 'Password login',
          'login-mfa': 'Second-factor verification',
          'email-code': 'Email verification codes'
        },
        maxAttempts: 'Error limit',
        window: 'Counting window',
        pause: 'Pause duration',
        seconds: 'seconds',
        times: 'attempts',
        save: 'Save',
        saved: 'Saved',
        invalid: 'Enter valid positive integers',
        loadFailed: 'Could not load settings; reopen this page',
        pairDescription:
          'Failures are counted per account and trusted source IP. Other sources and existing sessions remain available.',
        emailDescription:
          'Each code expires at its error limit; codes last 5 minutes with a 60-second resend interval.',
        ipTitle: 'Source IP request limit',
        ipDescription:
          'Optional. Password requests from the same source are counted across accounts.',
        ipEnabled: 'Limit source IP requests',
        requestLimit: 'Requests per window'
      }
    }
  })
  const { hasAuth } = useAuth()
  const canEdit = computed(() => hasAuth('system:verification:update'))
  const loading = ref(false)
  const loadFailed = ref(false)
  const saving = ref('')
  const scenes = ref<VerificationPolicyConfig[]>([])
  const ip = ref<VerificationIpPolicy>()
  const ipEnabled = ref(false)
  const ipMaximum = ref(100)
  const positive = (value: unknown) => Number.isInteger(value) && Number(value) > 0
  onMounted(async () => {
    loading.value = true
    try {
      const [policies, source] = await Promise.all([
        fetchGetVerificationSettings(),
        fetchGetVerificationIpPolicy()
      ])
      scenes.value = policies
      ip.value = source
      ipEnabled.value = source.maxRequests !== null
      ipMaximum.value = source.maxRequests ?? 100
    } catch {
      loadFailed.value = true
    } finally {
      loading.value = false
    }
  })
  async function save(scene: VerificationPolicyConfig) {
    if (!canEdit.value || saving.value) return
    if (![scene.maxAttempts, scene.windowSeconds, scene.recoverySeconds].every(positive)) {
      ElMessage.warning(t('invalid'))
      return
    }
    saving.value = scene.sceneKey
    try {
      await fetchUpdateVerificationScene(scene.sceneKey, {
        maxAttempts: scene.maxAttempts,
        windowSeconds: scene.windowSeconds,
        recoverySeconds: scene.recoverySeconds
      })
      ElMessage.success(t('saved'))
    } catch {
      /* HTTP reports the failure; keep the entered values. */
    } finally {
      saving.value = ''
    }
  }
  async function saveIp() {
    if (!canEdit.value || saving.value || !ip.value) return
    if (!positive(ip.value.windowSeconds) || (ipEnabled.value && !positive(ipMaximum.value))) {
      ElMessage.warning(t('invalid'))
      return
    }
    saving.value = 'ip'
    try {
      await fetchUpdateVerificationIpPolicy({
        maxRequests: ipEnabled.value ? ipMaximum.value : null,
        windowSeconds: ip.value.windowSeconds
      })
      ElMessage.success(t('saved'))
    } catch {
      /* Keep input for an explicit retry. */
    } finally {
      saving.value = ''
    }
  }
</script>
<style lang="scss" scoped>
  .verification-settings-page {
    // 该页为普通表单内容（非 FreesiaTable 自管滚动），需让卡片体在内容超高时滚动，
    // 覆盖 .freesia-table-card .el-card__body 的 overflow:hidden（仅作用于本页）。
    :deep(.el-card__body) {
      overflow-y: auto;
    }

    .page-header {
      margin-bottom: 20px;

      .page-title {
        margin: 0 0 8px;
        font-size: 18px;
        font-weight: 600;
      }

      .page-desc {
        margin: 0;
        font-size: 13px;
        color: var(--el-text-color-secondary);
      }
    }

    .vs-section {
      padding: 18px 0;
      border-bottom: 1px solid var(--el-border-color-lighter);

      &:last-child {
        border-bottom: none;
      }

      &__head {
        display: flex;
        align-items: center;
        justify-content: space-between;
      }

      &__title {
        font-size: 15px;
        font-weight: 500;
      }

      &__desc {
        margin: 6px 0 14px;
        font-size: 13px;
        color: var(--el-text-color-secondary);
      }

      &__fields {
        display: flex;
        flex-wrap: wrap;
        gap: 24px 36px;
        align-items: center;
      }
    }

    .vs-field {
      display: flex;
      gap: 10px;
      align-items: center;

      &__label {
        font-size: 13px;
        color: var(--el-text-color-regular);
      }

      &__unit {
        font-size: 13px;
        color: var(--el-text-color-secondary);
      }
    }
  }
</style>
