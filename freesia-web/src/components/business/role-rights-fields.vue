<template>
  <ElTabs v-model="tab" class="edit-tabs" :class="{ 'tabs-no-anim': !ready }">
    <ElTabPane name="menu" :label="t('pages.system.role.permissions.use')">
      <WindowedRights
        v-if="permissions.length > 160"
        ref="largeMenu"
        v-model="value.menuIds"
        :data="permissionTree"
      />
      <ElTree
        v-else
        v-spring="'.el-tree-node__content'"
        ref="menuTree"
        class="role-rights-tree"
        :data="permissionTree"
        node-key="id"
        :props="menuProps"
        :indent="0"
        show-checkbox
        @check="readPermissions"
      />
    </ElTabPane>
    <ElTabPane name="data" :label="t('pages.system.role.permissions.data')">
      <ElSelect v-model="value.dataScope" :aria-label="t('pages.system.role.permissions.data')">
        <ElOption
          v-for="scope in scopes"
          :key="scope"
          :value="scope"
          :label="t(`pages.system.role.permissions.scopes.${scope}`)"
        />
      </ElSelect>
      <ElCollapseTransition>
        <div v-if="value.dataScope === 'CUSTOM_ORGS'" class="pt-4">
          <WindowedRights
            v-if="largeOrganizations"
            v-model="value.customOrganizationIds"
            :data="organizations"
            default-expand-all
          />
          <ElTree
            v-else
            v-spring="'.el-tree-node__content'"
            ref="organizationTree"
            :data="organizations"
            node-key="id"
            :props="{ label: 'name' }"
            show-checkbox
            default-expand-all
            @check="readOrganizations"
          />
        </div>
      </ElCollapseTransition>
    </ElTabPane>
  </ElTabs>
</template>

<script setup lang="ts">
  import WindowedRights from './windowed-rights.vue'
  import { indexRights } from './rights-tree'
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import { formatMenuTitle } from '@/utils/router'
  import { useI18n } from 'vue-i18n'
  import type { TreeInstance, TreeOptionProps } from 'element-plus'
  import type { Organization } from '@/api/organization'

  export interface RoleRights {
    dataScope: string
    customOrganizationIds: string[]
    menuIds: string[]
  }
  export interface PermissionNode {
    id: string
    parentId: string | null
    title: string
    titleI18n?: Record<string, string>
    menuType: 'menu' | 'button'
    children?: PermissionNode[]
  }
  const value = defineModel<RoleRights>({ required: true })
  const props = defineProps<{
    ready: boolean
    permissions: PermissionNode[]
    organizations: Organization[]
  }>()
  const { t } = useI18n()
  const scopes = ['SELF', 'SUB_ORG', 'ORG', 'ORG_AND_SUB', 'CUSTOM_ORGS', 'ALL']
  const tab = ref('menu')
  const largeMenu = ref<InstanceType<typeof WindowedRights>>()
  const largeOrganizations = computed(() => indexRights(props.organizations).nodes.length > 160)
  const menuTree = ref<TreeInstance>()
  const organizationTree = ref<TreeInstance>()
  const menuProps: TreeOptionProps = {
    label: (node) => formatMenuTitle(node.title, node.titleI18n ?? {}),
    class: (node) => ({ 'permission-action': node.menuType === 'button' })
  }
  const permissionTree = computed(() => {
    const nodes = new Map(
      props.permissions.map((node) => [node.id, { ...node, children: [] as PermissionNode[] }])
    )
    const roots: PermissionNode[] = []
    for (const node of nodes.values()) {
      const parent = node.parentId ? nodes.get(node.parentId) : undefined
      if (parent) parent.children.push(node)
      else roots.push(node)
    }
    return roots
  })

  // 回显只还原已授权的节点，不能因父节点已勾选而自动授予后来新增的子节点。
  function restoreSelection(tree: TreeInstance | undefined, ids: string[]) {
    if (!tree) return
    const selected = new Set(ids)
    function restore(node: ReturnType<TreeInstance['getNode']>) {
      node.childNodes.forEach(restore)
      node.checked = selected.has(node.data.id)
      node.indeterminate =
        !node.checked && node.childNodes.some((child) => child.checked || child.indeterminate)
    }
    tree.root.childNodes.forEach(restore)
  }
  watch([menuTree, permissionTree], () => restoreSelection(menuTree.value, value.value.menuIds), {
    flush: 'post'
  })
  watch(
    [organizationTree, () => props.organizations],
    () => restoreSelection(organizationTree.value, value.value.customOrganizationIds),
    { flush: 'post' }
  )

  function readPermissions() {
    const tree = menuTree.value
    if (!tree) return
    // Preserve bindings to temporarily disabled nodes omitted by the options endpoint.
    const hidden = value.value.menuIds.filter((id) => !tree.getNode(id))
    value.value.menuIds = [...hidden, ...tree.getCheckedKeys().map(String)]
  }
  function readOrganizations() {
    if (organizationTree.value) {
      value.value.customOrganizationIds = organizationTree.value.getCheckedKeys().map(String)
    }
  }
  const branches = computed(() =>
    Object.values(menuTree.value?.store.nodesMap ?? {}).filter((node) => !node.isLeaf)
  )
  const expanded = computed(
    () =>
      largeMenu.value?.allOpen ??
      (branches.value.length > 0 && branches.value.every((node) => node.expanded))
  )
  const selectedAll = computed(() => {
    const selected = new Set(value.value.menuIds)
    return props.permissions.length > 0 && props.permissions.every((node) => selected.has(node.id))
  })
  function toggleExpansion() {
    if (largeMenu.value) return largeMenu.value.toggleExpansion()
    const open = !expanded.value
    for (const node of branches.value) node.expanded = open
  }
  function toggleSelection() {
    if (largeMenu.value) {
      const known = new Set(props.permissions.map((node) => node.id))
      const hidden = value.value.menuIds.filter((id) => !known.has(id))
      value.value.menuIds = selectedAll.value ? hidden : [...hidden, ...known]
      return
    }
    menuTree.value?.setCheckedKeys(
      selectedAll.value ? [] : permissionTree.value.map((node) => node.id)
    )
    readPermissions()
  }
  defineExpose({ tab, expanded, selectedAll, toggleExpansion, toggleSelection })
</script>

<style scoped>
  .edit-tabs :deep(.el-tabs__header) {
    margin-bottom: 16px;
  }

  .tabs-no-anim :deep(.el-tabs__item) {
    transition: none !important;
  }

  .edit-tabs :deep(.el-tree[data-spring]) {
    --spring-background: var(--freesia-hover-color);
    --spring-radius: 4px;
  }

  .role-rights-tree,
  .role-rights-tree :deep(.el-tree-node > .el-tree-node__children) {
    display: flex;
    flex-wrap: wrap;
    column-gap: 20px;
  }

  .role-rights-tree :deep(.el-tree-node__children) {
    margin-inline-start: 18px;
  }

  .role-rights-tree :deep(.el-tree-node:not(.permission-action)) {
    flex: 0 0 100%;
    min-width: 0;
  }

  .role-rights-tree :deep(.el-tree-node__children:has(> .permission-action)) {
    padding-inline: 24px 8px;
  }

  .role-rights-tree :deep(.permission-action) {
    max-width: 100%;
  }

  .role-rights-tree :deep(.permission-action .el-tree-node__expand-icon) {
    display: none;
  }

  .role-rights-tree :deep(.permission-action .el-tree-node__content) {
    height: auto;
    min-height: var(--el-tree-node-content-height);

    /* 抵消树节点的行内缩进，只扩展命中背景，不移动复选框和文字。 */
    padding-inline: 8px !important;
    margin-inline: -8px;
  }

  .role-rights-tree :deep(.permission-action .el-tree-node__label) {
    overflow-wrap: anywhere;
    white-space: normal;
  }

  /* 父子同时展开时由父层承载动画，避免父层按尚未展开的子树测量高度。 */
  .edit-tabs :deep(.el-collapse-transition-enter-active .el-tree-node__children) {
    max-height: none !important;
    transition: none !important;
  }
</style>
