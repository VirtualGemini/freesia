<template>
  <ElDrawer
    :close-on-press-escape="false"
    :close-on-click-modal="false"
    v-model="visible"
    :title="t('pages.system.role.actions.permission')"
    :size="drawerSize"
    append-to-body
    modal-class="account-drawer-modal"
    class="role-permission-drawer"
    :before-close="beforeClose"
    destroy-on-close
    @opened="tabTransitionReady = true"
    @closed="handleClosed"
  >
    <ElScrollbar>
      <ElForm
        class="permission-page"
        label-position="top"
        :inert="saving || undefined"
        :aria-busy="saving"
      >
        <RoleRightsFields
          ref="fields"
          v-model="rights"
          :permissions="permissions"
          :organizations="organizations"
          :ready="tabTransitionReady"
        />
      </ElForm>
    </ElScrollbar>
    <template #footer>
      <div class="permission-actions">
        <ElButton
          type="primary"
          :disabled="saving || !optionsReady || !hasAuth('system:role:permission')"
          :aria-busy="saving"
          @click="save"
        >
          {{ t('table.form.submit') }}
        </ElButton>
        <div
          v-if="fields?.tab === 'menu'"
          class="permission-tools freesia-button-row"
          :inert="saving || undefined"
        >
          <ElButton @click="fields.toggleSelection()">
            {{
              t(`pages.system.role.permissions.${fields.selectedAll ? 'clearAll' : 'selectAll'}`)
            }}
          </ElButton>
          <ElButton @click="fields.toggleExpansion()">
            {{ t(`pages.system.role.permissions.${fields.expanded ? 'collapse' : 'expand'}`) }}
          </ElButton>
        </div>
      </div>
    </template>
  </ElDrawer>
</template>
<script setup lang="ts">
  import { useFormSubmission } from '@/hooks/core/useFormSubmission'
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import { useI18n } from 'vue-i18n'
  import request from '@/utils/http'
  import { getOrganizationOptions, type Organization } from '@/api/organization'
  import { useMenuStore } from '@/store/modules/menu'
  import { useAccountStore } from '@/store/modules/user'
  import { useAuth } from '@/hooks/core/useAuth'
  import RoleRightsFields, {
    type PermissionNode,
    type RoleRights
  } from '@/components/business/role-rights-fields.vue'
  const props = defineProps<{
    modelValue: boolean
    roleData?: Api.SystemManage.RoleListItem
  }>()
  const emit = defineEmits<{
    (event: 'update:modelValue', value: boolean): void
    (event: 'success'): void
  }>()
  const { t } = useI18n()
  const account = useAccountStore()
  const { hasAuth } = useAuth()
  const { width } = useViewportSize()
  const tabTransitionReady = ref(false)
  const drawerSize = computed(() => {
    if (width.value <= 640) return '100%'
    if (width.value <= 960) return '86%'
    return '760px'
  })

  const fields = ref<InstanceType<typeof RoleRightsFields>>()
  const permissions = shallowRef<PermissionNode[]>([])
  const organizations = shallowRef<Organization[]>([])
  const optionsReady = ref(false)
  let optionsGeneration = 0
  let optionsFlight: Promise<boolean> | undefined
  const visible = computed({
    get: () => props.modelValue,
    set: (value) => emit('update:modelValue', value)
  })
  const { pending: saving, submit } = useFormSubmission(visible)
  let saved = false
  const rights = ref<RoleRights>({ dataScope: 'SELF', customOrganizationIds: [], menuIds: [] })
  watch(visible, (open) => {
    const source = props.roleData
    if (!open || !source) return
    saved = false
    tabTransitionReady.value = false
    rights.value = {
      dataScope: source.dataScope,
      customOrganizationIds: [...source.customOrganizationIds],
      menuIds: [...source.menuIds]
    }
  })
  function beforeClose() {
    if (!saving.value) visible.value = false
  }
  watch([() => account.info.accountId, () => account.info.buttons?.join()], () => {
    visible.value = false
    saved = false
    optionsGeneration++
    optionsReady.value = false
    optionsFlight = undefined
    permissions.value = []
    organizations.value = []
  })
  // Keep the active draft intact. The next opening must use fresh role options
  // after menu maintenance, not after an ordinary locale switch.
  const menus = useMenuStore()
  watch(
    () => menus.menuList,
    () => {
      if (visible.value) return
      optionsGeneration++
      optionsReady.value = false
      optionsFlight = undefined
    }
  )
  async function prepare(force = false) {
    const permission = 'system:role:permission'
    if (!hasAuth(permission)) return false
    if (force) optionsReady.value = false
    if (optionsFlight) return optionsFlight
    if (optionsReady.value && !force) return true
    const generation = optionsGeneration
    const flight = Promise.all([
      request.get<PermissionNode[]>({ url: '/api/role/permission-options' }),
      getOrganizationOptions(permission)
    ]).then(([menuOptions, organizationOptions]) => {
      if (generation !== optionsGeneration) return false
      permissions.value = menuOptions
      organizations.value = organizationOptions
      optionsReady.value = true
      return true
    })
    optionsFlight = flight
    try {
      return await flight
    } finally {
      if (optionsFlight === flight) optionsFlight = undefined
    }
  }
  defineExpose({ prepare })
  function handleClosed() {
    if (visible.value) return
    rights.value = { dataScope: 'SELF', customOrganizationIds: [], menuIds: [] }
    tabTransitionReady.value = false
    if (saved) {
      saved = false
      emit('success')
    }
  }
  const save = () =>
    submit(async (current) => {
      if (!optionsReady.value || !hasAuth('system:role:permission')) return
      const role = props.roleData
      const { dataScope, menuIds, customOrganizationIds } = rights.value
      if (dataScope === 'CUSTOM_ORGS' && !customOrganizationIds.length) {
        ElMessage.warning(t('pages.system.role.permissions.required'))
        return
      }
      const payload = {
        dataScope,
        menuIds,
        customOrganizationIds: dataScope === 'CUSTOM_ORGS' ? customOrganizationIds : []
      }
      if (!role) return
      await request.put({
        url: `/api/role/${role.roleId}/permissions`,
        data: payload
      })
      if (
        !current() ||
        role.roleId !== props.roleData?.roleId ||
        !hasAuth('system:role:permission')
      )
        return
      ElMessage.success(t('pages.system.role.permissions.saved'))
      saved = true
      visible.value = false
    })
</script>

<style scoped>
  .permission-page {
    width: min(100%, 760px);
    padding: 20px 24px 28px;
    margin: 0 auto;
  }

  .permission-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    width: min(100%, 760px);
    padding: 0 24px;
    margin: 0 auto;
  }

  .permission-tools {
    margin-inline-start: auto;
  }

  @media (width <= 640px) {
    .permission-actions {
      padding: 0 16px;
    }

    .permission-page {
      width: 100%;
      padding: 16px 16px 24px;
    }
  }
</style>
