<template>
  <ElDrawer
    v-model="drawerVisible"
    :title="t('pages.system.account.editDrawer.title')"
    :size="drawerSize"
    append-to-body
    modal-class="account-drawer-modal"
    class="account-edit-drawer"
    :close-on-click-modal="!pending"
    :close-on-press-escape="!pending"
    :before-close="beforeClose"
    @opened="tabTransitionReady = true"
    @closed="handleClosed"
  >
    <template v-if="localDetail">
      <div class="account-edit-page">
        <section class="edit-hero">
          <div class="hero-identity">
            <div class="hero-avatar relative">
              <AvatarEditor
                v-if="visible && accountId && hasAuth('system:account:update')"
                :key="accountId"
                :account-id="accountId"
                :disabled="!!pending"
                @saved="onAvatarSaved"
              />
              <FreesiaAccountAvatar
                class="avatar-edit-image size-full rounded-full"
                :path="localDetail.header.avatar"
                :label="localDetail.header.nickname || localDetail.header.username"
              />
            </div>
            <div class="hero-copy">
              <div class="hero-title-row">
                <h1 class="hero-title">{{ localDetail.header.username }}</h1>
                <ElTag :type="accountStatusTag.type">{{ t(accountStatusTag.textKey) }}</ElTag>
              </div>
              <p class="hero-subtitle">
                {{ localDetail.header.nickname || localDetail.header.realName || '-' }}
              </p>
            </div>
          </div>
        </section>

        <div
          ref="tabsShellRef"
          class="tab-scroll-shell"
          :class="{ 'is-scrollable': tabsScrollable }"
          @click.capture="tabsDrag.preventClickAfterDrag"
          @pointercancel="tabsDrag.endDrag"
          @pointerdown="startTabsDrag"
          @pointermove="tabsDrag.moveDrag"
          @pointerup="tabsDrag.endDrag"
        >
          <ElButton
            v-if="tabsScrollable"
            :icon="ArrowLeft"
            :disabled="!canScrollTabsLeft"
            link
            size="small"
            class="tab-scroll-nav tab-scroll-nav--left"
            aria-label="向左滚动标签"
            @click="scrollTabs('left')"
          />
          <ElTabs
            v-model="activeTab"
            class="edit-tabs tab-scroll-tabs"
            :class="{
              'is-dragging': tabsDrag.isDragging.value,
              'tabs-no-anim': !tabTransitionReady
            }"
          >
            <!-- 个人资料 -->
            <ElTabPane :label="t('pages.system.account.editDrawer.tabs.profile')" name="profile">
              <ElForm
                ref="profileFormRef"
                :model="profileForm"
                :rules="profileRules"
                :disabled="!!pending || !hasAuth('system:account:update')"
                label-position="top"
                class="edit-form edit-form--compact"
              >
                <ElFormItem
                  :label="t('pages.system.accountCenter.basicSettings.fields.nickname')"
                  prop="nickname"
                >
                  <ElInput
                    v-model="profileForm.nickname"
                    :placeholder="
                      t('pages.system.accountCenter.basicSettings.placeholders.nickname')
                    "
                  />
                </ElFormItem>
                <div class="form-grid">
                  <ElFormItem
                    :label="t('pages.system.accountCenter.basicSettings.fields.realName')"
                    prop="realName"
                  >
                    <ElInput
                      v-model="profileForm.realName"
                      :placeholder="
                        t('pages.system.accountCenter.basicSettings.placeholders.realName')
                      "
                    />
                  </ElFormItem>
                  <ElFormItem
                    :label="t('pages.system.accountCenter.basicSettings.fields.sex')"
                    prop="gender"
                  >
                    <ElSelect
                      v-model="profileForm.gender"
                      clearable
                      :value-on-clear="null"
                      class="w-full"
                      :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.sex')"
                    >
                      <ElOption
                        v-for="opt in genderOptions"
                        :key="opt.value"
                        :label="opt.label"
                        :value="opt.value"
                      />
                    </ElSelect>
                  </ElFormItem>
                  <ElFormItem
                    :label="t('pages.system.accountCenter.basicSettings.fields.email')"
                    prop="email"
                  >
                    <ElInput
                      v-model="profileForm.email"
                      :placeholder="
                        t('pages.system.accountCenter.basicSettings.placeholders.email')
                      "
                    />
                  </ElFormItem>
                  <ElFormItem
                    :label="t('pages.system.accountCenter.basicSettings.fields.mobile')"
                    prop="phone"
                  >
                    <ElInput
                      v-model="profileForm.phone"
                      :placeholder="
                        t('pages.system.accountCenter.basicSettings.placeholders.mobile')
                      "
                    />
                  </ElFormItem>
                  <ElFormItem
                    :label="t('pages.system.accountCenter.basicSettings.fields.position')"
                    prop="position"
                  >
                    <ElInput
                      v-model="profileForm.position"
                      :placeholder="
                        t('pages.system.accountCenter.basicSettings.placeholders.position')
                      "
                    />
                  </ElFormItem>
                  <ElFormItem
                    :label="t('pages.system.accountCenter.basicSettings.fields.company')"
                    prop="company"
                  >
                    <ElInput
                      v-model="profileForm.company"
                      :placeholder="
                        t('pages.system.accountCenter.basicSettings.placeholders.company')
                      "
                    />
                  </ElFormItem>
                </div>
                <ElFormItem
                  :label="t('pages.system.accountCenter.basicSettings.fields.address')"
                  prop="address"
                >
                  <ElInput
                    v-model="profileForm.address"
                    :placeholder="
                      t('pages.system.accountCenter.basicSettings.placeholders.address')
                    "
                  />
                </ElFormItem>
                <ElFormItem
                  :label="t('pages.system.accountCenter.basicSettings.fields.signature')"
                  prop="signature"
                >
                  <ElInput
                    v-model="profileForm.signature"
                    :placeholder="
                      t('pages.system.accountCenter.basicSettings.placeholders.signature')
                    "
                  />
                </ElFormItem>
                <ElFormItem
                  :label="t('pages.system.accountCenter.basicSettings.fields.description')"
                  prop="introduction"
                >
                  <ElInput
                    v-model="profileForm.introduction"
                    type="textarea"
                    :rows="4"
                    :placeholder="
                      t('pages.system.accountCenter.basicSettings.placeholders.description')
                    "
                  />
                </ElFormItem>
                <ElFormItem
                  :label="t('pages.system.accountCenter.basicSettings.fields.tags')"
                  prop="tags"
                >
                  <ElSelect
                    v-model="profileForm.tags"
                    :multiple-limit="10"
                    multiple
                    filterable
                    allow-create
                    default-first-option
                    :max-collapse-tags="3"
                    class="w-full"
                    :placeholder="t('pages.system.accountCenter.basicSettings.placeholders.tags')"
                  />
                </ElFormItem>
              </ElForm>
            </ElTabPane>

            <!-- 账号设置 -->
            <ElTabPane :label="t('pages.system.account.editDrawer.tabs.account')" name="account">
              <ElForm
                ref="accountFormRef"
                :model="accountForm"
                :rules="accountRules"
                :disabled="!!pending"
                label-position="top"
                class="edit-form edit-form--compact"
              >
                <ElFormItem
                  :label="t('pages.system.account.dialog.fields.username')"
                  prop="username"
                >
                  <ElInput
                    v-model="accountForm.username"
                    :disabled="!!pending || !hasAuth('system:account:update')"
                  />
                </ElFormItem>
                <ElFormItem
                  :label="t('pages.system.account.dialog.fields.roleCodes')"
                  prop="roleIds"
                >
                  <ElSelect
                    v-model="accountForm.roleIds"
                    multiple
                    filterable
                    class="w-full"
                    :loading="optionState.roles === 'loading'"
                    :disabled="
                      optionState.roles !== 'ready' || !hasAuth('system:account:assign-role')
                    "
                  >
                    <ElOption
                      v-for="role in roleList"
                      :key="role.roleId"
                      :value="role.roleId"
                      :label="role.roleName"
                      :disabled="!manageableRoleIds.includes(role.roleId)"
                    />
                  </ElSelect>
                  <ElButton
                    v-if="optionState.roles === 'failed'"
                    type="primary"
                    link
                    @click="loadOptions('roles')"
                  >
                    {{ t('pages.system.account.editDrawer.retryRoles') }}
                  </ElButton>
                </ElFormItem>
                <ElFormItem
                  :label="t('pages.system.account.editDrawer.fields.organization')"
                  prop="organizationId"
                >
                  <ElSelect
                    v-model="accountForm.organizationId"
                    clearable
                    filterable
                    class="w-full"
                    :loading="optionState.organizations === 'loading'"
                    :disabled="
                      optionState.organizations !== 'ready' ||
                      isSuperAccount ||
                      !hasAuth('system:account:transfer')
                    "
                  >
                    <ElOption
                      v-for="node in organizationOptions"
                      :key="node.id"
                      :label="node.label"
                      :value="node.id"
                      :disabled="node.root"
                    />
                  </ElSelect>
                  <ElButton
                    v-if="optionState.organizations === 'failed'"
                    type="primary"
                    link
                    @click="loadOptions('organizations')"
                  >
                    {{ t('pages.system.account.editDrawer.retryOrganizations') }}
                  </ElButton>
                </ElFormItem>
                <ElFormItem
                  :label="t('pages.system.account.editDrawer.fields.accountStatus')"
                  prop="accountStatus"
                >
                  <ElSelect
                    v-model="accountForm.accountStatus"
                    class="w-full"
                    :disabled="!canChangeStatus"
                  >
                    <ElOption
                      v-for="opt in statusOptions"
                      :key="opt.value"
                      :label="t(opt.labelKey)"
                      :value="opt.value"
                      :disabled="
                        String(opt.value) !== localDetail.account.status &&
                        !hasAuth(
                          opt.value === 2 ? 'system:account:disable' : 'system:account:enable'
                        )
                      "
                    />
                  </ElSelect>
                </ElFormItem>
              </ElForm>
            </ElTabPane>

            <!-- 账号安全 -->
            <ElTabPane :label="t('pages.system.account.editDrawer.tabs.security')" name="security">
              <div class="setting-list">
                <!-- 密码 -->
                <div class="setting-section setting-section--column">
                  <div class="setting-head">
                    <h3 class="setting-title">{{
                      t('pages.system.account.editDrawer.security.password.title')
                    }}</h3>
                    <p class="setting-desc">{{
                      t('pages.system.account.editDrawer.security.password.desc')
                    }}</p>
                  </div>
                  <!-- 用原生 form 包裹密码输入，消除浏览器 "Password field is not contained in a form" 警告；
                       @submit.prevent 拦截回车默认提交，改为触发重置密码 -->
                  <form class="setting-row" @submit.prevent="resetPassword">
                    <!-- 隐藏的 username 字段：供浏览器/密码管理器关联账号上下文，
                         消除 "Password forms should have (optionally hidden) username fields" 无障碍警告 -->
                    <input
                      :value="localDetail.header.username"
                      type="text"
                      name="username"
                      autocomplete="username"
                      aria-hidden="true"
                      tabindex="-1"
                      class="visually-hidden-username"
                    />
                    <ElInput
                      v-model="passwordValue"
                      :disabled="!canResetPassword || Boolean(pending)"
                      type="password"
                      show-password
                      autocomplete="new-password"
                      class="setting-block"
                      :placeholder="
                        t('pages.system.account.editDrawer.security.password.placeholder')
                      "
                    />
                    <ElButton
                      type="primary"
                      native-type="submit"
                      class="setting-row-btn"
                      :disabled="!canResetPassword || Boolean(pending)"
                      :aria-busy="pending === 'password'"
                    >
                      {{ t('pages.system.account.editDrawer.security.password.action') }}
                    </ElButton>
                  </form>
                </div>

                <!-- 安全邮箱 -->
                <div class="setting-section setting-section--column">
                  <div class="setting-head">
                    <h3 class="setting-title">{{
                      t('pages.system.account.editDrawer.security.email.title')
                    }}</h3>
                    <p class="setting-desc">{{
                      t('pages.system.account.editDrawer.security.email.desc')
                    }}</p>
                    <p
                      v-if="canManageSecurityEmail && localDetail.security.emailMfaEnabled"
                      class="setting-desc"
                      >{{ t('pages.system.account.editDrawer.security.email.mfaWarning') }}</p
                    >
                  </div>
                  <form class="setting-row" @submit.prevent="saveSecurityEmail()">
                    <ElInput
                      v-model="emailValue"
                      class="setting-block"
                      :readonly="!canManageSecurityEmail"
                      :disabled="!!pending"
                      :aria-label="t('pages.system.account.editDrawer.security.email.title')"
                      :placeholder="
                        t(
                          emailDraft === null
                            ? 'pages.system.account.editDrawer.security.email.placeholder'
                            : 'pages.system.account.editDrawer.security.email.prompt'
                        )
                      "
                    />
                    <div
                      v-if="canManageSecurityEmail"
                      class="setting-buttons setting-buttons--compact"
                    >
                      <ElButton
                        native-type="submit"
                        type="primary"
                        class="setting-email-btn"
                        :disabled="
                          !!pending || normalizedEmail === localDetail.security.securityEmail
                        "
                        :aria-busy="pending === 'email'"
                        >{{ t('pages.system.account.editDrawer.security.email.save') }}</ElButton
                      >
                      <ElButton
                        type="danger"
                        plain
                        class="freesia-batch-delete setting-email-btn"
                        :disabled="!!pending || !localDetail.security.securityEmail"
                        @click="saveSecurityEmail(true)"
                        >{{ t('pages.system.account.editDrawer.security.email.clear') }}</ElButton
                      >
                    </div>
                  </form>
                </div>

                <!-- 邮箱二次验证 -->
                <div class="setting-section">
                  <div class="setting-head">
                    <h3 class="setting-title">{{
                      t('pages.system.account.editDrawer.security.emailMfa.title')
                    }}</h3>
                    <p class="setting-desc">{{
                      t('pages.system.account.editDrawer.security.emailMfa.desc')
                    }}</p>
                  </div>
                  <div class="setting-action">
                    <ElTag>{{
                      localDetail.security.emailMfaEnabled
                        ? recoveryText.enabled
                        : recoveryText.disabled
                    }}</ElTag>
                    <ElButton
                      v-if="!isSuperAccount && hasAuth('system:account:disable-email-mfa')"
                      :disabled="!!pending || !localDetail.security.emailMfaEnabled"
                      @click="openRecovery('email')"
                      >{{ recoveryText.disableEmail }}</ElButton
                    >
                  </div>
                </div>

                <!-- TOTP 二次验证（仅可关闭） -->
                <div class="setting-section">
                  <div class="setting-head">
                    <h3 class="setting-title">{{
                      t('pages.system.account.editDrawer.security.totp.title')
                    }}</h3>
                    <p class="setting-desc">{{
                      t('pages.system.account.editDrawer.security.totp.desc')
                    }}</p>
                  </div>
                  <div class="setting-action">
                    <ElTag>{{
                      localDetail.security.totpMfaEnabled
                        ? recoveryText.enabled
                        : recoveryText.disabled
                    }}</ElTag>
                    <ElButton
                      v-if="!isSuperAccount && hasAuth('system:account:reset-totp')"
                      :disabled="!!pending || !localDetail.security.totpMfaEnabled"
                      @click="openRecovery('totp')"
                      >{{ recoveryText.resetTotp }}</ElButton
                    >
                  </div>
                </div>
              </div>
            </ElTabPane>

            <!-- 其它 -->
            <ElTabPane :label="t('pages.system.account.editDrawer.tabs.other')" name="other">
              <ElForm
                label-position="top"
                class="edit-form"
                :disabled="!!pending || !hasAuth('system:account:update')"
              >
                <ElFormItem :label="t('pages.system.account.dialog.fields.remark')">
                  <ElInput
                    v-model="accountForm.remark"
                    type="textarea"
                    :rows="4"
                    :maxlength="500"
                    show-word-limit
                    :placeholder="t('pages.system.account.dialog.placeholders.remark')"
                  />
                </ElFormItem>
              </ElForm>
            </ElTabPane>
          </ElTabs>
          <ElButton
            v-if="tabsScrollable"
            :icon="ArrowRight"
            :disabled="!canScrollTabsRight"
            link
            size="small"
            class="tab-scroll-nav tab-scroll-nav--right"
            aria-label="向右滚动标签"
            @click="scrollTabs('right')"
          />
        </div>
      </div>
    </template>
    <template #footer>
      <div v-if="localDetail" class="account-edit-actions">
        <ElButton
          type="primary"
          :disabled="
            Boolean(pending) ||
            (!hasAuth('system:account:update') &&
              !hasAuth('system:account:assign-role') &&
              !hasAuth('system:account:transfer') &&
              !canChangeStatus)
          "
          :aria-busy="Boolean(pending)"
          @click="saveAccount"
        >
          {{ t('pages.system.account.editDrawer.save') }}
        </ElButton>
      </div>
    </template>
    <ElDialog
      :model-value="recoveryKind !== null"
      :title="recoveryText.title"
      width="min(520px, 94vw)"
      append-to-body
      :close-on-click-modal="false"
      :close-on-press-escape="!pending"
      @update:model-value="
        (value) => {
          if (!value && !pending) recoveryKind = null
        }
      "
    >
      <p class="mb-3">{{ localDetail?.header.username }} · {{ accountId }}</p>
      <ElAlert :title="recoveryText.description" type="warning" :closable="false" class="mb-4" />
      <ElForm label-position="top">
        <ElFormItem :label="recoveryText.reason"
          ><ElInput
            v-model="recoveryReason"
            type="textarea"
            :maxlength="1000"
            :disabled="!!pending"
        /></ElFormItem>
        <ElCheckbox v-model="identityVerified" :disabled="!!pending">{{
          recoveryText.identity
        }}</ElCheckbox>
      </ElForm>
      <template #footer>
        <ElButton :disabled="!!pending" @click="recoveryKind = null">{{
          recoveryText.cancel
        }}</ElButton>
        <ElButton
          type="danger"
          :disabled="!!pending || !identityVerified || !recoveryReason.trim()"
          @click="recoverFactor"
          >{{ recoveryText.confirm }}</ElButton
        >
      </template>
    </ElDialog>
  </ElDrawer>
</template>

<script setup lang="ts">
  import { isAvatarPath } from '@/api/profile'
  import { validSecurityEmail } from '@/views/system/security-email'
  import { profileLengthRule } from '../../profile-fields'
  import { accountPatch, applyAccountPatch, profileDraft } from '../account-profile'
  import AvatarEditor from '@/views/system/account-center/components/AvatarEditor.vue'
  import FreesiaAccountAvatar from '@/components/core/media/freesia-account-avatar/index.vue'
  import { computed, nextTick, reactive, ref, watch } from 'vue'
  import { useWindowSize } from '@vueuse/core'
  import { ArrowLeft, ArrowRight } from '@element-plus/icons-vue'
  import { ElMessage, ElMessageBox } from 'element-plus'
  import type { FormInstance, FormRules } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { HttpError } from '@/utils/http/error'
  import { logger } from '@/utils/sys/logger'
  import { useHorizontalDragScroll } from '@/hooks'
  import {
    fetchAdminDisableTotp,
    fetchAdminResetPassword,
    fetchAdminSetSecurityEmail,
    fetchAdminDisableEmailMfa,
    fetchAssignableAccountRoles,
    fetchChangeAccountStatus,
    fetchGetAccountDetailCard,
    fetchTransferAccountOrganization,
    fetchUpdateAccountProfile,
    fetchUpdateAccountRoles
  } from '@/api/system-manage'
  import { getOrganizationOptions, type Organization } from '@/api/organization'
  import { useAccountStore } from '@/store/modules/user'
  import { useAuth } from '@/hooks/core/useAuth'

  const props = defineProps<{
    visible: boolean
    detail?: Api.SystemManage.AccountDetailCard
  }>()

  const emit = defineEmits<{
    (e: 'update:visible', value: boolean): void
    (e: 'saved'): void
  }>()

  const { t, locale } = useI18n()
  const { hasAuth } = useAuth()
  const store = useAccountStore()
  const { width } = useWindowSize()
  const activeTab = ref('profile')
  // tab 切换动画开关：抽屉滑入期间关闭（避免上次选中的 tab 颜色渐变重放造成"闪一下"），
  // 抽屉完全打开后(@opened)再开启，保证正常点击切换仍有过渡。
  const tabTransitionReady = ref(false)
  // 保存期间只阻止重复提交，不给按钮插入图标或改变宽度。
  const pending = ref('')
  const statusUncertain = ref(false)
  // 保存成功或状态请求结果不明后置为 true；仅在抽屉关闭时通知列表刷新一次，
  // 避免每次保存都触发列表 loading 导致表格抖动。
  const dirty = ref(false)
  const localDetail = ref<Api.SystemManage.AccountDetailCard | undefined>(props.detail)
  const roleList = ref<Api.SystemManage.RoleOption[]>([])
  const manageableRoleIds = ref<string[]>([])
  const originalRoleIds = ref<string[]>([])
  const organizations = ref<Organization[]>([])
  const organizationOptions = computed(() => {
    const options: Array<{ id: string; label: string; name: string; root: boolean }> = []
    function visit(nodes: Organization[], depth: number) {
      for (const node of nodes) {
        options.push({
          id: node.id,
          name: node.name,
          label: `${'　'.repeat(depth)}${node.name} (${node.code})`,
          root: node.root
        })
        visit(node.children ?? [], depth + 1)
      }
    }
    visit(organizations.value, 0)
    const current = localDetail.value?.account
    if (current?.organizationId && !options.some((node) => node.id === current.organizationId)) {
      options.unshift({
        id: current.organizationId,
        name: current.organizationName || current.organizationId,
        label: current.organizationName || current.organizationId,
        root: true
      })
    }
    return options
  })

  const drawerVisible = computed({
    get: () => props.visible,
    set: (value) => emit('update:visible', value)
  })

  const drawerSize = computed(() => {
    if (width.value <= 640) return '100%'
    if (width.value <= 960) return '86%'
    return '760px'
  })

  const profileFormRef = ref<FormInstance>()
  const accountFormRef = ref<FormInstance>()

  const profileForm = reactive(profileDraft())

  const accountForm = reactive({
    username: '',
    roleIds: [] as string[],
    organizationId: null as string | null,
    accountStatus: 1,
    remark: ''
  })

  const passwordValue = ref('')
  const isSuperAccount = computed(() => localDetail.value?.account.roleCodes.includes('R_SUPER'))

  // ===== Tab 横向拖拽滚动（与账号信息抽屉一致，移动端/桌面端同款 touch 事件） =====
  const tabsShellRef = ref<HTMLElement>()
  const tabsScrollable = ref(false)
  const canScrollTabsLeft = ref(false)
  const canScrollTabsRight = ref(false)
  const tabsDrag = useHorizontalDragScroll()

  const getTabsScroller = (shell?: HTMLElement) =>
    shell?.querySelector<HTMLElement>('.el-tabs__nav-scroll')

  const updateTabsScrollState = () => {
    const scroller = getTabsScroller(tabsShellRef.value)
    if (!scroller) {
      tabsScrollable.value = false
      canScrollTabsLeft.value = false
      canScrollTabsRight.value = false
      return
    }
    const maxScrollLeft = scroller.scrollWidth - scroller.clientWidth
    tabsScrollable.value = maxScrollLeft > 1
    canScrollTabsLeft.value = scroller.scrollLeft > 1
    canScrollTabsRight.value = scroller.scrollLeft < maxScrollLeft - 1
  }

  const scrollTabs = (direction: 'left' | 'right') => {
    const scroller = getTabsScroller(tabsShellRef.value)
    if (!scroller) return
    const distance = Math.max(scroller.clientWidth * 0.8, 96)
    scroller.scrollBy({
      left: direction === 'left' ? -distance : distance,
      behavior: 'smooth'
    })
    window.setTimeout(updateTabsScrollState, 260)
  }

  // 仅当指针落在标签条（nav-scroll）上才发起拖拽，避免影响 Tab 内表单控件的交互。
  const startTabsDrag = (event: PointerEvent) => {
    const target = event.target as HTMLElement | null
    if (!target || !target.closest('.el-tabs__nav-scroll')) return
    tabsDrag.startDrag(event, getTabsScroller(tabsShellRef.value), updateTabsScrollState)
  }

  const genderOptions = computed(() => [
    { value: 0, label: t('pages.system.accountCenter.sex.unknown') },
    { value: 1, label: t('pages.system.accountCenter.sex.male') },
    { value: 2, label: t('pages.system.accountCenter.sex.female') },
    { value: 3, label: t('pages.system.accountCenter.sex.other') }
  ])

  const statusOptions = [
    { value: 1, labelKey: 'pages.system.account.status.enabled' },
    { value: 3, labelKey: 'pages.system.account.status.abnormal' },
    { value: 2, labelKey: 'pages.system.account.status.disabled' }
  ]
  const canChangeStatus = computed(() => {
    const account = localDetail.value?.account
    return (
      !!account &&
      !isSuperAccount.value &&
      (hasAuth('system:account:disable') || hasAuth('system:account:enable'))
    )
  })
  const canManageSecurityEmail = computed(
    () => !isSuperAccount.value && hasAuth('system:account:manage-security-email')
  )
  // null follows the saved address. An empty string is an intentional, unsaved edit.
  const emailDraft = ref<string | null>(null)
  const emailValue = computed({
    get: () => emailDraft.value ?? localDetail.value?.security.securityEmail ?? '',
    set: (value: string) => {
      emailDraft.value = value.trim() ? value : ''
    }
  })
  const normalizedEmail = computed(() => emailValue.value.trim().toLowerCase() || null)
  const canResetPassword = computed(() => {
    const account = localDetail.value?.account
    return (
      !!account &&
      !isSuperAccount.value &&
      account.status !== '2' &&
      hasAuth('system:account:reset-password')
    )
  })

  const lengthRule = (max: number) => profileLengthRule(max, t)
  const profileRules = computed<FormRules>(() => ({
    realName: [lengthRule(50)],
    nickname: [lengthRule(100)],
    email: [lengthRule(254)],
    phone: [lengthRule(32)],
    address: [lengthRule(255)],
    introduction: [lengthRule(1000)],
    signature: [lengthRule(255)],
    position: [lengthRule(50)],
    company: [lengthRule(100)],
    tags: [
      {
        validator: (_, tags: string[]) => tags.every((tag) => tag.trim().length <= 16),
        message: t('pages.system.accountCenter.basicSettings.validation.tagLength'),
        trigger: 'change'
      }
    ]
  }))

  const accountRules = computed<FormRules>(() => ({
    username: [
      {
        required: true,
        message: t('pages.system.account.dialog.validation.usernameRequired'),
        trigger: 'blur'
      },
      {
        min: 3,
        max: 50,
        message: t('pages.system.account.dialog.validation.usernameLength'),
        trigger: 'blur'
      }
    ]
  }))

  const accountStatusTag = computed(() => {
    const map: Record<
      string,
      { type: 'success' | 'info' | 'warning' | 'danger'; textKey: string }
    > = {
      '1': { type: 'success', textKey: 'pages.system.account.status.enabled' },
      '2': { type: 'info', textKey: 'pages.system.account.status.disabled' },
      '3': { type: 'warning', textKey: 'pages.system.account.status.abnormal' }
    }
    return (
      map[localDetail.value?.header.status ?? ''] || {
        type: 'info' as const,
        textKey: 'common.status.unknown'
      }
    )
  })

  const accountId = computed(() => localDetail.value?.account.accountId || '')

  const syncFromDetail = () => {
    const detail = localDetail.value
    if (!detail) return
    Object.assign(profileForm, profileDraft(detail.profile))
    emailDraft.value = null
    accountForm.username = detail.account.username || ''
    accountForm.roleIds = (detail.account.roles || []).map((role) => role.roleId)
    originalRoleIds.value = [...accountForm.roleIds]
    accountForm.organizationId = detail.account.organizationId
    accountForm.accountStatus = Number(detail.account.status) || 1
    statusUncertain.value = false
    accountForm.remark = detail.account.remark || ''

    passwordValue.value = ''
  }

  const onAvatarSaved = (path: string) => {
    if (!localDetail.value || !isAvatarPath(path, accountId.value)) return
    localDetail.value.account.avatar = localDetail.value.header.avatar = path
    if (store.activeUserId === accountId.value) store.setAccountInfo({ avatar: path })
    dirty.value = true
  }

  function initialTab() {
    if (hasAuth('system:account:update')) return 'profile'
    if (
      hasAuth('system:account:transfer') ||
      hasAuth('system:account:assign-role') ||
      canChangeStatus.value
    )
      return 'account'
    return 'security'
  }

  type OptionKind = 'roles' | 'organizations'
  const optionState = reactive<Record<OptionKind, 'idle' | 'loading' | 'ready' | 'failed'>>({
    roles: 'idle',
    organizations: 'idle'
  })
  let generation = 0
  async function loadOptions(kind: OptionKind) {
    const current = generation
    if (optionState[kind] === 'loading') return
    optionState[kind] = 'loading'
    try {
      if (kind === 'roles') {
        const available = await fetchAssignableAccountRoles(accountId.value)
        if (current !== generation) return
        const assigned = localDetail.value?.account.roles ?? []
        manageableRoleIds.value = available.map((role) => role.roleId)
        roleList.value = [
          ...available,
          ...assigned.filter((role) => !manageableRoleIds.value.includes(role.roleId))
        ]
      } else {
        const nodes = await getOrganizationOptions('system:account:transfer')
        if (current !== generation) return
        organizations.value = nodes
      }
      optionState[kind] = 'ready'
    } catch (error) {
      if (current !== generation) return
      optionState[kind] = 'failed'
      if (!(error instanceof HttpError)) logger.error('accountDetail', error)
    }
  }

  watch(
    [() => props.visible, () => props.detail],
    ([visible, detail], _, onCleanup) => {
      onCleanup(() => {
        generation++
      })
      passwordValue.value = ''
      if (visible && detail) {
        dirty.value = false
        localDetail.value = detail
        activeTab.value = initialTab()
        syncFromDetail()
        optionState.roles = optionState.organizations = 'idle'
        manageableRoleIds.value = []
        roleList.value = [...detail.account.roles]
        organizations.value = []
        if (hasAuth('system:account:assign-role')) void loadOptions('roles')
        if (!isSuperAccount.value && hasAuth('system:account:transfer'))
          void loadOptions('organizations')
        // 内容复用（未销毁）时清除上一次的校验态，避免重新打开仍显示红色报错。
        nextTick(() => {
          profileFormRef.value?.clearValidate()
          accountFormRef.value?.clearValidate()
        })
      }
    },
    { immediate: true }
  )

  const beforeClose = (done: () => void) => {
    if (!pending.value) done()
  }

  const handleClosed = () => {
    tabTransitionReady.value = false
    activeTab.value = 'profile'
    if (dirty.value) {
      dirty.value = false
      emit('saved')
    }
  }

  watch(
    () => [props.visible, activeTab.value, width.value, Boolean(localDetail.value)],
    () => {
      nextTick(updateTabsScrollState)
    },
    { immediate: true }
  )

  const saveAccount = async () => {
    if (pending.value || !localDetail.value) return
    pending.value = 'account'
    let savedOtherChanges = false
    try {
      const targetId = accountId.value
      const submitted = accountPatch(localDetail.value, profileForm, accountForm)
      const submittedRoleIds = [...accountForm.roleIds]
      const submittedRoles = roleList.value.filter((role) => submittedRoleIds.includes(role.roleId))
      const nextStatus = accountForm.accountStatus as 1 | 2 | 3
      const statusChanged =
        statusUncertain.value || String(nextStatus) !== localDetail.value.account.status
      const statusAction = nextStatus === 2 ? 'disable' : 'enable'
      const basicChanged = Object.keys(submitted).length > 0
      const destination = accountForm.organizationId || null
      const organizationChanged = destination !== localDetail.value.account.organizationId
      const addRoleIds = accountForm.roleIds.filter(
        (id) => manageableRoleIds.value.includes(id) && !originalRoleIds.value.includes(id)
      )
      const removeRoleIds = originalRoleIds.value.filter(
        (id) => manageableRoleIds.value.includes(id) && !accountForm.roleIds.includes(id)
      )
      if ((addRoleIds.length || removeRoleIds.length) && !hasAuth('system:account:assign-role')) {
        ElMessage.error(t('pages.system.account.editDrawer.messages.roleDenied'))
        return
      }
      const missingPermission = [
        basicChanged && 'system:account:update',
        organizationChanged && 'system:account:transfer',
        statusChanged && `system:account:${statusAction}`
      ].find((permission) => permission && !hasAuth(permission))
      if (missingPermission) {
        logger.error('accountSaveDenied', missingPermission)
        ElMessage.error(t('httpMsg.forbidden'))
        return
      }
      if (basicChanged) {
        const validations = await Promise.all([
          profileFormRef.value?.validate().catch(() => false),
          accountFormRef.value?.validate().catch(() => false)
        ])
        if (validations.some((valid) => !valid)) {
          activeTab.value = validations[0] ? 'account' : 'profile'
          return
        }
      }
      if (statusChanged && ![1, 2, 3].includes(nextStatus)) {
        throw new Error(t('pages.system.account.lifecycle.failed'))
      }
      if (organizationChanged) {
        await fetchTransferAccountOrganization(targetId, destination)
        const next = organizationOptions.value.find((node) => node.id === destination)
        for (const snapshot of [localDetail.value.header, localDetail.value.account]) {
          snapshot.organizationId = destination
          snapshot.organizationName = next?.name ?? null
        }
        dirty.value = true
        savedOtherChanges = true
      }
      if (basicChanged) {
        if (!(await fetchUpdateAccountProfile(targetId, submitted))) {
          throw new Error(t('pages.system.account.lifecycle.saveFailed'))
        }
        applyAccountPatch(localDetail.value, submitted)
        if (store.activeUserId === targetId) {
          const { username, nickname, email, phone } = submitted
          store.setAccountInfo({
            ...(username !== undefined && { userName: username }),
            ...(nickname !== undefined && { nickname }),
            ...(email !== undefined && { email: email ?? '' }),
            ...(phone !== undefined && { phone: phone ?? undefined })
          })
        }
        Object.assign(profileForm, profileDraft(localDetail.value.profile))
        dirty.value = true
        savedOtherChanges = true
      }
      if (addRoleIds.length || removeRoleIds.length) {
        await fetchUpdateAccountRoles(targetId, { addRoleIds, removeRoleIds })
        originalRoleIds.value = submittedRoleIds
        for (const snapshot of [localDetail.value.header, localDetail.value.account]) {
          snapshot.roles = submittedRoles
          snapshot.roleCodes = submittedRoles.map((role) => role.roleCode)
        }
        dirty.value = true
        savedOtherChanges = true
      }
      // Status is a separate authorized command, applied last so self-disable cannot
      // interrupt the preceding profile/organization/role requests.
      if (statusChanged) {
        // A timeout may hide a committed change. Even selecting the original value
        // must explicitly apply that desired state on the next Save.
        statusUncertain.value = true
        dirty.value = true
        if (!(await fetchChangeAccountStatus(targetId, nextStatus))) {
          throw new Error(t('pages.system.account.lifecycle.failed'))
        }
        dirty.value = true
        localDetail.value.account.status = String(nextStatus)
        localDetail.value.header.status = String(nextStatus)
        statusUncertain.value = false
      }
      ElMessage.success(t('pages.system.account.editDrawer.messages.success'))
      dirty.value = true
    } catch (failure) {
      // Keep the draft on failure; uncertain status is explicitly reapplied on retry.
      const message =
        failure instanceof HttpError
          ? failure.message
          : t('pages.system.account.lifecycle.saveFailed')
      ElMessage.error(
        savedOtherChanges
          ? `${t('pages.system.account.lifecycle.partialSave')} ${message}`
          : message
      )
    } finally {
      pending.value = ''
    }
  }

  function securityFailure(error: unknown, unconfirmed: string) {
    // A rejection can explain what to correct. A timeout does not prove the change failed.
    if (
      error instanceof HttpError &&
      error.httpStatus !== undefined &&
      error.httpStatus >= 400 &&
      error.httpStatus < 500 &&
      error.httpStatus !== 408
    ) {
      return error.message
    }
    return unconfirmed
  }

  // Refresh the security snapshot only. Never rebase a stale email edit or reset unrelated drafts.
  async function reloadSecurity(target: string, current: number, conflict = false) {
    const detail = await fetchGetAccountDetailCard(target)
    const card = localDetail.value
    if (!card || current !== generation || accountId.value !== target) return
    if (
      conflict ||
      (emailDraft.value !== null && card.security.securityEmail !== detail.security.securityEmail)
    ) {
      emailDraft.value = null
      ElMessage.warning(t('pages.system.account.editDrawer.security.email.concurrentChange'))
    }
    card.security = detail.security
  }

  async function saveSecurityEmail(clear = false) {
    const security = localDetail.value?.security
    if (!security || pending.value || !canManageSecurityEmail.value) return
    const email = clear ? null : normalizedEmail.value
    if (email === security.securityEmail) return
    if (email && !validSecurityEmail(email)) {
      ElMessage.error(t('pages.system.accountCenter.security.email.dialog.emailInvalid'))
      return
    }
    const target = accountId.value
    const current = generation
    const isCurrent = () => current === generation && accountId.value === target
    pending.value = 'email'
    try {
      if (!email) {
        const message = t('pages.system.account.editDrawer.security.email.clearConfirm')
        const warning = t('pages.system.account.editDrawer.security.email.mfaWarning')
        const confirmed = await ElMessageBox.confirm(
          security.emailMfaEnabled ? `${message} ${warning}` : message,
          t('pages.system.account.editDrawer.security.email.clearConfirmTitle'),
          { type: 'warning' }
        ).catch(() => false)
        if (!confirmed || !isCurrent()) return
      }
      const result = await fetchAdminSetSecurityEmail(target, {
        email,
        securityVersion: security.securityVersion
      })
      if (!isCurrent()) return
      if (result.changed) {
        Object.assign(security, {
          securityEmail: email,
          emailVerifiedAt: null,
          emailMfaEnabled: false,
          securityVersion: result.securityVersion
        })
        dirty.value = true
      }
      emailDraft.value = null
      if (!['NOT_REQUIRED', 'SMTP_ACCEPTED'].includes(result.notification)) {
        ElMessage.warning(t('pages.system.account.editDrawer.security.email.noticeUnconfirmed'))
      } else {
        ElMessage.success(
          t(
            email
              ? 'pages.system.account.editDrawer.messages.emailUpdated'
              : 'pages.system.account.editDrawer.messages.emailCleared'
          )
        )
      }
    } catch (error) {
      if (!isCurrent()) return
      dirty.value = true
      if (error instanceof HttpError && error.code === 10104) {
        try {
          await reloadSecurity(target, current, true)
          return
        } catch {
          // The read failed. Keep the draft and original version until the editor can reload.
          if (!isCurrent()) return
        }
      }
      ElMessage.error(
        securityFailure(error, t('pages.system.account.editDrawer.security.email.failed'))
      )
    } finally {
      pending.value = ''
    }
  }

  const resetPassword = async () => {
    if (pending.value || !canResetPassword.value) return
    const value = passwordValue.value
    if (!value.trim()) {
      ElMessage.error(
        t(
          value
            ? 'pages.system.account.editDrawer.messages.passwordBlank'
            : 'pages.system.account.editDrawer.messages.passwordRequired'
        )
      )
      return
    }
    const target = accountId.value
    pending.value = 'password'
    try {
      await fetchAdminResetPassword(target, { newPassword: value })
      if (accountId.value === target && passwordValue.value === value) passwordValue.value = ''
      ElMessage.success(t('pages.system.account.editDrawer.messages.passwordReset'))
      // Keep this mounted drawer and all other unsaved fields intact.
      dirty.value = true
    } catch (error) {
      if (accountId.value === target) {
        ElMessage.error(
          securityFailure(error, t('pages.system.account.editDrawer.security.password.failed'))
        )
      }
      // A lost response is not evidence of rollback; do not replay automatically.
      dirty.value = true
    } finally {
      pending.value = ''
    }
  }

  const recoveryKind = ref<'totp' | 'email' | null>(null)
  const recoveryReason = ref('')
  const identityVerified = ref(false)
  const recoveryText = computed(() =>
    locale.value === 'en'
      ? {
          title: 'Turn off a verification method',
          description:
            recoveryKind.value === 'totp'
              ? 'This removes the authenticator and its recovery codes and signs the account out on all devices. The security email stays linked.'
              : 'This signs the account out on all devices. The security email stays linked and the authenticator is unchanged.',
          reason: 'Reason',
          identity: 'I have verified the account owner’s identity',
          confirm: 'Turn off',
          cancel: 'Cancel',
          enabled: 'Enabled',
          disabled: 'Disabled',
          resetTotp: 'Turn off authenticator',
          disableEmail: 'Turn off email verification',
          failed:
            'We could not confirm the change. Refresh the page and check the account’s security settings.'
        }
      : {
          title: '关闭验证方式',
          description:
            recoveryKind.value === 'totp'
              ? '关闭后，原验证器和恢复码将失效，该账号会在所有设备上退出登录。已绑定的安全邮箱不变。'
              : '关闭后，该账号会在所有设备上退出登录。已绑定的安全邮箱和验证器不变。',
          reason: '操作原因',
          identity: '我已核实账号本人身份',
          confirm: '确认关闭',
          cancel: '取消',
          enabled: '已启用',
          disabled: '未启用',
          resetTotp: '关闭验证器',
          disableEmail: '关闭邮箱二次验证',
          failed: '暂时无法确认是否已关闭。请刷新页面，查看该账号的安全设置。'
        }
  )
  function openRecovery(kind: 'totp' | 'email') {
    recoveryKind.value = kind
    recoveryReason.value = ''
    identityVerified.value = false
  }
  watch(
    () => props.visible,
    () => {
      recoveryKind.value = null
      recoveryReason.value = ''
      identityVerified.value = false
    }
  )
  watch(accountId, () => {
    recoveryKind.value = null
    recoveryReason.value = ''
    identityVerified.value = false
  })
  async function recoverFactor() {
    if (
      !recoveryKind.value ||
      pending.value ||
      !identityVerified.value ||
      !recoveryReason.value.trim()
    )
      return
    const kind = recoveryKind.value
    const current = generation
    const target = accountId.value
    pending.value = 'factor-recovery'
    try {
      const declaration = { reason: recoveryReason.value, identityVerified: identityVerified.value }
      if (kind === 'totp') await fetchAdminDisableTotp(target, declaration)
      else await fetchAdminDisableEmailMfa(target, declaration)
      if (current !== generation || target !== accountId.value) return
      recoveryKind.value = null
      dirty.value = true
      await reloadSecurity(target, current)
    } catch (error) {
      if (target === accountId.value && recoveryKind.value === kind) {
        ElMessage.error(securityFailure(error, recoveryText.value.failed))
      }
    } finally {
      pending.value = ''
    }
  }
</script>

<style scoped>
  .account-edit-drawer :deep(.el-drawer__body) {
    padding: 0;
  }

  .account-edit-page {
    width: min(100%, 760px);
    height: 100%;
    padding: 20px 24px 28px;
    margin: 0 auto;
    overflow-y: auto;
  }

  .edit-hero {
    padding-bottom: 8px;
  }

  .hero-identity {
    display: grid;
    grid-template-columns: 80px minmax(0, 1fr);
    gap: 16px;
    align-items: center;
  }

  .hero-avatar {
    width: 80px;
    height: 80px;
    border-radius: 50%;
  }

  .hero-copy {
    display: flex;
    flex-direction: column;
    justify-content: center;
    min-width: 0;
    min-height: 80px;
  }

  .hero-title-row {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    align-items: center;
  }

  .hero-title {
    margin: 0;
    font-size: 24px;
    font-weight: 600;
    line-height: 32px;
    color: var(--freesia-text-color);
    overflow-wrap: anywhere;
  }

  .hero-subtitle {
    margin: 8px 0 0;
    font-size: 14px;
    line-height: 22px;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
    overflow-wrap: anywhere;
  }

  .edit-form {
    max-width: 640px;
  }

  .edit-form--compact {
    padding-top: 7px;
  }

  .edit-form--compact :deep(.el-form-item) {
    margin-bottom: 12px;
  }

  .edit-form--compact :deep(.el-form-item__label) {
    height: 22px !important;
    margin-bottom: 15px;
    line-height: 22px !important;
  }

  .edit-form :deep(.el-select),
  .edit-form :deep(.el-input),
  .edit-form :deep(.el-textarea) {
    width: 100%;
  }

  .form-grid {
    display: grid;

    /* 响应式：每列至少 220px，容器更窄时自动降为单列，避免输入框被无限压缩 */
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
    column-gap: 20px;
  }

  .account-edit-actions {
    width: min(100%, 760px);
    padding: 0 24px;
    margin: 0 auto;
    text-align: left;
  }

  .w-full {
    width: 100%;
  }

  .setting-list {
    display: flex;
    flex-direction: column;
  }

  .setting-section {
    display: flex;
    gap: 16px;
    align-items: center;
    justify-content: space-between;
    padding: 16px 0;
    border-bottom: 1px solid var(--el-border-color-lighter);
  }

  .setting-section--column {
    flex-direction: column;
    align-items: stretch;
  }

  .setting-head {
    min-width: 0;
  }

  .setting-title {
    margin: 0;
    font-size: 15px;
    font-weight: 500;
    line-height: 22px;
    color: var(--freesia-text-color);
  }

  .setting-desc {
    margin: 4px 0 0;
    font-size: 12px;
    line-height: 18px;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
  }

  .setting-action {
    flex: 0 0 auto;
  }

  .setting-row {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    align-items: center;
    width: 100%;
    margin-top: 12px;
  }

  /* 隐藏的 username 字段：用 0 尺寸而非 display:none / visibility:hidden，
     后两者会让浏览器忽略该字段、无法与密码框关联（autofill 上下文失效）。 */
  .visually-hidden-username {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    margin: -1px;
    overflow: hidden;
    clip: rect(0, 0, 0, 0);
    white-space: nowrap;
    border: 0;
  }

  .setting-block {
    /* 输入框不再拉伸撑满：固定一个合适基准宽度，让保存/清除按钮紧贴其右侧并整体左对齐；
       窄屏时缩到最小宽度（新边界 220px）后按钮整体换行，而不是把输入框压扁。 */
    flex: 0 1 360px;
    min-width: min(220px, 100%);
  }

  .setting-row-btn {
    flex-shrink: 0;
  }

  .setting-buttons {
    display: flex;
    flex-shrink: 0;
    gap: 8px;
  }

  /* 安全邮箱两个按钮（保存 + 清除）更紧凑 */
  .setting-buttons--compact {
    gap: 4px;
  }

  /* 安全邮箱按钮固定最小宽度：loading 时左侧多出的 spinner 不再撑宽按钮、挤压周围元素。
     min-width 预留出 spinner 占位，文字保持居中，宽度在 loading 前后保持一致。 */
  .setting-email-btn {
    min-width: 96px;
  }

  /* ===== Tab 横向拖拽滚动（与账号信息抽屉一致） ===== */
  .edit-tabs {
    margin-top: 14px;
  }

  .tab-scroll-shell {
    position: relative;
  }

  .tab-scroll-shell.is-scrollable .tab-scroll-tabs :deep(.el-tabs__header) {
    padding-right: 28px;
    padding-left: 28px;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-wrap.is-scrollable) {
    padding: 0;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-prev),
  .tab-scroll-tabs :deep(.el-tabs__nav-next) {
    display: none;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-scroll) {
    overflow-x: auto;
    scrollbar-width: none;
    touch-action: pan-y;
    cursor: grab;
    user-select: none;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-scroll::-webkit-scrollbar) {
    display: none;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav) {
    flex-wrap: nowrap;
    transform: none !important;
  }

  .tab-scroll-tabs.is-dragging :deep(.el-tabs__nav-scroll) {
    cursor: grabbing;
  }

  .tab-scroll-nav {
    position: absolute;
    top: 0;
    z-index: 2;
    width: 24px;
    height: 32px;
    padding: 0;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
  }

  .tab-scroll-nav--left {
    left: 0;
  }

  .tab-scroll-nav--right {
    right: 0;
  }

  .tab-scroll-nav.is-disabled {
    opacity: 0.35;
  }

  .edit-tabs :deep(.el-tabs__header) {
    margin-bottom: 2px;
  }

  .tabs-no-anim :deep(.el-tabs__item) {
    transition: none !important;
  }

  @media (width <= 640px) {
    .account-edit-actions {
      padding: 0 16px;
    }

    .account-edit-page {
      width: 100%;
      padding: 16px 16px 24px;
    }

    .form-grid {
      grid-template-columns: 1fr;
    }
  }
</style>
