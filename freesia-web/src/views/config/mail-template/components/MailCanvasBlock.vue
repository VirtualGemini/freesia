<template>
  <!-- heading -->
  <component
    :is="EmailHeading"
    v-if="block.type === 'heading'"
    :as="(block.props.level as 'h1' | 'h2' | 'h3') || 'h2'"
    :style="headingStyle(block)"
    >{{ substituteVars(block.props.content) }}</component
  >

  <!-- text -->
  <component :is="EmailText" v-else-if="block.type === 'text'" :style="textStyle(block)">{{
    substituteVars(block.props.content)
  }}</component>

  <!-- button -->
  <div v-else-if="block.type === 'button'" :style="alignWrapStyle(block)">
    <component :is="EmailButton" :style="buttonStyle(block)">{{
      substituteVars(block.props.content)
    }}</component>
  </div>

  <!-- link -->
  <span v-else-if="block.type === 'link'" :style="linkStyle(block)">{{
    substituteVars(block.props.content || block.props.href || '')
  }}</span>

  <!-- image -->
  <div v-else-if="block.type === 'image'" :style="alignWrapStyle(block)">
    <component
      :is="EmailImg"
      :src="PLACEHOLDER_IMG"
      :alt="block.props.alt"
      :style="{
        display: 'inline-block',
        maxWidth: '100%',
        backgroundColor: '#eef2ff',
        width: imageDimension(block.props.width || '', '120px'),
        height: imageDimension(block.props.height || '', '64px')
      }"
    />
  </div>

  <!-- inline code -->
  <component
    :is="EmailCodeInline"
    v-else-if="block.type === 'inlineCode'"
    :style="inlineCodeStyle(block)"
    >{{ substituteVars(block.props.content) }}</component
  >

  <!-- container -->
  <component
    :is="EmailContainer"
    v-else-if="block.type === 'container'"
    :style="containerStyle(block)"
  >
    <div :style="containerInnerStyle(block)">
      {{ substituteVars(block.props.content) }}
    </div>
  </component>

  <!-- section -->
  <component :is="EmailSection" v-else-if="block.type === 'section'">
    <div :style="sectionStyle(block)">
      {{
        substituteVars(block.props.content) ||
        t('pages.config.mailTemplate.editor.blockTypes.section')
      }}
    </div>
  </component>

  <!-- columns（Row + 两个 Column） -->
  <component :is="EmailRow" v-else-if="block.type === 'columns'">
    <component :is="EmailColumn">
      <div :style="columnCellStyle(block)">{{ substituteVars(block.props.col1) }}</div>
    </component>
    <component :is="EmailColumn">
      <div :style="columnCellStyle(block)">{{ substituteVars(block.props.col2) }}</div>
    </component>
  </component>

  <!-- divider -->
  <component
    :is="EmailHr"
    v-else-if="block.type === 'divider'"
    :style="{ borderTopColor: block.props.color || '#e5e7eb', margin: '20px 0' }"
  />

  <!-- spacer -->
  <div
    v-else-if="block.type === 'spacer'"
    :style="{
      height: block.props.height || '24px',
      lineHeight: block.props.height || '24px',
      fontSize: '1px'
    }"
    >&nbsp;</div
  >

  <!-- code block -->
  <Suspense v-else-if="block.type === 'code' && highlightable(block)">
    <component
      :is="EmailCodeBlock"
      :code="substituteVars(block.props.content)"
      :lang="codeLanguage(block)"
      theme="github-dark"
      :show-line-numbers="false"
    />
    <template #fallback>
      <pre
        class="mail-editor__code"
        :style="codeStyle(block)"
      ><code>{{ block.props.content }}</code></pre>
    </template>
  </Suspense>

  <pre
    v-else-if="block.type === 'code'"
    class="mail-editor__code"
    :style="codeStyle(block)"
  ><code>{{ substituteVars(block.props.content) }}</code></pre>
  <!-- preview（preheader） -->
  <component :is="EmailPreview" v-else-if="block.type === 'preview'">{{
    block.props.content
  }}</component>
</template>

<script setup lang="ts">
  import type { CSSProperties } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { EmailBlock } from '../editor-constants'
  import { imageDimension } from '../template-content'
  import {
    Section as EmailSection,
    Text as EmailText,
    Heading as EmailHeading,
    Button as EmailButton,
    Hr as EmailHr,
    Img as EmailImg,
    Row as EmailRow,
    Column as EmailColumn,
    Preview as EmailPreview,
    Container as EmailContainer,
    CodeBlock as EmailCodeBlock,
    CodeInline as EmailCodeInline
  } from '@vue-email/components'

  defineProps<{
    block: EmailBlock
    substituteVars: (text: string | undefined) => string
  }>()
  const { t } = useI18n()
  const PLACEHOLDER_IMG = 'data:image/gif;base64,R0lGODlhAQABAAD/ACwAAAAAAQABAAACADs='

  // ── 组件样式映射 ──
  function headingStyle(block: EmailBlock): Record<string, string> {
    return {
      textAlign: block.props.textAlign || 'left',
      color: block.props.color || '#111827',
      margin: '16px 0 8px',
      fontWeight: '600'
    }
  }

  function textStyle(block: EmailBlock): Record<string, string> {
    return {
      textAlign: block.props.textAlign || 'left',
      color: block.props.color || '#374151',
      fontSize: block.props.fontSize || '14px',
      lineHeight: '24px',
      margin: '16px 0',
      whiteSpace: 'pre-line'
    }
  }

  function buttonStyle(block: EmailBlock): Record<string, string> {
    return {
      display: 'inline-block',
      padding: '12px 24px',
      backgroundColor: block.props.backgroundColor || '#1d4ed8',
      color: block.props.color || '#ffffff',
      borderRadius: '6px',
      textDecoration: 'none',
      fontWeight: '500',
      fontSize: '14px'
    }
  }

  function linkStyle(block: EmailBlock): Record<string, string> {
    return {
      display: 'inline-block',
      color: block.props.color || '#2563eb',
      textDecoration: 'underline',
      textAlign: block.props.textAlign || 'left',
      margin: '12px 0',
      fontSize: '14px'
    }
  }

  function normalizeTextAlign(
    value: string | undefined,
    fallback: CSSProperties['textAlign'] = 'left'
  ): CSSProperties['textAlign'] {
    return value === 'left' || value === 'center' || value === 'right' ? value : fallback
  }

  function alignWrapStyle(block: EmailBlock): CSSProperties {
    return {
      textAlign: normalizeTextAlign(block.props.textAlign, 'center'),
      margin: '16px 0'
    }
  }

  function sectionStyle(block: EmailBlock): Record<string, string> {
    return {
      backgroundColor: block.props.backgroundColor || '#f9fafb',
      padding: block.props.padding || '16px',
      borderRadius: '8px',
      fontSize: '14px',
      lineHeight: '24px',
      color: '#374151',
      whiteSpace: 'pre-line'
    }
  }

  function containerStyle(block: EmailBlock): CSSProperties {
    return {
      width: '100%',
      margin: '16px auto',
      backgroundColor: block.props.backgroundColor || '#ffffff'
    }
  }

  function containerInnerStyle(block: EmailBlock): Record<string, string> {
    return {
      padding: block.props.padding || '20px',
      fontSize: '14px',
      lineHeight: '24px',
      color: '#374151',
      whiteSpace: 'pre-line'
    }
  }

  function inlineCodeStyle(block: EmailBlock): CSSProperties {
    return {
      display: 'inline-block',
      margin: '10px 0',
      padding: '2px 7px',
      color: block.props.color || '#111827',
      backgroundColor: block.props.backgroundColor || '#f1f5f9',
      borderRadius: '5px',
      fontFamily: 'SFMono-Regular, Menlo, Consolas, monospace',
      fontSize: '13px',
      lineHeight: '20px'
    }
  }

  function columnCellStyle(block: EmailBlock): Record<string, string> {
    return {
      padding: '0 8px',
      textAlign: block.props.textAlign || 'left',
      fontSize: '14px',
      lineHeight: '24px',
      color: '#374151',
      whiteSpace: 'pre-line'
    }
  }

  function codeStyle(block: EmailBlock): Record<string, string> {
    return {
      margin: '16px 0',
      padding: '16px',
      backgroundColor: block.props.backgroundColor || '#0f172a',
      color: '#e2e8f0',
      borderRadius: '8px',
      overflowX: 'auto',
      fontFamily: 'SFMono-Regular, Menlo, Consolas, monospace',
      fontSize: block.props.fontSize || '13px',
      lineHeight: '1.6'
    }
  }

  const highlightable = (block: EmailBlock) =>
    /^(javascript|typescript|html|css|json|java|sql|bash|python|xml|yaml|markdown)$/.test(
      block.props.lang || 'javascript'
    )
  type CodeBlockProps = InstanceType<typeof EmailCodeBlock>['$props']
  function codeLanguage(block: EmailBlock): CodeBlockProps['lang'] {
    return (block.props.lang || 'javascript') as CodeBlockProps['lang']
  }
</script>

<style scoped lang="scss">
  .mail-editor {
    // 代码块（画布内，与序列化的 <pre> 一致）
    &__code {
      padding: 16px;
      margin: 16px 0;
      overflow-x: auto;
      font-family: SFMono-Regular, Menlo, Consolas, monospace;
      font-size: 13px;
      line-height: 1.6;
      color: #e2e8f0;
      word-break: break-word;
      white-space: pre-wrap;
      background: #0f172a;
      border-radius: 8px;
    }
  }
</style>
