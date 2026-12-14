import { fetchFileDownload } from '@/api/file'
import { captureSession, isSameSession } from '@/utils/http/browser-session'

export function triggerAnchorDownload(url: string, fileName: string) {
  const a = document.createElement('a')
  a.href = url
  a.download = fileName
  a.rel = 'noopener noreferrer'
  a.referrerPolicy = 'no-referrer'
  document.body.appendChild(a)
  a.click()
  a.remove()
}

export function downloadFile(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob)
  try {
    triggerAnchorDownload(url, name)
  } finally {
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
}

// The original file name comes from the download response, not from an extra list/detail read.
function attachmentName(disposition: string) {
  const encoded = /;\s*filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1]
  if (!encoded) return
  try {
    const name = decodeURIComponent(encoded)
    if (!/[\\/\p{Cc}]/u.test(name) && name !== '.' && name !== '..') return name
  } catch {
    // A malformed filename must not prevent saving the authorized file.
  }
}

export async function downloadLinkedFile(id: unknown) {
  if (typeof id !== 'string' || !/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id)) return
  const session = captureSession()
  if (!session || window.self !== window.top) return
  const result = await fetchFileDownload(id).catch(() => undefined)
  if (result && isSameSession(session)) {
    downloadFile(result.blob, attachmentName(result.disposition) || id)
  }
}
