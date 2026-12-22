<template>
  <div class="freesia-full-height verification-settings-page">
    <ElCard class="freesia-table-card">
      <div class="page-header">
        <h2 class="page-title">{{ t('title') }}</h2>
        <p class="page-desc">{{ t('description') }}</p>
      </div>
      <div class="vs-list" :aria-busy="loading || saving !== ''">
        <ElAlert v-if="loadFailed" type="error" :closable="false" :title="t('loadFailed')" />
        <div v-for="scene in scenes" :key="scene.sceneKey" class="vs-section">
          <div class="vs-section__head">
            <div class="vs-section__title">{{ t(`scenes.${scene.sceneKey}`) }}</div>
            <ElButton
              v-if="canEdit"
              :disabled="loading || saving !== ''"
              :aria-busy="saving !== ''"
              @click="save(scene)"
              >{{ t('save') }}</ElButton
            >
          </div>
          <p class="vs-section__desc">{{
            scene.sceneKey === 'email-code' ? t('emailDescription') : t('pairDescription')
          }}</p>
          <div class="vs-section__fields" :inert="saving !== '' || undefined">
            <div class="vs-field">
              <span class="vs-field__label">{{ t('maxAttempts') }}</span>
              <ElInputNumber
                v-model="scene.maxAttempts"
                :min="1"
                :max="100"
                :disabled="!canEdit"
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
                  :disabled="!canEdit"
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
                  :disabled="!canEdit"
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
            <ElButton
              v-if="canEdit"
              :disabled="loading || saving !== ''"
              :aria-busy="saving !== ''"
              @click="saveIp"
              >{{ t('save') }}</ElButton
            >
          </div>
          <p class="vs-section__desc">{{ t('ipDescription') }}</p>
          <div class="vs-section__fields" :inert="saving !== '' || undefined">
            <ElCheckbox v-model="ipEnabled" :disabled="!canEdit">{{ t('ipEnabled') }}</ElCheckbox>
            <div v-if="ipEnabled" class="vs-field">
              <span class="vs-field__label">{{ t('requestLimit') }}</span>
              <ElInputNumber
                v-model="ipMaximum"
                :min="1"
                :disabled="!canEdit"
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
                :disabled="!canEdit"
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
        window: '统计时长',
        pause: '暂停时长',
        seconds: '秒',
        times: '次',
        save: '保存',
        saved: '已保存。',
        invalid: '请填写有效的正整数。',
        loadFailed: '设置加载失败，请重新进入此页。',
        pairDescription:
          '在设定时间内，同一账号从同一网络地址输错达到上限，会暂时无法从该地址验证。已登录的设备不受影响。',
        emailDescription: '验证码 5 分钟内有效，60 秒后可重新获取。',
        ipTitle: '同一网络地址的密码登录次数限制',
        ipDescription: '来自同一地址的不同账号合并计数。',
        ipEnabled: '限制次数',
        requestLimit: '这段时间内最多尝试次数'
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
        window: 'Counting period',
        pause: 'Pause duration',
        seconds: 'seconds',
        times: 'attempts',
        save: 'Save',
        saved: 'Saved.',
        invalid: 'Enter valid positive integers.',
        loadFailed: 'Could not load settings; reopen this page.',
        pairDescription:
          'Too many failed attempts for the same account and network address temporarily block verification from that address. Signed-in devices are unaffected.',
        emailDescription: 'Codes expire in 5 minutes. Request another after 60 seconds.',
        ipTitle: 'Password sign-in limit per IP address',
        ipDescription: 'Attempts from the same address count together across accounts.',
        ipEnabled: 'Limit attempts',
        requestLimit: 'Maximum attempts in this period'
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
