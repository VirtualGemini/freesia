import { computed, onBeforeUnmount } from 'vue'
import { useAccountStore } from '@/store/modules/user'
import { browserSessionId, isSessionLoggingOut } from '@/utils/http/browser-session'
import { tabDrafts } from './drafts'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { logger } from '@/utils/sys/logger'
import { TemplateInputError, problemKey } from './template-content'

// Never log authored content, browser exception text or storage keys.
export function editorIssue(error: unknown) {
  if (!(error instanceof TemplateInputError)) {
    logger.error(
      'mailEditorFailed',
      error instanceof TypeError
        ? 'TypeError'
        : error instanceof RangeError
          ? 'RangeError'
          : 'Error'
    )
  } else if (error.category === 'draft') logger.error('mailDraftFailed', 'read')
  return problemKey(error)
}

export function useMailOwner() {
  const account = useAccountStore()
  let session = ''
  return computed(() => {
    const current = browserSessionId.value
    if (current) session = current
    else if (!isSessionLoggingOut.value) session = ''
    return { account: account.activeUserId, session: account.activeUserId ? session : '' }
  })
}

export function useTabDrafts() {
  const owner = useMailOwner()
  const { t } = useI18n()
  // A storage failure must not turn a confirmed server save into an error or
  // trigger a toast on every keystroke. Accessing sessionStorage itself can throw.
  const failed = new Set<string>()
  function persist(operation: 'write' | 'remove', run: () => void) {
    try {
      run()
      failed.delete(operation)
    } catch (error) {
      if (!failed.has(operation)) {
        logger.error('mailDraftFailed', operation, error instanceof DOMException ? error.code : 0)
        if (!failed.size) ElMessage.error(t('pages.config.mailTemplate.validation.draft'))
        failed.add(operation)
      }
    }
  }
  const store = tabDrafts(
    {
      getItem: (key) => window.sessionStorage.getItem(key),
      setItem: (key, value) => persist('write', () => window.sessionStorage.setItem(key, value)),
      removeItem: (key) => persist('remove', () => window.sessionStorage.removeItem(key))
    },
    () => ({ ...owner.value })
  )
  onBeforeUnmount(store.close)
  return store
}
