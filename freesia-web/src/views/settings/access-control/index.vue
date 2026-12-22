<template>
  <div class="freesia-full-height access-control-page">
    <ElCard class="freesia-table-card">
      <div class="page-header">
        <h2 class="page-title">{{ t('pages.settings.accessControl.title') }}</h2>
        <p class="page-desc">{{ t('pages.settings.accessControl.description') }}</p>
      </div>

      <ElForm v-loading="loading" label-position="top" class="access-control-form">
        <ElAlert
          v-if="loadFailed"
          type="error"
          :closable="false"
          :title="t('pages.settings.accessControl.loadFailed')"
        />
        <div v-if="enabled !== null" class="ac-section">
          <div class="ac-section__head">
            <div class="ac-section__title">
              {{ t('pages.settings.accessControl.sections.forgotPassword.title') }}
            </div>
            <ElSwitch
              v-model="enabled"
              :disabled="loading || !hasAuth('settings:access-control:forgot-password')"
              :inert="saving || undefined"
              :aria-busy="saving"
              :aria-label="t('pages.settings.accessControl.sections.forgotPassword.title')"
              @change="save"
            />
          </div>
          <div class="ac-section__desc">
            {{ t('pages.settings.accessControl.sections.forgotPassword.description') }}
          </div>
        </div>

        <ElAlert
          v-if="unsaved"
          type="warning"
          :closable="false"
          :title="t('pages.settings.accessControl.unsaved')"
        >
          <ElButton :aria-busy="saving" :disabled="saving" @click="save">{{
            t('pages.settings.accessControl.retry')
          }}</ElButton>
        </ElAlert>
      </ElForm>
    </ElCard>
  </div>
</template>

<script setup lang="ts">
  import { onMounted, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { ElMessage } from 'element-plus'
  import { useAuth } from '@/hooks/core/useAuth'
  import { fetchGetAccessControl, fetchUpdateForgotPassword } from '@/api/settings'

  defineOptions({ name: 'AccessControl' })
  const { t } = useI18n()
  const { hasAuth } = useAuth()
  const enabled = ref<boolean | null>(null)
  const loading = ref(false)
  const loadFailed = ref(false)
  const saving = ref(false)
  const unsaved = ref(false)

  onMounted(async () => {
    loading.value = true
    try {
      enabled.value = (await fetchGetAccessControl()).forgotPasswordEnabled
    } catch {
      loadFailed.value = true
    } finally {
      loading.value = false
    }
  })

  async function save() {
    if (
      saving.value ||
      enabled.value === null ||
      !hasAuth('settings:access-control:forgot-password')
    )
      return
    saving.value = true
    try {
      await fetchUpdateForgotPassword(enabled.value)
      unsaved.value = false
      ElMessage.success(t('pages.settings.accessControl.saveSuccess'))
    } catch {
      unsaved.value = true
    } finally {
      saving.value = false
    }
  }
</script>

<style lang="scss" scoped>
  .access-control-page {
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

    .ac-section {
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
        margin: 6px 0 12px;
        font-size: 13px;
        color: var(--el-text-color-secondary);
      }
    }
  }
</style>
