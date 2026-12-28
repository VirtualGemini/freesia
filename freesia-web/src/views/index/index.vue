<!-- 布局容器 -->
<template>
  <div class="app-layout">
    <aside id="app-sidebar">
      <FreesiaSidebarMenu />
    </aside>

    <main id="app-main">
      <div id="app-header">
        <FreesiaHeaderBar />
      </div>
      <div id="app-content">
        <FreesiaPageContent />
      </div>
      <div id="app-footer"><BrandFooter v-if="published.showFooter === 'true'" /></div>
    </main>

    <div id="app-global">
      <FreesiaGlobalComponent />
    </div>
  </div>
</template>

<script setup lang="ts">
  import { published } from '@/config/product'
  defineOptions({ name: 'AppLayout' })
</script>

<style lang="scss" scoped>
  @use './style';
</style>
