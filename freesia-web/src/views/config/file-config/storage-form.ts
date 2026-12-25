import type { FileConfig, FileConfigSaveCommand } from '@/api/file'

export const STORAGE_TYPES = {
  DB: 1,
  LOCAL: 10,
  FTP: 11,
  SFTP: 12,
  S3: 20
} as const

export type StorageType = (typeof STORAGE_TYPES)[keyof typeof STORAGE_TYPES]
export type DialogMode = 'create' | 'edit'

export interface FileConfigFormModel {
  name: string
  storage: StorageType
  remark: string
  basePath: string
  host: string
  hostKey: string
  port: number
  username: string
  password: string
  ftpMode: string
  endpoint: string
  bucket: string
  accessKey: string
  accessSecret: string
  sessionToken: string
  clearSessionToken: boolean
  region: string
  enablePathStyleAccess: boolean
}

export function createDefaultForm(storage: StorageType = STORAGE_TYPES.LOCAL): FileConfigFormModel {
  return {
    name: '',
    storage,
    remark: '',
    basePath:
      storage === STORAGE_TYPES.LOCAL
        ? 'uploads'
        : storage === STORAGE_TYPES.FTP || storage === STORAGE_TYPES.SFTP
          ? '/uploads'
          : '',
    host: '',
    hostKey: '',
    port: storage === STORAGE_TYPES.SFTP ? 22 : 21,
    username: '',
    password: '',
    ftpMode: 'Passive',
    endpoint: '',
    bucket: '',
    accessKey: '',
    accessSecret: '',
    sessionToken: '',
    clearSessionToken: false,
    region: '',
    enablePathStyleAccess: false
  }
}

export function storageForm(config: FileConfig): FileConfigFormModel {
  const formModel = createDefaultForm()

  Object.assign(formModel, {
    name: config.name || '',
    storage: (config.storage || STORAGE_TYPES.LOCAL) as StorageType,
    remark: config.remark || ''
  })

  // Only non-secret fields from the detail response may enter the form. The write-only
  // inputs were cleared above; never copy a credential or an entire legacy JSON value.
  const settings = config.config
  formModel.basePath = settings.basePath || ''
  if (config.storage === STORAGE_TYPES.FTP || config.storage === STORAGE_TYPES.SFTP) {
    formModel.host = settings.host || ''
    formModel.hostKey = settings.hostKey || ''
    formModel.port = settings.port ?? (config.storage === STORAGE_TYPES.FTP ? 21 : 22)
    formModel.ftpMode = settings.mode || 'Passive'
  } else if (config.storage === STORAGE_TYPES.S3) {
    formModel.endpoint = settings.endpoint || ''
    formModel.bucket = settings.bucket || ''
    formModel.region = settings.region || ''
    formModel.enablePathStyleAccess = settings.enablePathStyleAccess === true
  }
  return formModel
}

export function storageValidationError(formModel: FileConfigFormModel, mode: DialogMode) {
  if (formModel.storage === STORAGE_TYPES.DB) {
    return
  }

  if (formModel.storage === STORAGE_TYPES.LOCAL) {
    if (!formModel.basePath.trim()) {
      return 'pages.config.fileConfig.messages.enterBasePath'
    }
    return
  }

  if (formModel.storage === STORAGE_TYPES.FTP || formModel.storage === STORAGE_TYPES.SFTP) {
    if (!formModel.host.trim()) {
      return 'pages.config.fileConfig.messages.enterHost'
    }
    if (!formModel.port || formModel.port < 1 || formModel.port > 65535) {
      return 'pages.config.fileConfig.messages.enterValidPort'
    }
    if (formModel.storage === STORAGE_TYPES.SFTP && !formModel.hostKey.trim()) {
      return 'pages.config.fileConfig.messages.enterHostKey'
    }
    const replacing = mode === 'create' || formModel.username || formModel.password
    if (replacing && (!formModel.username.trim() || !formModel.password)) {
      return 'pages.config.fileConfig.messages.completeUsernameAndPassword'
    }
    if (!formModel.basePath.trim()) {
      return 'pages.config.fileConfig.messages.enterBasePath'
    }
    if (formModel.storage === STORAGE_TYPES.FTP && !formModel.ftpMode.trim()) {
      return 'pages.config.fileConfig.messages.selectTransferMode'
    }
    return
  }

  if (formModel.storage === STORAGE_TYPES.S3) {
    if (!formModel.endpoint.trim() || !formModel.bucket.trim()) {
      return 'pages.config.fileConfig.messages.completeEndpointAndBucket'
    }
    const replacing = mode === 'create' || formModel.accessKey || formModel.accessSecret
    if (replacing && (!formModel.accessKey.trim() || !formModel.accessSecret)) {
      return 'pages.config.fileConfig.messages.completeAccessKeyAndSecret'
    }
    return
  }

  return 'pages.config.fileConfig.messages.unavailableDetail'
}

export function storagePayload(formModel: FileConfigFormModel): FileConfigSaveCommand {
  const payload: FileConfigSaveCommand = {
    name: formModel.name.trim(),
    storage: formModel.storage,
    remark: formModel.remark.trim(),
    config: '{}'
  }

  if (formModel.storage === STORAGE_TYPES.DB) {
    return payload
  }

  if (formModel.storage === STORAGE_TYPES.LOCAL) {
    payload.config = JSON.stringify({
      basePath: formModel.basePath.trim()
    })
    return payload
  }

  if (formModel.storage === STORAGE_TYPES.FTP || formModel.storage === STORAGE_TYPES.SFTP) {
    payload.config = JSON.stringify({
      host: formModel.host.trim(),
      hostKey: formModel.storage === STORAGE_TYPES.SFTP ? formModel.hostKey.trim() : undefined,
      port: formModel.port,
      username: formModel.username.trim() || undefined,
      password: formModel.password || undefined,
      mode: formModel.storage === STORAGE_TYPES.FTP ? formModel.ftpMode : undefined,
      basePath: formModel.basePath.trim()
    })
  } else if (formModel.storage === STORAGE_TYPES.S3) {
    payload.config = JSON.stringify({
      endpoint: formModel.endpoint.trim(),
      bucket: formModel.bucket.trim(),
      accessKey: formModel.accessKey.trim() || undefined,
      accessSecret: formModel.accessSecret || undefined,
      basePath: formModel.basePath.trim(),
      sessionToken: formModel.sessionToken || undefined,
      clearSessionToken: formModel.clearSessionToken || undefined,
      region: formModel.region.trim() || undefined,
      enablePathStyleAccess: formModel.enablePathStyleAccess
    })
  }
  return payload
}
