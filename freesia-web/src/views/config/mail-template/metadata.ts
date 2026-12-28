import {
  previewMailTemplate,
  type MailTemplate,
  type MailTemplateExample,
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
  language: MailTemplateExample['language']
  subject: string
  document: string
}
export async function prepareExample(input: MailTemplateExample): Promise<DisplayExample> {
  validateTemplate(input)
  const example = await previewMailTemplate(input)
  return {
    language: input.language,
    subject: example.subject,
    document: previewDocument(example.html)
  }
}

export type EditorTemplate = MailTemplateExample &
  Pick<MailTemplate, 'id' | 'name' | 'templateType' | 'layerNames'>
