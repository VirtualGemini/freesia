<template>
  <div class="account-cell">
    <span v-if="username?.trim()" class="account-name">{{ formatFallback(username) }}</span>
    <span v-if="accountId?.trim()" class="account-id">{{ formatFallback(accountId) }}</span>
  </div>
</template>

<script setup lang="ts">
  import { formatFallback } from '../utils'

  defineProps<{
    username?: string
    accountId?: string
  }>()
</script>

<style scoped>
  .account-cell {
    display: flex;
    flex-direction: column;
    gap: 2px;
    justify-content: center;
    min-width: 0;
    min-height: 40px; /* Name, gap and account ID, including anonymous events. */
  }

  .account-name {
    line-height: 20px;
    color: var(--freesia-text-color);
    overflow-wrap: anywhere;
  }

  .account-id {
    font-size: 12px;
    line-height: 18px;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
    overflow-wrap: anywhere;
  }
</style>
