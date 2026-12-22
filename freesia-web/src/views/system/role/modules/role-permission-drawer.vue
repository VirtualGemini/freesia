<template>
  <ElDrawer
    v-model="visible"
    :title="t('pages.system.role.actions.permission')"
    :size="drawerSize"
    append-to-body
    modal-class="account-drawer-modal"
    class="role-permission-drawer"
    :close-on-click-modal="!saving"
    :close-on-press-escape="!saving"
    :before-close="beforeClose"
    destroy-on-close
    @opened="tabTransitionReady = true"
    @closed="handleClosed"
  >
    <ElScrollbar>
      <ElForm class="permission-page" label-position="top" :disabled="saving">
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
          :disabled="saving || !optionsReady"
          :aria-busy="saving"
          @click="save"
        >
          {{ t('table.form.submit') }}
        </ElButton>
        <div v-if="fields?.tab === 'menu'" class="permission-tools">
          <ElButton :disabled="saving" @click="fields.toggleSelection()">
            {{
              t(`pages.system.role.permissions.${fields.selectedAll ? 'clearAll' : 'selectAll'}`)
            }}
          </ElButton>
          <ElButton :disabled="saving" @click="fields.toggleExpansion()">
            {{ t(`pages.system.role.permissions.${fields.expanded ? 'collapse' : 'expand'}`) }}
          </ElButton>
        </div>
      </div>
    </template>
  </ElDrawer>
</template>
<script setup lang="ts">
  import { useWindowSize } from '@vueuse/core'
  import { ElMessageBox } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import request from '@/utils/http'
  import { getOrganizationOptions, type Organization } from '@/api/organization'
  import { useAccountStore } from '@/store/modules/user'
  import { useAuth } from '@/hooks/core/useAuth'
  import RoleRightsFields, {
    type PermissionNode,
    type RoleRights
  } from '@/components/business/role-rights-fields.vue'
  const props = defineProps<{
    modelValue: boolean
    roleData?: Api.SystemManage.RoleListItem
    draft?: RoleRights
  }>()
  const emit = defineEmits<{
    (event: 'update:modelValue', value: boolean): void
    (event: 'success'): void
    (event: 'apply', value: RoleRights): void
  }>()
  const { t } = useI18n()
  const account = useAccountStore()
  const { hasAuth } = useAuth()
  const { width } = useWindowSize()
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
  let optionsPermission = ''
  let optionsGeneration = 0
  let optionsFlight: Promise<boolean> | undefined
  const visible = computed({
    get: () => props.modelValue,
    set: (value) => emit('update:modelValue', value)
  })
  const saving = ref(false)
  let saved = false
  const rights = ref<RoleRights>({ dataScope: 'SELF', customOrganizationIds: [], menuIds: [] })
  let initial = ''
  function snapshot() {
    const { dataScope, customOrganizationIds, menuIds } = rights.value
    return JSON.stringify([dataScope, [...customOrganizationIds].sort(), [...menuIds].sort()])
  }
  watch(visible, (open) => {
    const source = props.draft ?? props.roleData
    if (!open || !source) return
    rights.value = {
      dataScope: source.dataScope,
      customOrganizationIds: [...source.customOrganizationIds],
      menuIds: [...source.menuIds]
    }
    initial = snapshot()
  })
  async function beforeClose(done: () => void) {
    if (saving.value) return
    if (initial !== snapshot()) {
      const discard = await ElMessageBox.confirm(
        t('pages.system.role.permissions.discard'),
        t('common.tips'),
        {
          type: 'warning',
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel')
        }
      ).then(
        () => true,
        () => false
      )
      if (!discard) return
    }
    done()
  }
  watch(
    [() => account.info.accountId, () => account.info.buttons?.join(), () => account.language],
    () => {
      visible.value = false
      optionsGeneration++
      optionsReady.value = false
      optionsFlight = undefined
      permissions.value = []
      organizations.value = []
    }
  )
  async function prepare(force = false, permission = 'system:role:permission') {
    if (!hasAuth(permission)) return false
    if (permission !== optionsPermission) {
      optionsPermission = permission
      optionsGeneration++
      optionsFlight = undefined
      optionsReady.value = false
    }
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
    tabTransitionReady.value = false
    if (saved) {
      saved = false
      emit('success')
    }
  }
  async function save() {
    if (saving.value || !optionsReady.value) return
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
    if (props.draft) {
      emit('apply', payload)
      visible.value = false
      return
    }
    if (!role) return
    saving.value = true
    try {
      await request.put({
        url: `/api/role/${role.roleId}/permissions`,
        data: {
          roleName: role.roleName,
          roleCode: role.roleCode,
          description: role.description,
          enabled: role.enabled,
          ...payload
        }
      })
      ElMessage.success(t('pages.system.role.permissions.saved'))
      saved = true
      visible.value = false
    } finally {
      saving.value = false
    }
  }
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
    display: flex;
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
