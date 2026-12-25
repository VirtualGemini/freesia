<template>
  <ElForm :disabled="visualReadOnly">
    <!-- 内容组 -->
    <div
      v-if="hasAnyProp(['content', 'level', 'href', 'src', 'alt', 'width', 'col1', 'col2', 'lang'])"
      class="mail-editor__group"
    >
      <div class="mail-editor__group-title">
        {{ t('pages.config.mailTemplate.editor.groups.content') }}
      </div>

      <!-- 标题级别 -->
      <div v-if="hasProp('level')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.level') }}</label>
        <ElSelect
          :model-value="selectedBlock.props.level || 'h2'"
          size="small"
          @update:model-value="setProp('level', $event)"
        >
          <ElOption label="H1" value="h1" />
          <ElOption label="H2" value="h2" />
          <ElOption label="H3" value="h3" />
        </ElSelect>
      </div>

      <!-- 内容文本（通用，block 类型决定 placeholder 和样式） -->
      <div v-if="hasProp('content')" class="mail-editor__field">
        <div
          v-if="selectedBlock.type === 'code' || selectedBlock.type === 'markdown'"
          class="mail-editor__field-head mail-editor__field-head--badge-only"
        >
          <span v-if="selectedBlock.type === 'code'" class="mail-editor__field-badge">code</span>
          <span v-else-if="selectedBlock.type === 'markdown'" class="mail-editor__field-badge"
            >md</span
          >
        </div>
        <ElInput
          :model-value="selectedBlock.props.content"
          type="textarea"
          :rows="selectedBlock.type === 'code' || selectedBlock.type === 'markdown' ? 10 : 6"
          resize="vertical"
          :class="{
            'mail-editor__input-mono': selectedBlock.type === 'code'
          }"
          :placeholder="contentPlaceholder"
          @update:model-value="setProp('content', $event)"
        />
        <div v-if="selectedBlock.type !== 'code'" class="mail-editor__var-chips">
          <button
            :disabled="visualReadOnly"
            v-for="v in variableChips"
            :key="v"
            type="button"
            class="mail-editor__chip"
            @click="insertVariable(v)"
          >
            {{ variableToken(v) }}
          </button>
        </div>
      </div>

      <!-- 链接 -->
      <div v-if="hasProp('href')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.href') }}</label>
        <ElInput
          :model-value="selectedBlock.props.href"
          size="small"
          :placeholder="t('pages.config.mailTemplate.editor.properties.hrefPlaceholder')"
          @update:model-value="setProp('href', $event)"
        />
      </div>

      <!-- 图片地址 -->
      <div v-if="hasProp('src')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.src') }}</label>
        <ElInput
          :model-value="selectedBlock.props.src"
          size="small"
          :placeholder="t('pages.config.mailTemplate.editor.properties.srcPlaceholder')"
          @update:model-value="setProp('src', $event)"
        />
      </div>

      <!-- 图片 alt -->
      <div v-if="hasProp('alt')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.alt') }}</label>
        <ElInput
          :model-value="selectedBlock.props.alt"
          size="small"
          :placeholder="t('pages.config.mailTemplate.editor.properties.altPlaceholder')"
          @update:model-value="setProp('alt', $event)"
        />
      </div>

      <!-- 图片宽度 -->
      <div v-if="hasProp('width')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.width') }}</label>
        <ElInput
          :model-value="selectedBlock.props.width"
          size="small"
          :placeholder="t('pages.config.mailTemplate.editor.properties.widthPlaceholder')"
          @update:model-value="setProp('width', $event)"
        />
      </div>

      <!-- 代码语言 -->
      <div v-if="hasProp('lang')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.lang') }}</label>
        <ElInput
          :model-value="selectedBlock.props.lang"
          size="small"
          placeholder="javascript"
          @update:model-value="setProp('lang', $event)"
        />
      </div>

      <!-- 左列内容 -->
      <div v-if="hasProp('col1')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.col1') }}</label>
        <ElInput
          :model-value="selectedBlock.props.col1"
          type="textarea"
          :rows="3"
          resize="vertical"
          @update:model-value="setProp('col1', $event)"
        />
      </div>

      <!-- 右列内容 -->
      <div v-if="hasProp('col2')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.col2') }}</label>
        <ElInput
          :model-value="selectedBlock.props.col2"
          type="textarea"
          :rows="3"
          resize="vertical"
          @update:model-value="setProp('col2', $event)"
        />
      </div>
    </div>

    <!-- 样式组 -->
    <div
      v-if="hasAnyProp(['textAlign', 'color', 'fontSize', 'backgroundColor', 'padding', 'height'])"
      class="mail-editor__group"
    >
      <div class="mail-editor__group-title">
        {{ t('pages.config.mailTemplate.editor.groups.style') }}
      </div>

      <!-- 对齐 -->
      <div v-if="hasProp('textAlign')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.textAlign') }}</label>
        <div class="mail-editor__align">
          <button
            :disabled="visualReadOnly"
            v-for="a in alignOptions"
            :key="a.value"
            type="button"
            class="mail-editor__align-btn"
            :class="{ 'is-active': (selectedBlock.props.textAlign || 'left') === a.value }"
            :title="t(a.labelKey)"
            @click="setProp('textAlign', a.value)"
          >
            <ElIcon><component :is="a.icon" /></ElIcon>
          </button>
        </div>
      </div>

      <!-- 字号 -->
      <div v-if="hasProp('fontSize')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.fontSize') }}</label>
        <ElSelect
          :model-value="selectedBlock.props.fontSize || '14px'"
          size="small"
          @update:model-value="setProp('fontSize', $event)"
        >
          <ElOption v-for="s in fontSizes" :key="s" :label="s" :value="s" />
        </ElSelect>
      </div>

      <!-- 文本/标题颜色 -->
      <div v-if="hasProp('color')" class="mail-editor__field mail-editor__field--inline">
        <label>{{ t('pages.config.mailTemplate.editor.properties.color') }}</label>
        <ElColorPicker
          :model-value="pickerColor(selectedBlock.props.color)"
          @update:model-value="setProp('color', $event || '')"
        />
      </div>

      <!-- 背景色 -->
      <div v-if="hasProp('backgroundColor')" class="mail-editor__field mail-editor__field--inline">
        <label>{{ t('pages.config.mailTemplate.editor.properties.backgroundColor') }}</label>
        <ElColorPicker
          :model-value="pickerColor(selectedBlock.props.backgroundColor)"
          @update:model-value="setProp('backgroundColor', $event || '')"
        />
      </div>

      <!-- 内边距 -->
      <div v-if="hasProp('padding')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.padding') }}</label>
        <ElInput
          :model-value="selectedBlock.props.padding"
          size="small"
          placeholder="16px"
          @update:model-value="setProp('padding', $event)"
        />
      </div>

      <!-- 高度（spacer） -->
      <div v-if="hasProp('height')" class="mail-editor__field">
        <label>{{ t('pages.config.mailTemplate.editor.properties.height') }}</label>
        <ElInput
          :model-value="selectedBlock.props.height"
          size="small"
          placeholder="24px"
          @update:model-value="setProp('height', $event)"
        />
      </div>
    </div>
  </ElForm>
</template>

<script setup lang="ts">
  import { computed, defineComponent, h, markRaw } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { ElColorPicker, ElIcon } from 'element-plus'
  import { getBlockTypeMeta, type EmailBlock } from '../editor-constants'

  const props = defineProps<{
    selectedBlock: EmailBlock
    visualReadOnly: boolean
    variableChips: string[]
  }>()
  const emit = defineEmits<{ change: [key: string, value: string] }>()
  const { t } = useI18n()
  function setProp(key: string, value: string) {
    if (!props.visualReadOnly) emit('change', key, value)
  }

  const alignOptions = [
    {
      value: 'left',
      icon: markRaw(defineAlignIcon('left')),
      labelKey: 'pages.config.mailTemplate.editor.properties.alignLeft'
    },
    {
      value: 'center',
      icon: markRaw(defineAlignIcon('center')),
      labelKey: 'pages.config.mailTemplate.editor.properties.alignCenter'
    },
    {
      value: 'right',
      icon: markRaw(defineAlignIcon('right')),
      labelKey: 'pages.config.mailTemplate.editor.properties.alignRight'
    }
  ]
  const fontSizes = ['12px', '13px', '14px', '16px', '18px', '20px', '24px', '28px', '32px']

  /** 根据 block 类型返回对应的 placeholder key */
  const contentPlaceholder = computed(() => {
    const type = props.selectedBlock.type
    if (type === 'markdown')
      return t('pages.config.mailTemplate.editor.properties.markdownPlaceholder')
    if (type === 'code') return t('pages.config.mailTemplate.editor.properties.codePlaceholder')
    if (type === 'preview')
      return t('pages.config.mailTemplate.editor.properties.previewPlaceholder')
    return t('pages.config.mailTemplate.editor.properties.contentPlaceholder')
  })

  function hasProp(prop: string): boolean {
    const block = props.selectedBlock
    const meta = getBlockTypeMeta(block.type)
    return block.type === 'source'
      ? prop === 'content'
      : !!meta && Object.hasOwn(meta.defaultProps, prop)
  }

  function hasAnyProp(propsList: string[]): boolean {
    return propsList.some((p) => hasProp(p))
  }

  function variableToken(name: string): string {
    return `{{${name}}}`
  }

  function insertVariable(name: string) {
    setProp('content', (props.selectedBlock.props.content || '') + variableToken(name))
  }

  const pickerColor = (value: string) =>
    /^(?:#[0-9a-f]{3,8}|rgba?\([0-9.,% ]+\))$/i.test(value) ? value : undefined

  // ── 对齐图标（内联 SVG 渲染函数） ──
  function defineAlignIcon(align: 'left' | 'center' | 'right') {
    const rows =
      align === 'left'
        ? ['M3 5h12', 'M3 9h8', 'M3 13h12', 'M3 17h8']
        : align === 'center'
          ? ['M3 5h14', 'M5 9h10', 'M3 13h14', 'M5 17h10']
          : ['M5 5h12', 'M9 9h8', 'M5 13h12', 'M9 17h8']
    return defineComponent({
      name: `Align${align}`,
      render() {
        return h(
          'svg',
          {
            viewBox: '0 0 20 22',
            width: '1em',
            height: '1em',
            fill: 'none',
            stroke: 'currentColor',
            'stroke-width': 1.6,
            'stroke-linecap': 'round'
          },
          rows.map((d) => h('path', { d }))
        )
      }
    })
  }
</script>

<style scoped lang="scss">
  .mail-editor {
    // 属性组
    &__group {
      padding: 14px 14px 6px;
      border-bottom: 1px solid var(--el-border-color-lighter);
    }

    &__group-title {
      margin-bottom: 12px;
      font-size: 12px;
      font-weight: 600;
      color: var(--el-text-color-secondary);
      text-transform: uppercase;
      letter-spacing: 0.4px;
    }

    &__field {
      margin-bottom: 14px;

      > label {
        display: block;
        margin-bottom: 5px;
        font-size: 12px;
        color: var(--el-text-color-regular);
      }

      &--inline {
        display: flex;
        align-items: center;
        justify-content: space-between;

        > label {
          margin-bottom: 0;
        }
      }
    }

    &__field-head {
      display: flex;
      align-items: center;
      justify-content: space-between;

      &--badge-only {
        justify-content: flex-end;
        margin-bottom: 5px;
      }
    }

    &__field-badge {
      padding: 1px 6px;
      font-family: 'JetBrains Mono', 'Fira Code', Menlo, monospace;
      font-size: 10px;
      font-weight: 600;
      color: var(--el-color-primary);
      text-transform: uppercase;
      background: var(--el-color-primary-light-9);
      border-radius: 3px;
    }

    &__input-mono {
      :deep(textarea) {
        font-family: 'JetBrains Mono', 'Fira Code', Menlo, Consolas, monospace;
        font-size: 12px;
      }
    }

    &__var-chips {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      margin-top: 7px;
    }

    &__chip {
      padding: 3px 7px;
      font-family: 'JetBrains Mono', 'Fira Code', Menlo, monospace;
      font-size: 11px;
      color: var(--el-color-primary);
      cursor: pointer;
      background: var(--el-color-primary-light-9);
      border: 1px solid var(--el-color-primary-light-7);
      border-radius: 4px;
      transition: all 0.14s;

      &:hover {
        background: var(--el-color-primary-light-8);
      }
    }

    // 对齐按钮组
    &__align {
      display: inline-flex;
      gap: 8px;
      padding: 2px;
      background: var(--el-fill-color);
      border-radius: 6px;
    }

    &__align-btn {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 30px;
      height: 26px;
      color: var(--el-text-color-regular);
      cursor: pointer;
      background: transparent;
      border: none;
      border-radius: 4px;
      transition: all 0.14s;

      &:hover {
        color: var(--el-color-primary);
      }

      &.is-active {
        color: var(--el-color-primary);
        background: var(--el-bg-color);
        box-shadow: 0 1px 2px rgb(0 0 0 / 10%);
      }
    }

    &__input-mono :deep(.el-textarea__inner) {
      font-family: 'JetBrains Mono', 'Fira Code', Menlo, Consolas, monospace;
      font-size: 12.5px;
      line-height: 1.6;
    }
  }
</style>
