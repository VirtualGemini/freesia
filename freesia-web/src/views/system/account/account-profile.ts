type Card = Api.SystemManage.AccountDetailCard

/** Use the request field names in the draft. The detail card labels contact channels separately. */
export function profileDraft(profile?: Card['profile']) {
  return {
    nickname: profile?.nickname ?? '',
    realName: profile?.realName ?? '',
    gender: profile?.gender ?? null,
    email: profile?.displayEmail ?? '',
    phone: profile?.displayMobile ?? '',
    position: profile?.position ?? '',
    company: profile?.company ?? '',
    address: profile?.address ?? '',
    signature: profile?.signature ?? '',
    introduction: profile?.introduction ?? '',
    tags: [...(profile?.tags ?? [])]
  }
}

/** Avoid overwriting another editor's changes when saving an unrelated tab. */
export function accountPatch(
  detail: Card,
  profile: ReturnType<typeof profileDraft>,
  account: { username: string; remark: string }
): Api.SystemManage.AccountProfileUpdateCommand {
  const patch: Api.SystemManage.AccountProfileUpdateCommand = {}
  const before = profileDraft(detail.profile)
  if (account.username.trim() !== detail.account.username) patch.username = account.username.trim()
  if (account.remark !== (detail.account.remark ?? '')) patch.remark = account.remark || null
  if (profile.gender !== before.gender) patch.gender = profile.gender ?? null
  const tags = [...new Set(profile.tags.map((tag) => tag.trim()).filter(Boolean))]
  if (JSON.stringify(tags) !== JSON.stringify(before.tags)) patch.tags = tags
  for (const field of Object.keys(before) as (keyof Api.Profile.Fields)[]) {
    if (field === 'tags' || field === 'gender' || profile[field] === before[field]) continue
    const value = profile[field].trim()
    if (value !== before[field]) patch[field] = value || null
  }
  return patch
}

/** Save the confirmed baseline even if a later, separately authorized command fails. */
export function applyAccountPatch(
  detail: Card,
  patch: Api.SystemManage.AccountProfileUpdateCommand
) {
  const { username, remark, email, phone, ...fields } = patch
  if (username !== undefined) detail.header.username = detail.account.username = username
  if (remark !== undefined) detail.header.remark = detail.account.remark = remark ?? ''
  if (email !== undefined) detail.profile.displayEmail = email
  if (phone !== undefined) detail.profile.displayMobile = phone
  Object.assign(detail.profile, fields)
  detail.header.nickname = detail.profile.nickname ?? undefined
  detail.header.realName = detail.profile.realName ?? undefined
}
