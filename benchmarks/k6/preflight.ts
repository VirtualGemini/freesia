import { createGroup, input, login, logs, request, response, target, validate } from './api.ts'

export const options = {
  scenarios: {
    verify: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '15m' }
  }
}

// Use the same public role, permission and account commands as the management UI.
function account(owner: string, kind: 'reader' | 'writer', password: string) {
  const role = response(request('POST', '/role', owner, {
    roleName: 'Fixture ' + kind, roleCode: 'FIXTURE_' + kind.toUpperCase(), enabled: true, description: ''
  }))
  response(request('POST', '/account', owner, {
    username: 'fixture-' + kind, password, organizationId: input.organization, roleIds: [role]
  }))
  return role
}

type Permission = { authMark: string; id: string }

function grant(owner: string, role: string, options: Permission[], permission: string) {
  const menu = options.find(item => item.authMark === permission)
  if (!menu) throw new Error('Missing fixture permission')
  response(request('PUT', '/role/' + role + '/permissions', owner, {
    dataScope: 'SELF', menuIds: [menu.id], customOrganizationIds: []
  }))
}

function checkWriter(owner: string, options: Permission[], reader: string, password: string) {
  const role = account(owner, 'writer', password)
  const body = { name: 'Mixed-denied', active: 0 }
  response(request('POST', createGroup, reader, body), 403)
  response(request('POST', createGroup, login('fixture-writer', password), body), 403)
  grant(owner, role, options, 'system:mail-group:create')
  const writer = login('fixture-writer', password)
  response(request('GET', logs + 'list', writer), 403)
  response(request('GET', '/mail-group/list', writer), 403)
}

export default function () {
  if (input.name === 'loginControl') {
    login()
    console.log('preflight-ok')
    return
  }
  const owner = login('fixture-owner', input.owner)
  const options: Permission[] = response(request('GET', '/role/permission-options', owner))
  const permission = input.products ? 'system:mail-template:query' :
    input.mail ? 'system:mail-record:query' : 'system:log:api:query'
  const role = account(owner, 'reader', input.password)
  if (input.products) {
    response(request('PUT', '/settings/brand', owner, { revision: 0, fields: input.products, images: {} }))
  }
  const restricted = input.products ? '/mail-template/page' : input.mail ? '/mail-record/page' : logs + 'list'
  response(request('GET', restricted), 401, 10003)
  response(request('GET', restricted, login()), 403)
  grant(owner, role, options, permission)
  const token = login()
  response(request('GET', '/log/operation/list', token), 403)
  if (input.products) response(request('GET', '/settings/brand', token), 403)
  if (!input.products && input.mail) response(request('GET', '/mail-account/page', token), 403)
  if (input.writerPassword) checkWriter(owner, options, token, input.writerPassword)
  for (const name of Object.keys(input.cases)) {
    validate(request('GET', target(token, name), name === 'brand' ? '' : token), name)
  }
  console.log('preflight-ok')
}
