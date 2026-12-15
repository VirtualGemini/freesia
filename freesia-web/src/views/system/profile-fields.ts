/** Only these fields can appear in profile writes, even if the source is a full account. */
export function editableProfile(profile?: Api.Profile.Fields) {
  return {
    nickname: profile?.nickname ?? '',
    realName: profile?.realName ?? '',
    gender: profile?.gender ?? null,
    email: profile?.email ?? '',
    phone: profile?.phone ?? '',
    position: profile?.position ?? '',
    company: profile?.company ?? '',
    address: profile?.address ?? '',
    signature: profile?.signature ?? '',
    introduction: profile?.introduction ?? '',
    tags: [...(profile?.tags ?? [])]
  }
}

export type ProfileDraft = ReturnType<typeof editableProfile>

/** Compare the stored values before trimming so untouched text and tags never become writes. */
export function profileChanges(before: ProfileDraft, draft: ProfileDraft): Api.Profile.Update {
  const patch: Api.Profile.Update = {}
  if (draft.gender !== before.gender) patch.gender = draft.gender ?? null
  if (JSON.stringify(draft.tags) !== JSON.stringify(before.tags)) {
    const tags = [...new Set(draft.tags.map((tag) => tag.trim()).filter(Boolean))]
    if (JSON.stringify(tags) !== JSON.stringify(before.tags)) patch.tags = tags
  }
  for (const field of Object.keys(before) as (keyof Api.Profile.Fields)[]) {
    if (field === 'tags' || field === 'gender' || draft[field] === before[field]) continue
    const value = draft[field].trim()
    if (value !== before[field]) patch[field] = value || null
  }
  return patch
}

export function profileLengthRule(
  max: number,
  t: (key: string, params: { max: number }) => string
) {
  return {
    max,
    transform: (value: unknown) => (typeof value === 'string' ? value.trim() : value),
    message: t('pages.system.accountCenter.basicSettings.validation.fieldLength', { max }),
    trigger: 'blur'
  }
}
