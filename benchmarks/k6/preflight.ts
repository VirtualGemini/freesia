import { input, login, logs, request, response, target, validate } from './api.ts'

export const options = {
  scenarios: {
    verify: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '15m' }
  }
}

// Use the same public role, permission and account commands as the management UI.
export default function () {
  const owner = login('fixture-owner', input.owner)
  const options: { authMark: string; id: string }[] =
    response(request('GET', '/role/permission-options', owner))
  const menu = options.find(item => item.authMark === 'system:log:api:query')
  if (!menu) throw new Error('Missing API log permission')
  const role = response(request('POST', '/role', owner, {
    roleName: 'Fixture reader', roleCode: 'FIXTURE_READER', enabled: true, description: ''
  }))
  response(request('POST', '/account', owner, {
    username: 'fixture-reader', password: input.password,
    organizationId: input.organization, roleIds: [role]
  }))

  // Deny the same endpoint before granting access. No other log kind is granted.
  response(request('GET', logs + 'list'), 401, 10003)
  response(request('GET', logs + 'list', login()), 403)
  response(request('PUT', '/role/' + role + '/permissions', owner, {
    dataScope: 'SELF', menuIds: [menu.id], customOrganizationIds: []
  }))
  const token = login()
  response(request('GET', '/log/operation/list', token), 403)
  for (const name of Object.keys(input.cases)) {
    validate(request('GET', target(token, name), token), name)
  }
  console.log('preflight-ok')
}
