import { ElMessageBox, type ElMessageBoxOptions } from 'element-plus'

/** Keep explicit cancel/close actions and any per-operation beforeClose guard. */
export function confirmAction(
  message: ElMessageBoxOptions['message'],
  title: string,
  options: ElMessageBoxOptions
) {
  return ElMessageBox.confirm(message, title, {
    ...options,
    closeOnClickModal: false,
    closeOnPressEscape: false
  })
}
