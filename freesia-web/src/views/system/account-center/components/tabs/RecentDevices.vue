<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
  import { useEventListener, useNow } from '@vueuse/core'
  import { ElMessage } from 'element-plus'
  import { useI18n } from 'vue-i18n'
  import { fetchRecentDevices, signOutAllDevices, signOutDevice } from '@/api/security'
  import { useAccountStore } from '@/store/modules/user'
  import { captureSession, isSameSession } from '@/utils/http/browser-session'
  import { formatDisplayTime } from '@/utils/time'
  import { confirmAction } from '@/utils/ui/confirm'

  type Device = Api.SecurityV2.Device
  const account = useAccountStore()
  const { t, locale } = useI18n()
  const key = 'pages.system.accountCenter.security.devices.'
  const devices = shallowRef<Device[]>()
  const busy = ref(false)
  const loading = ref(false)
  const expanded = ref(false)
  const now = useNow({ interval: 30000 })
  const relative = computed(() => new Intl.RelativeTimeFormat(locale.value))
  const icons: Record<string, string> = {
    macOS: 'ri:apple-fill',
    iOS: 'ri:apple-fill',
    Android: 'ri:android-fill',
    Windows: 'ri:windows-fill'
  }
  const browsers: Record<string, string> = {
    Chrome: 'Google Chrome',
    Edge: 'Microsoft Edge',
    Firefox: 'Mozilla Firefox',
    Safari: 'Safari',
    IE: 'Internet Explorer'
  }

  function lastUsed(value: string | null) {
    if (!value) return ''
    const seconds = (now.value.getTime() - Date.parse(value)) / 1000
    if (!Number.isFinite(seconds)) return ''
    if (seconds < 60) return t(key + 'justNow')
    if (seconds < 3600) return relative.value.format(-Math.floor(seconds / 60), 'minute')
    if (seconds < 86400) return relative.value.format(-Math.floor(seconds / 3600), 'hour')
    if (seconds < 604800) return relative.value.format(-Math.floor(seconds / 86400), 'day')
    return formatDisplayTime(value, { dateStyle: 'medium' })
  }

  const limit = 5
  const rows = computed(() =>
    (devices.value || []).map((device) => {
      const { os, deviceType, browser } = device
      const system =
        os === 'macOS' ? 'Mac' : os === 'iOS' ? (deviceType === 'Tablet' ? 'iPad' : 'iPhone') : os
      const location = [device.cityName, device.provinceName, device.countryName]
        .filter(Boolean)
        .join(locale.value === 'zh' ? '，' : ', ')
      return {
        ...device,
        icon:
          icons[os || ''] ||
          (deviceType === 'Mobile'
            ? 'ri:smartphone-line'
            : deviceType === 'Tablet'
              ? 'ri:tablet-line'
              : 'ri:computer-line'),
        label: system && system !== 'Unknown' ? system : t(key + 'unknownDevice'),
        client: browsers[browser || ''] || t(key + 'unknownBrowser'),
        location: location || t(key + 'unknownLocation'),
        time: device.current ? t(key + 'current') : lastUsed(device.lastUsedAt)
      }
    })
  )
  const groups = computed(() => [rows.value.slice(0, limit), rows.value.slice(limit)])
  let generation = 0
  let disposed = false
  async function load() {
    const session = captureSession()
    if (!session || disposed) return
    const request = ++generation
    loading.value = true
    try {
      const result = await fetchRecentDevices()
      if (request !== generation || !isSameSession(session)) return
      if (
        !Array.isArray(result) ||
        !result.every(
          (item) =>
            item &&
            typeof item.sessionId === 'string' &&
            typeof item.active === 'boolean' &&
            item.current === (item.sessionId === session.sessionId)
        )
      ) {
        throw new Error('Invalid device list')
      }
      devices.value = result
    } catch {
      if (request === generation) devices.value = undefined
    } finally {
      if (request === generation) loading.value = false
    }
  }
  watch(locale, load, { immediate: true })
  useEventListener(window, 'focus', () => {
    if (!busy.value && !loading.value) void load()
  })
  onBeforeUnmount(() => {
    disposed = true
    generation++
  })

  async function signOut(device?: (typeof rows.value)[number]) {
    const session = captureSession()
    if (busy.value || !session || (device && !device.active)) return
    const title = t(key + (device ? 'signOut' : 'all'))
    const message = !device
      ? t(key + 'confirmAll')
      : device.current
        ? t(key + 'confirmCurrent')
        : t(key + 'confirmOne', {
            device: `${device.label} – ${device.location}`,
            browser: device.client
          })
    busy.value = true
    try {
      const confirmed = await confirmAction(message, title, {
        confirmButtonText: t('common.confirmAction'),
        cancelButtonText: t('common.cancel')
      }).then(
        () => true,
        () => false
      )
      if (!confirmed || disposed || !isSameSession(session)) return
      if (device?.current) {
        await account.logOut()
        return
      }
      if (!device) {
        await signOutAllDevices()
        if (isSameSession(session)) await account.logOut({ remote: false })
        return
      }
      await signOutDevice(device.sessionId)
      if (!isSameSession(session)) return
      ElMessage.success(t(key + 'success'))
      await load()
    } catch {
      // The HTTP layer reports the failure. Re-read rather than guessing the outcome.
      if (isSameSession(session)) await load()
    } finally {
      busy.value = false
    }
  }
</script>

<template>
  <section class="recent-devices" aria-labelledby="recent-devices-heading">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div>
        <h2 id="recent-devices-heading" class="text-base font-medium leading-6">{{
          t(key + 'title')
        }}</h2>
        <p class="mt-1 text-[13px] leading-5 text-g-600">{{ t(key + 'desc') }}</p>
      </div>
      <ElButton :disabled="busy" @click="signOut()">{{ t(key + 'all') }}</ElButton>
    </div>
    <div v-if="!devices && loading" v-loading="true" class="min-h-24" aria-busy="true" />
    <div v-else-if="!devices" class="mt-4 flex items-center gap-2 text-sm text-g-600">
      {{ t(key + 'failed') }}
      <ElButton link type="primary" @click="load">{{ t(key + 'retry') }}</ElButton>
    </div>
    <p v-else-if="!rows.length" class="mt-4 text-sm text-g-600">{{ t(key + 'empty') }}</p>
    <div v-else class="mt-4 freesia-data-enter">
      <ElCollapseTransition v-for="(group, index) in groups" :key="index">
        <ul v-show="index === 0 || expanded">
          <li v-for="row in group" :key="row.sessionId" class="device-row">
            <FreesiaSvgIcon
              :icon="row.icon"
              class="shrink-0 text-[30px] text-g-500"
              aria-hidden="true"
            />
            <div class="min-w-0 flex-1 break-words">
              <div class="text-sm leading-6">
                <span class="font-medium">{{ row.label }}</span> – {{ row.location }}
              </div>
              <div
                class="device-meta text-xs leading-5 text-g-600"
                :title="
                  row.signedInAt
                    ? t(key + 'signedIn', { time: formatDisplayTime(row.signedInAt) })
                    : undefined
                "
              >
                <span>{{ row.client }}</span>
                <span v-if="row.time" :class="{ 'text-success': row.current }">{{ row.time }}</span>
                <span v-if="!row.active">{{ t(key + 'ended') }}</span>
              </div>
            </div>
            <button
              v-if="row.active"
              type="button"
              class="inline-flex flex-cc size-8 shrink-0 cursor-pointer rounded-full text-base text-g-600 hover:bg-hover-color hover:text-theme disabled:cursor-not-allowed dark:text-g-800"
              :title="t(key + 'signOut')"
              :disabled="busy"
              :aria-label="`${t(key + 'signOut')} · ${row.label} · ${row.location} · ${row.client} · ${row.time}`"
              @click="signOut(row)"
            >
              <FreesiaSvgIcon icon="ri:logout-circle-r-line" aria-hidden="true" />
            </button>
          </li>
        </ul>
      </ElCollapseTransition>
      <ElButton
        v-if="rows.length > limit"
        class="mt-2"
        link
        type="primary"
        :aria-expanded="expanded"
        @click="expanded = !expanded"
      >
        {{ t(key + (expanded ? 'less' : 'more')) }}
        <FreesiaSvgIcon :icon="expanded ? 'ri:arrow-up-s-line' : 'ri:arrow-down-s-line'" />
      </ElButton>
    </div>
  </section>
</template>

<style scoped>
  .device-row {
    display: flex;
    gap: 14px;
    align-items: center;
    padding: 14px 0;
    border-top: 1px solid var(--freesia-gray-200);
  }

  .device-meta {
    display: flex;
    flex-wrap: wrap;
    column-gap: 8px;
    align-items: center;
  }

  .device-meta span + span {
    display: inline-flex;
    gap: 8px;
    align-items: center;
  }

  .device-meta span + span::before {
    width: 1px;
    height: 12px;
    content: '';
    background: var(--freesia-gray-400);
  }
</style>
