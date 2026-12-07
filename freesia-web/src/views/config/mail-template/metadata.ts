import {
  previewMailTemplate,
  type MailTemplateExample,
  type MailTemplate,
  type MailTemplateMetadata
} from '@/api/mailTemplate'
import { previewDocument, validateTemplate } from './template-content'

export function createEmptyMailTemplateMetadata(): MailTemplateMetadata {
  return {
    sendTypes: [],
    templateTypes: [],
    variables: [],
    languages: [],
    previewSample: {
      username: '',
      code: '',
      appName: '',
      validityMinutes: 0
    }
  }
}

export interface DisplayExample {
  subject: string
  document: string
}
export async function prepareExample(input: MailTemplateExample): Promise<DisplayExample> {
  validateTemplate(input)
  const example = await previewMailTemplate(input)
  return { subject: example.subject, document: previewDocument(example.html) }
}

/** A not-yet-saved copy has a source, but no database identity of its own. */
export type EditorTemplate = Pick<
  MailTemplate,
  'name' | 'sendType' | 'language' | 'templateType' | 'subject' | 'remark' | 'enabled' | 'sort'
> & { id: string | null; content: string }
