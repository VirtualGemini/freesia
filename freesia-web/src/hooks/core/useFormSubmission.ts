import { onScopeDispose, ref, watch, type Ref } from 'vue'

/** One validation + save per opening. The caller owns the draft until @closed. */
export function useFormSubmission(visible: Readonly<Ref<boolean>>) {
  const pending = ref(false)
  let generation = 0
  let disposed = false
  watch(
    visible,
    (open) => {
      generation++
      // Keep the last frame stable on leave, but never inherit an earlier request.
      if (open) pending.value = false
    },
    { flush: 'sync' }
  )
  onScopeDispose(() => {
    disposed = true
  })

  async function submit(action: (current: () => boolean) => Promise<void>) {
    if (disposed || !visible.value || pending.value) return
    const opening = generation
    const current = () => !disposed && opening === generation && visible.value
    pending.value = true
    try {
      await action(current)
    } finally {
      if (current()) pending.value = false
    }
  }
  return { pending, submit }
}
