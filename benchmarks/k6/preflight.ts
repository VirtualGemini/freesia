import { input, login, logs, request, response, target, validate } from './api.ts'

export const options = {
  scenarios: {
    verify: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '15m' }
  }
}

// Use the same public role, permission and account commands as the management UI.
export default function () {
  if (input.name === 'loginControl') {
    login()
    console.log('preflight-ok')
    return
  }
  const owner = login('fixture-owner', input.owner)
  const options: { authMark: string; id: string }[] =
    response(request('GET', '/role/permission-options', owner))
  const permission = input.products ? 'system:mail-template:query' :
    input.mail ? 'system:mail-record:query' : 'system:log:api:query'
  const menu = options.find(item => item.authMark === permission)
  if (!menu) throw new Error('Missing reader permission')
  const role = response(request('POST', '/role', owner, {
    roleName: 'Fixture reader', roleCode: 'FIXTURE_READER', enabled: true, description: ''
  }))
  response(request('POST', '/account', owner, {
    username: 'fixture-reader', password: input.password,
    organizationId: input.organization, roleIds: [role]
  }))

  if (input.products) {
    response(request('PUT', '/settings/brand', owner, { revision: 0, fields: input.products, images: {} }))
  }
  const restricted = input.products ? '/mail-template/page' : input.mail ? '/mail-record/page' : logs + 'list'
  response(request('GET', restricted), 401, 10003)
  response(request('GET', restricted, login()), 403)
  response(request('PUT', '/role/' + role + '/permissions', owner, {
    dataScope: 'SELF', menuIds: [menu.id], customOrganizationIds: []
  }))
  const token = login()
  response(request('GET', '/log/operation/list', token), 403)
  if (input.products) response(request('GET', '/settings/brand', token), 403)
  if (!input.products && input.mail) response(request('GET', '/mail-account/page', token), 403)
  for (const name of Object.keys(input.cases)) {
    validate(request('GET', target(token, name), name === 'brand' ? '' : token), name)
  }
  console.log('preflight-ok')
}
