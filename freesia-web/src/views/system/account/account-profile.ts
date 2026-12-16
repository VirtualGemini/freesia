import { editableProfile, profileChanges, type ProfileDraft } from '../profile-fields'

type Card = Api.SystemManage.AccountDetailCard

/** Use the request field names in the draft. The detail card labels contact channels separately. */
export function profileDraft(profile?: Card['profile']) {
  if (!profile) return editableProfile()
  return editableProfile({ ...profile, email: profile.displayEmail, phone: profile.displayMobile })
}

/** Avoid overwriting another editor's changes when saving an unrelated tab. */
export function accountPatch(
  detail: Card,
  profile: ProfileDraft,
  account: { username: string; remark: string }
): Api.SystemManage.AccountProfileUpdateCommand {
  const patch: Api.SystemManage.AccountProfileUpdateCommand = profileChanges(
    profileDraft(detail.profile),
    profile
  )
  if (account.username.trim() !== detail.account.username) patch.username = account.username.trim()
  if (account.remark !== (detail.account.remark ?? '')) patch.remark = account.remark || null
  return patch
}

/** Save the confirmed baseline even if a later, separately authorized command fails. */
export function applyAccountPatch(
  detail: Card,
  patch: Api.SystemManage.AccountProfileUpdateCommand
) {
  const { username, remark, email, phone, ...fields } = patch
  if (username !== undefined) detail.header.username = detail.account.username = username
  if (remark !== undefined) detail.header.remark = detail.account.remark = remark
  if (email !== undefined) detail.profile.displayEmail = email
  if (phone !== undefined) detail.profile.displayMobile = phone
  Object.assign(detail.profile, fields)
  for (const snapshot of [detail.header, detail.account]) {
    snapshot.nickname = detail.profile.nickname
    snapshot.realName = detail.profile.realName
  }
}
