import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { readAvatar } from '@/api/profile'
import { browserSessionId } from '@/utils/http/browser-session'
import { mittBus } from '@/utils/sys'

/** Fetch with the current session. Never persist image bytes or put a token in an img URL. */
export function useAvatarImage(path: () => string | null | undefined) {
  const url = ref<string>()
  let request: AbortController | undefined
  function release() {
    request?.abort()
    if (url.value) URL.revokeObjectURL(url.value)
    url.value = undefined
  }
  const deleted = (id: string) => {
    if (path()?.endsWith(`/${id}`)) release()
  }
  mittBus.on('fileDeleted', deleted)
  onBeforeUnmount(() => {
    release()
    mittBus.off('fileDeleted', deleted)
  })
  watch(
    [path, browserSessionId],
    async ([source, session]) => {
      release()
      if (!source || !session) return
      const controller = new AbortController()
      request = controller
      try {
        const blob = await readAvatar(source, controller.signal)
        if (!controller.signal.aborted && blob.type === 'image/png')
          url.value = URL.createObjectURL(blob)
      } catch {
        // Missing, deleted or no longer authorized: the component displays local initials.
      }
    },
    { immediate: true, flush: 'sync' }
  )
  return url
}

export function useAccountAvatar(account: () => Partial<Api.Auth.AccountInfo> | undefined) {
  const userAvatar = useAvatarImage(() => account()?.avatar)
  const avatarInitial = computed(() => {
    const info = account()
    return Array.from((info?.nickname || info?.userName || '').trim())[0] || '?'
  })
  return { userAvatar, avatarInitial }
}
