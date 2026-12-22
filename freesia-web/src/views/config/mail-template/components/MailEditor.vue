<template>
  <div class="mail-editor" :aria-busy="saving">
    <!-- ══ 顶部工具栏 ══ -->
    <header ref="toolbarRef" class="mail-editor__toolbar">
      <div class="mail-editor__toolbar-group mail-editor__toolbar-left">
        <ElButton
          text
          :icon="ArrowLeft"
          class="mail-editor__back"
          :disabled="saving || applying"
          @click="$emit('back')"
        >
          {{ t('pages.config.mailTemplate.editor.backToList') }}
        </ElButton>
        <span class="mail-editor__divider-v" />
        <span class="mail-editor__title">{{ props.template.name }}</span>
      </div>

      <div class="mail-editor__toolbar-group mail-editor__toolbar-center">
        <!-- 桌面/平板/手机预览切换 -->
        <div class="mail-editor__segment" :style="deviceSegmentStyle">
          <button
            v-if="isViewportVisible('desktop')"
            type="button"
            class="mail-editor__segment-btn"
            :class="{ 'is-active': viewport === 'desktop' }"
            :title="t('pages.config.mailTemplate.editor.desktop')"
            :aria-label="t('pages.config.mailTemplate.editor.desktop')"
            :aria-pressed="viewport === 'desktop'"
            @click="setViewport('desktop')"
          >
            <ElIcon><Monitor /></ElIcon>
          </button>
          <button
            v-if="isViewportVisible('tablet')"
            type="button"
            class="mail-editor__segment-btn"
            :class="{ 'is-active': viewport === 'tablet' }"
            :title="t('pages.config.mailTemplate.editor.tablet')"
            :aria-label="t('pages.config.mailTemplate.editor.tablet')"
            :aria-pressed="viewport === 'tablet'"
            @click="setViewport('tablet')"
          >
            <ElIcon><Cellphone /></ElIcon>
          </button>
          <button
            v-if="isViewportVisible('mobile')"
            type="button"
            class="mail-editor__segment-btn"
            :class="{ 'is-active': viewport === 'mobile' }"
            :title="t('pages.config.mailTemplate.editor.mobile')"
            :aria-label="t('pages.config.mailTemplate.editor.mobile')"
            :aria-pressed="viewport === 'mobile'"
            @click="setViewport('mobile')"
          >
            <ElIcon><PhonePreviewIcon /></ElIcon>
          </button>
        </div>
      </div>

      <div class="mail-editor__toolbar-group mail-editor__toolbar-right">
        <span class="mail-editor__divider-v" />

        <div class="freesia-button-row">
          <ElButton
            class="mail-editor__action-btn"
            :icon="View"
            :disabled="saving || previewPending"
            @click="openPreview"
          >
            {{ t('pages.config.mailTemplate.editor.preview') }}
          </ElButton>
          <ElButton
            v-if="!readOnly"
            class="mail-editor__action-btn"
            type="primary"
            :icon="Check"
            :disabled="saving || applying"
            @click="handleSave"
          >
            {{ t('pages.config.mailTemplate.editor.save') }}
          </ElButton>
        </div>
      </div>
    </header>

    <div ref="workspaceRef" class="mail-editor__workspace">
      <!-- ══ 左栏：组件调色板 + 图层 ══ -->
      <aside
        class="mail-editor__sidebar mail-editor__sidebar--left"
        :style="{ width: `${leftSidebarWidth}px` }"
      >
        <div class="mail-editor__left-tabs">
          <button
            type="button"
            class="mail-editor__left-tab"
            :class="{ 'is-active': leftTab === 'components' }"
            @click="leftTab = 'components'"
          >
            {{ t('pages.config.mailTemplate.editor.paletteTitle') }}
          </button>
          <button
            type="button"
            class="mail-editor__left-tab"
            :class="{ 'is-active': leftTab === 'layers' }"
            @click="leftTab = 'layers'"
          >
            {{ t('pages.config.mailTemplate.editor.layersTitle') }}
          </button>
        </div>

        <div
          v-show="leftTab === 'components'"
          class="mail-editor__left-panel"
          @pointerleave="sidebarHighlight = undefined"
        >
          <div
            v-if="leftTab === 'components' && sidebarHighlight"
            ref="sidebarHighlightRef"
            class="mail-editor__sidebar-highlight"
            aria-hidden="true"
            :style="sidebarHighlight.style"
          />
          <!-- 组件调色板（分类） -->
          <section v-for="cat in EMAIL_BLOCK_CATEGORIES" :key="cat" class="mail-editor__pane">
            <div class="mail-editor__pane-head">
              {{ t(`pages.config.mailTemplate.editor.categories.${cat}`) }}
            </div>
            <div class="mail-editor__palette">
              <button
                v-for="bt in getBlockTypesByCategory(cat)"
                :key="bt.type"
                type="button"
                class="mail-editor__palette-item"
                :class="{ 'is-highlighted': highlightedItems.has(bt.type) }"
                :disabled="visualReadOnly"
                :draggable="!visualReadOnly"
                @pointerenter="highlightSidebarItem(bt.type, $event)"
                @click="addBlock(bt.type)"
                @dragstart="onPaletteDragStart(bt.type, $event)"
                @dragend="onPaletteDragEnd"
              >
                <span class="mail-editor__palette-icon">
                  <ElIcon><component :is="blockIcon(bt.icon)" /></ElIcon>
                </span>
                <span class="mail-editor__palette-label">{{ t(bt.labelKey) }}</span>
              </button>
            </div>
          </section>
        </div>

        <!-- 图层列表 -->
        <section v-show="leftTab === 'layers'" class="mail-editor__pane mail-editor__pane--layers">
          <div class="mail-editor__layers">
            <div
              v-if="leftTab === 'layers' && sidebarHighlight"
              ref="sidebarHighlightRef"
              class="mail-editor__sidebar-highlight"
              aria-hidden="true"
              :style="sidebarHighlight.style"
            />
            <div v-if="blocks.length === 0" class="mail-editor__layers-empty">
              {{ t('pages.config.mailTemplate.editor.emptyLayers') }}
            </div>
            <VueDraggable
              v-else
              v-model="blocks"
              :animation="160"
              :disabled="visualReadOnly"
              handle=".mail-editor__layer-drag"
              class="mail-editor__layer-list"
              @pointerleave="sidebarHighlight = undefined"
              @start="draggingLayer = true"
              @end="draggingLayer = false"
            >
              <div
                v-for="block in blocks"
                :key="block.id"
                class="mail-editor__layer"
                :class="{
                  'is-selected': selectedId === block.id,
                  'is-highlighted': highlightedItems.has(block.id)
                }"
                @pointerenter="highlightSidebarItem(block.id, $event)"
                @click="selectBlock(block.id)"
              >
                <span class="mail-editor__layer-drag">
                  <ElIcon><Rank /></ElIcon>
                </span>
                <span class="mail-editor__layer-icon">
                  <ElIcon
                    ><component :is="blockIcon(getBlockTypeMeta(block.type)?.icon || '')"
                  /></ElIcon>
                </span>
                <span class="mail-editor__layer-label">{{ blockLabel(block) }}</span>
                <ElIcon
                  v-if="!visualReadOnly"
                  class="mail-editor__layer-del"
                  @click.stop="removeBlock(block.id)"
                >
                  <Close />
                </ElIcon>
              </div>
            </VueDraggable>
          </div>
        </section>
      </aside>
      <div
        class="mail-editor__resize-handle mail-editor__resize-handle--left"
        @pointerdown="startSidebarResize('left', $event)"
      />

      <!-- ══ 中栏：画布 ══ -->
      <main ref="canvasRef" class="mail-editor__canvas" @click="selectBlock(null)">
        <div class="mail-editor__paper-stage" :style="paperStageStyle">
          <div
            ref="paperRef"
            class="mail-editor__paper"
            :class="`is-${viewport}`"
            :style="paperStyle"
            @dragover.prevent="onCanvasDragOver"
            @drop.prevent="onCanvasDrop"
          >
            <!-- 邮件头部信息条 -->
            <div class="mail-editor__mail-head">
              <div class="mail-editor__mail-subject">{{ renderedSubject || '—' }}</div>
              <div class="mail-editor__mail-from">
                {{ metadata.previewSample.appName }}
              </div>
            </div>

            <div class="mail-editor__mail-body">
              <div
                v-if="layout.locked && !readOnly"
                class="mail-editor__source-error"
                role="status"
                >{{ t('pages.config.mailTemplate.validation.layout') }}</div
              >
              <!-- 空状态 -->
              <div v-if="blocks.length === 0" class="mail-editor__empty">
                <ElIcon class="mail-editor__empty-icon"><Plus /></ElIcon>
                <p>{{ t('pages.config.mailTemplate.editor.emptyState') }}</p>
              </div>

              <!-- 渲染所有区块 -->
              <div
                v-for="(block, index) in blocks"
                v-else
                :key="block.id"
                class="mail-editor__node"
                :class="{ 'is-selected': selectedId === block.id }"
                @click.stop="selectBlock(block.id)"
              >
                <!-- 选中态浮动工具条 -->
                <div v-if="selectedId === block.id" class="mail-editor__node-tools" @click.stop>
                  <span class="mail-editor__node-badge">{{ blockLabel(block) }}</span>
                  <div v-if="!visualReadOnly" class="mail-editor__node-actions">
                    <button
                      type="button"
                      :disabled="index === 0"
                      :title="t('pages.config.mailTemplate.editor.moveUp')"
                      :aria-label="t('pages.config.mailTemplate.editor.moveUp')"
                      @click="moveBlock(block.id, -1)"
                    >
                      <ElIcon><Top /></ElIcon>
                    </button>
                    <button
                      type="button"
                      :disabled="index === blocks.length - 1"
                      :title="t('pages.config.mailTemplate.editor.moveDown')"
                      :aria-label="t('pages.config.mailTemplate.editor.moveDown')"
                      @click="moveBlock(block.id, 1)"
                    >
                      <ElIcon><Bottom /></ElIcon>
                    </button>
                    <button
                      type="button"
                      :title="t('pages.config.mailTemplate.editor.duplicateBlock')"
                      :aria-label="t('pages.config.mailTemplate.editor.duplicateBlock')"
                      @click="duplicateBlock(block.id)"
                    >
                      <ElIcon><CopyDocument /></ElIcon>
                    </button>
                    <button
                      type="button"
                      class="mail-editor__node-danger"
                      :title="t('pages.config.mailTemplate.editor.deleteBlock')"
                      :aria-label="t('pages.config.mailTemplate.editor.deleteBlock')"
                      @click="removeBlock(block.id)"
                    >
                      <ElIcon><Delete /></ElIcon>
                    </button>
                  </div>
                </div>

                <!--
                区块内容用 @vue-email/components 渲染。
                只渲染叶子组件，不套 Html/Body/Container 外壳。
              -->

                <div
                  v-if="canvasBlocks[index].error"
                  class="mail-editor__source-error"
                  role="alert"
                  >{{ canvasBlocks[index].error }}</div
                >
                <div
                  v-else-if="canvasBlocks[index].html"
                  class="mail-editor__passive"
                  v-html="canvasBlocks[index].html"
                />
                <!-- heading -->
                <component
                  :is="EmailHeading"
                  v-else-if="block.type === 'heading'"
                  :as="(block.props.level as 'h1' | 'h2' | 'h3') || 'h2'"
                  :style="headingStyle(block)"
                  >{{ substituteVars(block.props.content) }}</component
                >

                <!-- text -->
                <component
                  :is="EmailText"
                  v-else-if="block.type === 'text'"
                  :style="textStyle(block)"
                  >{{ substituteVars(block.props.content) }}</component
                >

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
                    <div :style="columnCellStyle(block)">{{
                      substituteVars(block.props.col1)
                    }}</div>
                  </component>
                  <component :is="EmailColumn">
                    <div :style="columnCellStyle(block)">{{
                      substituteVars(block.props.col2)
                    }}</div>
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
              </div>
            </div>
          </div>
        </div>
      </main>
      <div
        class="mail-editor__resize-handle mail-editor__resize-handle--right"
        @pointerdown="startSidebarResize('right', $event)"
      />

      <!-- ══ 右栏：属性 / 源码 ══ -->
      <aside
        class="mail-editor__sidebar mail-editor__sidebar--right"
        :style="{ width: `${rightSidebarWidth}px` }"
      >
        <div class="mail-editor__tabs">
          <button
            type="button"
            class="mail-editor__tab"
            :class="{ 'is-active': rightTab === 'props' }"
            @click="rightTab = 'props'"
          >
            {{ t('pages.config.mailTemplate.editor.propertiesTitle') }}
          </button>
          <button
            type="button"
            class="mail-editor__tab"
            :class="{ 'is-active': rightTab === 'source' }"
            @click="rightTab = 'source'"
          >
            {{ t('pages.config.mailTemplate.editor.sourceTitle') }}
          </button>
        </div>

        <!-- 属性面板 -->
        <div v-show="rightTab === 'props'" class="mail-editor__panel-scroll">
          <div v-if="!selectedBlock" class="mail-editor__placeholder">
            <ElIcon class="mail-editor__placeholder-icon"><Pointer /></ElIcon>
            <p>{{ t('pages.config.mailTemplate.editor.noBlockSelected') }}</p>
          </div>

          <ElForm v-else :disabled="visualReadOnly">
            <!-- 内容组 -->
            <div
              v-if="
                hasAnyProp([
                  'content',
                  'level',
                  'href',
                  'src',
                  'alt',
                  'width',
                  'col1',
                  'col2',
                  'lang'
                ])
              "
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
                  <span v-if="selectedBlock.type === 'code'" class="mail-editor__field-badge"
                    >code</span
                  >
                  <span
                    v-else-if="selectedBlock.type === 'markdown'"
                    class="mail-editor__field-badge"
                    >md</span
                  >
                </div>
                <ElInput
                  :model-value="selectedBlock.props.content"
                  type="textarea"
                  :rows="
                    selectedBlock.type === 'code' || selectedBlock.type === 'markdown' ? 10 : 6
                  "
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
              v-if="
                hasAnyProp([
                  'textAlign',
                  'color',
                  'fontSize',
                  'backgroundColor',
                  'padding',
                  'height'
                ])
              "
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
              <div
                v-if="hasProp('backgroundColor')"
                class="mail-editor__field mail-editor__field--inline"
              >
                <label>{{
                  t('pages.config.mailTemplate.editor.properties.backgroundColor')
                }}</label>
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
        </div>

        <!-- 源码面板 -->
        <div v-show="rightTab === 'source'" class="mail-editor__source-panel">
          <div v-if="!readOnly" class="mail-editor__source-actions freesia-button-row">
            <ElButton
              type="primary"
              size="small"
              :disabled="!sourceDirty || applying || saving"
              @click="applySourceDraft()"
            >
              {{ t('pages.config.mailTemplate.editor.sourceApply') }}
            </ElButton>
            <ElButton size="small" :disabled="!sourceDirty" @click="resetSourceDraft">
              {{ t('pages.config.mailTemplate.editor.sourceReset') }}
            </ElButton>
          </div>
          <textarea
            :readonly="readOnly"
            :value="sourceDraft"
            class="mail-editor__source-textarea"
            spellcheck="false"
            @input="handleSourceTextareaInput"
          />
          <div v-if="sourceError" class="mail-editor__source-error" role="alert">
            {{ sourceError }}
          </div>
        </div>
      </aside>
    </div>

    <!-- 预览弹窗 -->
    <MailPreviewDialog
      v-model:visible="previewVisible"
      :metadata="props.metadata"
      :example="previewExample"
    />
  </div>
</template>

<script setup lang="ts">
  import {
    ref,
    computed,
    h,
    defineComponent,
    markRaw,
    watch,
    onMounted,
    onBeforeUnmount
  } from 'vue'
  import type { CSSProperties } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { ElMessage, ElColorPicker, ElIcon } from 'element-plus'
  import {
    ArrowLeft,
    Check,
    View,
    Monitor,
    Cellphone,
    EditPen,
    Document,
    Link as LinkIcon,
    Picture,
    SemiSelect,
    Grid,
    Top,
    Bottom,
    Delete,
    Close,
    Rank,
    Plus,
    Pointer,
    CopyDocument,
    Position,
    Operation,
    Cpu,
    Memo,
    Box,
    Tickets
  } from '@element-plus/icons-vue'
  import { VueDraggable } from 'vue-draggable-plus'
  import { useHighlightOverlap } from '@/hooks/core/useHighlightOverlap'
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
  import type { MailTemplateMetadata } from '@/api/mailTemplate'
  import { fetchMailTemplateUpdateContent, previewMailTemplate } from '@/api/mailTemplate'
  import {
    type EmailBlock,
    type EmailBlockType,
    EMAIL_BLOCK_CATEGORIES,
    createBlock,
    readBlockLayout,
    type BlockLayout,
    serializeBlocksToHtml,
    serializeBlock,
    getBlockTypeMeta,
    getBlockTypesByCategory
  } from '../editor-constants'
  import { prepareExample, type EditorTemplate, type DisplayExample } from '../metadata'
  import {
    allowedVariables,
    sampleText,
    passiveFragment,
    validateBody,
    validateTemplate,
    imageDimension,
    invalid,
    TemplateInputError
  } from '../template-content'
  import { isRecord } from '../drafts'
  import { HttpError } from '@/utils/http/error'
  import { editorIssue, useTabDrafts } from '../use-tab-drafts'
  import MailPreviewDialog from './MailPreviewDialog.vue'

  const props = defineProps<{
    template: EditorTemplate
    metadata: MailTemplateMetadata
    readOnly: boolean
  }>()

  defineEmits<{ back: [] }>()

  const { t } = useI18n()

  const PLACEHOLDER_IMG = 'data:image/gif;base64,R0lGODlhAQABAAD/ACwAAAAAAQABAAACADs='
  const drafts = useTabDrafts()
  const draftSlot = ['editor', props.template.id] as const
  const previewExample = ref<DisplayExample | null>(null)
  const previewPending = ref(false)
  const applying = ref(false)
  type MailViewport = 'desktop' | 'tablet' | 'mobile'

  const DEFAULT_LEFT_SIDEBAR_WIDTH = 248
  const DEFAULT_RIGHT_SIDEBAR_WIDTH = 360
  const SIDEBAR_MIN_WIDTH = 200
  const LEFT_SIDEBAR_MAX_WIDTH = 360
  const RIGHT_SIDEBAR_MAX_WIDTH = 480
  const RESIZE_HANDLE_TOTAL_WIDTH = 12
  const CANVAS_GUTTER_WIDTH = 48
  const PAPER_WIDTHS: Record<MailViewport, number> = {
    desktop: 640,
    tablet: 520,
    mobile: 380
  }

  // ── 图标映射 ──
  const ICON_MAP: Record<string, unknown> = {
    EditPen,
    Document,
    Link: LinkIcon,
    Picture,
    SemiSelect,
    Grid,
    Position,
    Operation,
    Rank,
    Cpu,
    Memo,
    View,
    Box,
    Tickets
  }
  function blockIcon(name: string) {
    return ICON_MAP[name] || Document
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
  // ── 状态 ──
  const blocks = ref<EmailBlock[]>([])
  const subject = computed(() => props.template.subject)
  const selectedId = ref<string | null>(null)
  const saving = ref(false)
  const previewVisible = ref(false)
  const viewport = ref<MailViewport>('desktop')
  const leftTab = ref<'components' | 'layers'>('components')
  const rightTab = ref<'props' | 'source'>('props')
  const sourceDraft = ref('')
  const sourceDirty = ref(false)
  const sourceError = ref('')
  const workspaceRef = ref<HTMLElement | null>(null)
  const toolbarRef = ref<HTMLElement | null>(null)
  const canvasRef = ref<HTMLElement | null>(null)
  const paperRef = ref<HTMLElement | null>(null)
  const workspaceWidth = ref(0)
  const canvasAvailableWidth = ref(0)
  const deviceSegmentOffset = ref(0)
  const leftSidebarWidth = ref(DEFAULT_LEFT_SIDEBAR_WIDTH)
  const rightSidebarWidth = ref(DEFAULT_RIGHT_SIDEBAR_WIDTH)
  const initialSnapshot = ref('')
  let workspaceResizeObserver: ResizeObserver | null = null
  let layoutMeasureFrame = 0

  const sendType = computed(() => props.template.sendType)
  const variableChips = computed(() =>
    props.metadata.variables.filter((v) => allowedVariables(sendType.value).includes(v))
  )
  const selectedBlock = computed(() => blocks.value.find((b) => b.id === selectedId.value) || null)
  // Exact authored HTML until this block model actually changes; projection is never a save source.
  const applied = ref({ html: '', model: '' })
  const layout = ref<BlockLayout>({ before: '', after: '', locked: true })
  const visualReadOnly = computed(() => props.readOnly || layout.value.locked)
  const modelKey = () =>
    JSON.stringify(blocks.value.map(({ type, props, original }) => ({ type, props, original })))
  function acceptSource(html: string) {
    const parsed = readBlockLayout(html)
    layout.value = parsed.layout
    blocks.value = parsed.blocks
    if (layout.value.locked) rightTab.value = 'source'
    applied.value = { html, model: modelKey() }
    sourceDraft.value = html
    sourceDirty.value = false
    sourceError.value = ''
    selectedId.value = null
  }
  const blockSource = computed(() => {
    try {
      return {
        html:
          modelKey() === applied.value.model
            ? applied.value.html
            : serializeBlocksToHtml(blocks.value, props.template.language, layout.value),
        error: ''
      }
    } catch (err) {
      return { html: '', error: t(editorIssue(err)) }
    }
  })
  const renderedSubject = computed(() => substituteVars(subject.value))
  const canvasBlocks = computed(() =>
    blocks.value.map((block) => {
      try {
        // Validate the very props used for native components, not a restored 'original' snapshot.
        const html = serializeBlock({ ...block, original: undefined })
        validateBody(html, allowedVariables(sendType.value))
        // Original elements carry authored typography and spacing; native palette components
        // would replace those with defaults. Project only the validated, destination-free HTML.
        const authored =
          block.original &&
          readBlockLayout(block.original.html).blocks.some(
            (original) =>
              original.type === block.type &&
              JSON.stringify(original.props) === block.original!.props
          )
        const rich = authored || block.type === 'source' || block.type === 'markdown'
        return {
          error: '',
          html: rich
            ? passiveFragment(serializeBlock(block), (s) =>
                sampleText(s, sendType.value, { ...props.metadata.previewSample })
              )
            : ''
        }
      } catch (err) {
        return { error: t(editorIssue(err)), html: '' }
      }
    })
  )
  const snapshot = () =>
    JSON.stringify([
      subject.value,
      sourceDirty.value ? sourceDraft.value : blockSource.value.html,
      blockSource.value.error ? modelKey() : ''
    ])
  const hasUnsavedChanges = computed(() => !props.readOnly && snapshot() !== initialSnapshot.value)

  let restoredViewport = false
  function restoreEditorState() {
    if (props.readOnly) return
    const state = drafts.read(...draftSlot)
    if (state === null) return
    if (
      !isRecord(state) ||
      !Array.isArray(state.blocks) ||
      !state.blocks.every(
        (b) =>
          isRecord(b) &&
          typeof b.id === 'string' &&
          typeof b.type === 'string' &&
          (b.type === 'source' || !!getBlockTypeMeta(b.type as EmailBlockType)) &&
          isRecord(b.props) &&
          Object.values(b.props).every((v) => typeof v === 'string') &&
          (!b.original ||
            (isRecord(b.original) &&
              typeof b.original.html === 'string' &&
              typeof b.original.props === 'string'))
      ) ||
      typeof state.sourceDraft !== 'string'
    )
      invalid('draft')
    blocks.value = state.blocks as EmailBlock[]
    if (
      isRecord(state.applied) &&
      typeof state.applied.html === 'string' &&
      typeof state.applied.model === 'string'
    ) {
      layout.value = readBlockLayout(state.applied.html).layout
      applied.value = { html: state.applied.html, model: state.applied.model }
      // A previous build may have split an unchanged source into lossy canvas blocks.
      // Reparse only when there are no subsequent block edits; dirty source stays untouched.
      if (modelKey() === applied.value.model) {
        blocks.value = readBlockLayout(applied.value.html).blocks
        applied.value.model = modelKey()
      }
    }
    sourceDraft.value = state.sourceDraft
    sourceDirty.value = state.sourceDirty === true
    if (sourceDirty.value) {
      try {
        validateTemplate(exampleInput(sourceDraft.value))
      } catch (err) {
        sourceError.value = t(editorIssue(err))
      }
    }
    if (sourceDirty.value) rightTab.value = 'source'
    if (['desktop', 'tablet', 'mobile'].includes(String(state.viewport))) {
      viewport.value = state.viewport as MailViewport
      restoredViewport = true
    }
    if (typeof state.leftSidebarWidth === 'number') leftSidebarWidth.value = state.leftSidebarWidth
    if (typeof state.rightSidebarWidth === 'number')
      rightSidebarWidth.value = state.rightSidebarWidth
  }
  function clearEditorState() {
    drafts.remove(...draftSlot)
  }
  function persistEditorState() {
    if (props.readOnly || !drafts.live()) return
    if (!hasUnsavedChanges.value) {
      clearEditorState()
      return
    }
    try {
      drafts.write(...draftSlot, {
        blocks: blocks.value,
        applied: applied.value,
        sourceDraft: sourceDraft.value,
        sourceDirty: sourceDirty.value,
        viewport: viewport.value,
        leftSidebarWidth: leftSidebarWidth.value,
        rightSidebarWidth: rightSidebarWidth.value
      })
    } catch {
      ElMessage.error(t(editorIssue(new TemplateInputError('draft'))))
    }
  }
  function showIssue(err: unknown) {
    if (err instanceof HttpError) return // The shared HTTP handler has already reported it.
    const message = t(editorIssue(err))
    if (sourceDirty.value || rightTab.value === 'source') {
      rightTab.value = 'source'
      sourceError.value = message
    } else ElMessage.error(message)
  }
  try {
    acceptSource(props.template.content)
    initialSnapshot.value = snapshot()
    restoreEditorState()
  } catch (err) {
    if (!initialSnapshot.value) {
      sourceDraft.value = props.template.content
      sourceDirty.value = true
      initialSnapshot.value = snapshot()
    }
    rightTab.value = 'source'
    showIssue(err)
  }
  watch(
    blockSource,
    (value) => {
      if (!sourceDirty.value && !value.error) {
        sourceDraft.value = value.html
        sourceError.value = ''
      }
    },
    { immediate: true }
  )
  watch(
    [
      viewport,
      subject,
      blocks,
      applied,
      sourceDraft,
      sourceDirty,
      leftSidebarWidth,
      rightSidebarWidth
    ],
    persistEditorState,
    { deep: true }
  )
  const currentPaperWidth = computed(() => effectivePaperWidthForViewport(viewport.value))
  const deviceSegmentStyle = computed<CSSProperties>(() => ({
    transform: `translateX(${deviceSegmentOffset.value}px)`
  }))
  const paperStageStyle = computed<CSSProperties>(() => ({
    minWidth: `${currentPaperWidth.value}px`
  }))
  const paperStyle = computed<CSSProperties>(() => ({
    width: `${currentPaperWidth.value}px`
  }))
  /** 根据 block 类型返回对应的 placeholder key */
  const contentPlaceholder = computed(() => {
    const type = selectedBlock.value?.type
    if (type === 'markdown')
      return t('pages.config.mailTemplate.editor.properties.markdownPlaceholder')
    if (type === 'code') return t('pages.config.mailTemplate.editor.properties.codePlaceholder')
    if (type === 'preview')
      return t('pages.config.mailTemplate.editor.properties.previewPlaceholder')
    return t('pages.config.mailTemplate.editor.properties.contentPlaceholder')
  })

  // ── Block 操作 ──
  function addBlock(type: EmailBlockType, atIndex?: number) {
    if (visualReadOnly.value) return
    const block = createBlock(type)
    if (typeof atIndex === 'number' && atIndex >= 0 && atIndex <= blocks.value.length) {
      blocks.value.splice(atIndex, 0, block)
    } else {
      blocks.value.push(block)
    }
    selectedId.value = block.id
    rightTab.value = 'props'
  }

  function selectBlock(id: string | null) {
    selectedId.value = id
    if (id)
      rightTab.value =
        layout.value.locked || selectedBlock.value?.type === 'source' ? 'source' : 'props'
  }

  function removeBlock(id: string) {
    if (visualReadOnly.value) return
    const idx = blocks.value.findIndex((b) => b.id === id)
    if (idx !== -1) {
      if (leftTab.value === 'layers') sidebarHighlight.value = undefined
      blocks.value.splice(idx, 1)
      if (selectedId.value === id) selectedId.value = null
    }
  }

  function duplicateBlock(id: string) {
    if (visualReadOnly.value) return
    const idx = blocks.value.findIndex((b) => b.id === id)
    if (idx === -1) return
    const src = blocks.value[idx]
    const copy: EmailBlock = {
      id: `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
      type: src.type,
      original: src.original,
      props: { ...src.props }
    }
    blocks.value.splice(idx + 1, 0, copy)
    selectedId.value = copy.id
  }

  function moveBlock(id: string, direction: -1 | 1) {
    if (visualReadOnly.value) return
    const idx = blocks.value.findIndex((b) => b.id === id)
    if (idx === -1) return
    const newIdx = idx + direction
    if (newIdx < 0 || newIdx >= blocks.value.length) return
    const [block] = blocks.value.splice(idx, 1)
    blocks.value.splice(newIdx, 0, block)
  }

  function setProp(prop: string, value: string) {
    if (visualReadOnly.value) return
    const block = selectedBlock.value
    if (block) block.props[prop] = value
  }

  function handleSourceDraftInput(value: string) {
    if (props.readOnly) return
    sourceDraft.value = value
    sourceDirty.value = true
    sourceError.value = ''
  }

  function handleSourceTextareaInput(event: Event) {
    handleSourceDraftInput((event.target as HTMLTextAreaElement).value)
  }

  function exampleInput(html: string) {
    return {
      sendType: sendType.value,
      language: props.template.language,
      subject: subject.value,
      content: html
    }
  }
  async function applySourceDraft() {
    if (props.readOnly || applying.value || saving.value) return
    const input = exampleInput(sourceDraft.value)
    applying.value = true
    try {
      validateTemplate(input)
      await previewMailTemplate(input) // same authoritative validator; never use returned HTML as authored source
      if (!drafts.live() || sourceDraft.value !== input.content) return
      acceptSource(input.content)
      ElMessage.success(t('pages.config.mailTemplate.editor.sourceApplySuccess'))
    } catch (err) {
      showIssue(err)
    } finally {
      applying.value = false
    }
  }
  function resetSourceDraft() {
    if (props.readOnly || blockSource.value.error) return
    sourceDraft.value = blockSource.value.html
    sourceDirty.value = false
    sourceError.value = ''
  }
  function hasProp(prop: string): boolean {
    const block = selectedBlock.value
    if (!block) return false
    const meta = getBlockTypeMeta(block.type)
    return block.type === 'source'
      ? prop === 'content'
      : !!meta && Object.hasOwn(meta.defaultProps, prop)
  }

  function hasAnyProp(propsList: string[]): boolean {
    return propsList.some((p) => hasProp(p))
  }

  function blockLabel(block: EmailBlock): string {
    const meta = getBlockTypeMeta(block.type)
    if (!meta) return t('pages.config.mailTemplate.editor.sourceTitle')
    const label = t(meta.labelKey)
    // 给部分类型显示预览片段
    if (block.type === 'heading' || block.type === 'text' || block.type === 'button') {
      const preview = (block.props.content || '').slice(0, 20)
      return preview ? `${label} — ${preview}` : label
    }
    return label
  }

  // ── 变量 ──
  function variableToken(name: string): string {
    return `{{${name}}}`
  }

  function insertVariable(name: string) {
    if (visualReadOnly.value) return
    const block = selectedBlock.value
    if (!block) return
    block.props.content = (block.props.content || '') + `{{${name}}}`
  }

  // ── 左栏组件与图层共用悬浮背景 ──
  const draggingType = ref<EmailBlockType | null>(null)
  const draggingLayer = ref(false)
  const sidebarHighlight = ref<{ key: string; style: CSSProperties }>()
  const { highlightRef: sidebarHighlightRef, highlightedItems } = useHighlightOverlap(
    () => sidebarHighlight.value?.key
  )
  watch([leftTab, visualReadOnly, workspaceWidth, leftSidebarWidth, draggingLayer], () => {
    sidebarHighlight.value = undefined
  })

  function highlightSidebarItem(key: string, event: PointerEvent) {
    if (event.pointerType === 'touch' || draggingType.value || draggingLayer.value) return
    if (leftTab.value === 'components' && visualReadOnly.value) return
    const item = event.currentTarget as HTMLElement
    highlightedItems.set(key, item)
    sidebarHighlight.value = {
      key,
      style: {
        width: `${item.offsetWidth}px`,
        height: `${item.offsetHeight}px`,
        transform: `translate(${item.offsetLeft}px, ${item.offsetTop}px)`
      }
    }
  }

  function onPaletteDragStart(type: EmailBlockType, e: DragEvent) {
    if (visualReadOnly.value) return
    sidebarHighlight.value = undefined
    draggingType.value = type
    e.dataTransfer?.setData('text/plain', type)
    if (e.dataTransfer) e.dataTransfer.effectAllowed = 'copy'
  }
  function onPaletteDragEnd() {
    draggingType.value = null
  }
  function onCanvasDragOver(e: DragEvent) {
    if (draggingType.value && e.dataTransfer) e.dataTransfer.dropEffect = 'copy'
  }
  function onCanvasDrop() {
    if (draggingType.value) {
      addBlock(draggingType.value)
      draggingType.value = null
    }
  }

  // ── 预览渲染辅助 ──
  function substituteVars(text: string | undefined): string {
    if (!text) return ''
    try {
      return sampleText(text, sendType.value, { ...props.metadata.previewSample })
    } catch {
      return text
    }
  }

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
  const pickerColor = (value: string) =>
    /^(?:#[0-9a-f]{3,8}|rgba?\([0-9.,% ]+\))$/i.test(value) ? value : undefined
  type CodeBlockProps = InstanceType<typeof EmailCodeBlock>['$props']
  function codeLanguage(block: EmailBlock): CodeBlockProps['lang'] {
    return (block.props.lang || 'javascript') as CodeBlockProps['lang']
  }

  function currentWorkspaceWidth() {
    return workspaceWidth.value || workspaceRef.value?.clientWidth || window.innerWidth
  }

  function currentCanvasAvailableWidth() {
    return canvasAvailableWidth.value || readCanvasAvailableWidth()
  }

  function readCanvasAvailableWidth(fallbackWorkspaceWidth = currentWorkspaceWidth()) {
    if (!canvasRef.value) {
      return Math.max(
        0,
        fallbackWorkspaceWidth -
          leftSidebarWidth.value -
          rightSidebarWidth.value -
          RESIZE_HANDLE_TOTAL_WIDTH -
          CANVAS_GUTTER_WIDTH
      )
    }

    const style = window.getComputedStyle(canvasRef.value)
    const paddingLeft = Number.parseFloat(style.paddingLeft) || 0
    const paddingRight = Number.parseFloat(style.paddingRight) || 0
    return Math.max(0, canvasRef.value.clientWidth - paddingLeft - paddingRight)
  }

  function paperWidthForViewport(mode: MailViewport) {
    return PAPER_WIDTHS[mode]
  }

  function effectivePaperWidthForViewport(mode: MailViewport) {
    const paperWidth = paperWidthForViewport(mode)
    if (mode !== 'mobile') return paperWidth

    const availableWidth = currentCanvasAvailableWidth()
    return availableWidth > 0 ? Math.min(paperWidth, availableWidth) : paperWidth
  }

  function requiredCanvasWidth(mode: MailViewport = viewport.value) {
    return effectivePaperWidthForViewport(mode) + CANVAS_GUTTER_WIDTH
  }

  function viewportForWidth(width = currentCanvasAvailableWidth()): MailViewport {
    if (width >= PAPER_WIDTHS.desktop) return 'desktop'
    if (width >= PAPER_WIDTHS.tablet) return 'tablet'
    return 'mobile'
  }

  function isViewportVisible(mode: MailViewport) {
    const current = viewportForWidth()
    if (current === 'desktop') return true
    if (current === 'tablet') return mode === 'tablet' || mode === 'mobile'
    return mode === 'mobile'
  }

  function setViewport(mode: MailViewport) {
    if (!isViewportVisible(mode)) return
    viewport.value = mode
  }

  function normalizeViewportForWidth(forceDefault = false) {
    if (forceDefault || !isViewportVisible(viewport.value)) {
      viewport.value = viewportForWidth()
    }
  }

  function maxSidebarWidth(side: 'left' | 'right', otherWidth?: number) {
    const availableWidth = currentWorkspaceWidth()
    const oppositeWidth =
      otherWidth ?? (side === 'left' ? rightSidebarWidth.value : leftSidebarWidth.value)
    const availableSidebarWidth =
      availableWidth - oppositeWidth - RESIZE_HANDLE_TOTAL_WIDTH - requiredCanvasWidth()
    const configuredMax = side === 'left' ? LEFT_SIDEBAR_MAX_WIDTH : RIGHT_SIDEBAR_MAX_WIDTH
    return Math.max(SIDEBAR_MIN_WIDTH, Math.min(configuredMax, availableSidebarWidth))
  }

  function clamp(value: number, min: number, max: number) {
    return Math.min(Math.max(value, min), max)
  }

  function clampSidebarWidths() {
    normalizeViewportForWidth()
    leftSidebarWidth.value = clamp(
      leftSidebarWidth.value,
      SIDEBAR_MIN_WIDTH,
      maxSidebarWidth('left')
    )
    rightSidebarWidth.value = clamp(
      rightSidebarWidth.value,
      SIDEBAR_MIN_WIDTH,
      maxSidebarWidth('right')
    )
  }

  function startSidebarResize(side: 'left' | 'right', event: PointerEvent) {
    event.preventDefault()
    const startX = event.clientX
    const startWidth = side === 'left' ? leftSidebarWidth.value : rightSidebarWidth.value
    const otherWidth = side === 'left' ? rightSidebarWidth.value : leftSidebarWidth.value

    const onMove = (moveEvent: PointerEvent) => {
      const delta = moveEvent.clientX - startX
      const nextWidth = side === 'left' ? startWidth + delta : startWidth - delta
      if (side === 'left') {
        leftSidebarWidth.value = clamp(
          nextWidth,
          SIDEBAR_MIN_WIDTH,
          maxSidebarWidth('left', otherWidth)
        )
      } else {
        rightSidebarWidth.value = clamp(
          nextWidth,
          SIDEBAR_MIN_WIDTH,
          maxSidebarWidth('right', otherWidth)
        )
      }
    }

    const stop = () => {
      document.removeEventListener('pointermove', onMove)
      document.removeEventListener('pointerup', stop)
      document.body.style.cursor = ''
      document.body.style.userSelect = ''
    }

    document.body.style.cursor = 'col-resize'
    document.body.style.userSelect = 'none'
    document.addEventListener('pointermove', onMove)
    document.addEventListener('pointerup', stop)
  }

  function updateWorkspaceWidth() {
    const nextWorkspaceWidth = workspaceRef.value?.clientWidth || window.innerWidth
    workspaceWidth.value = nextWorkspaceWidth
    canvasAvailableWidth.value = readCanvasAvailableWidth(nextWorkspaceWidth)
    scheduleLayoutMeasurement()
  }

  function updateDeviceSegmentOffset() {
    if (!toolbarRef.value || !paperRef.value) {
      deviceSegmentOffset.value = 0
      return
    }

    const toolbarRect = toolbarRef.value.getBoundingClientRect()
    const paperRect = paperRef.value.getBoundingClientRect()
    const toolbarCenter = toolbarRect.left + toolbarRect.width / 2
    const paperCenter = paperRect.left + paperRect.width / 2
    deviceSegmentOffset.value = Math.round(paperCenter - toolbarCenter)
  }

  function scheduleLayoutMeasurement() {
    if (layoutMeasureFrame) {
      window.cancelAnimationFrame(layoutMeasureFrame)
    }
    layoutMeasureFrame = window.requestAnimationFrame(() => {
      layoutMeasureFrame = 0
      updateDeviceSegmentOffset()
    })
  }

  // ── 保存 ──
  function currentInput() {
    if (!sourceDirty.value) {
      const index = canvasBlocks.value.findIndex((b) => b.error)
      if (index !== -1) {
        selectBlock(blocks.value[index].id)
        canvasRef.value
          ?.querySelectorAll('.mail-editor__node')
          [index]?.scrollIntoView?.({ block: 'nearest' })
        return
      }
    }
    if (!sourceDirty.value && blockSource.value.error) {
      if (rightTab.value === 'source') sourceError.value = blockSource.value.error
      else ElMessage.error(blockSource.value.error)
      return
    }
    const input = exampleInput(sourceDirty.value ? sourceDraft.value : blockSource.value.html)
    validateTemplate(input)
    return input
  }
  async function handleSave() {
    if (props.readOnly || saving.value || applying.value || !drafts.live()) return
    saving.value = true
    try {
      const input = currentInput()
      if (!input) return
      const submitted = snapshot()
      await fetchMailTemplateUpdateContent({ id: props.template.id, content: input.content })
      if (!drafts.live()) return
      initialSnapshot.value = JSON.stringify([input.subject, input.content, ''])
      if (snapshot() === submitted) {
        if (sourceDirty.value) acceptSource(input.content)
        clearEditorState()
      } else persistEditorState()
      ElMessage.success(t('pages.config.mailTemplate.editor.saveSuccess'))
    } catch (err) {
      showIssue(err)
    } finally {
      saving.value = false
    }
  }
  async function openPreview() {
    if (previewPending.value) return
    previewPending.value = true
    try {
      const input = currentInput()
      if (!input) return
      const submitted = snapshot()
      const preview = await prepareExample(input)
      if (drafts.live() && submitted === snapshot()) {
        previewExample.value = preview
        previewVisible.value = true
      }
    } catch (err) {
      showIssue(err)
    } finally {
      previewPending.value = false
    }
  }
  watch(viewport, () => {
    clampSidebarWidths()
    scheduleLayoutMeasurement()
  })

  watch(workspaceWidth, () => {
    clampSidebarWidths()
    scheduleLayoutMeasurement()
  })

  watch(canvasAvailableWidth, (width, oldWidth) => {
    normalizeViewportForWidth(viewportForWidth(width) !== viewportForWidth(oldWidth))
    clampSidebarWidths()
    scheduleLayoutMeasurement()
  })

  onMounted(() => {
    updateWorkspaceWidth()
    if (typeof ResizeObserver !== 'undefined') {
      workspaceResizeObserver = new ResizeObserver(updateWorkspaceWidth)
      if (workspaceRef.value) {
        workspaceResizeObserver.observe(workspaceRef.value)
      }
      if (canvasRef.value) {
        workspaceResizeObserver.observe(canvasRef.value)
      }
      if (toolbarRef.value) {
        workspaceResizeObserver.observe(toolbarRef.value)
      }
      if (paperRef.value) {
        workspaceResizeObserver.observe(paperRef.value)
      }
    }
    window.addEventListener('resize', updateWorkspaceWidth)
    normalizeViewportForWidth(!restoredViewport)
    clampSidebarWidths()
  })

  onBeforeUnmount(() => {
    workspaceResizeObserver?.disconnect()
    if (layoutMeasureFrame) {
      window.cancelAnimationFrame(layoutMeasureFrame)
    }
    window.removeEventListener('resize', updateWorkspaceWidth)
    document.body.style.cursor = ''
    document.body.style.userSelect = ''
  })

  defineExpose({
    hasUnsavedChanges: () => hasUnsavedChanges.value,
    clearEditorState: () => {
      clearEditorState()
      drafts.close()
    }
  })

  // ── 对齐图标（内联 SVG 渲染函数） ──
  const PhonePreviewIcon = defineDeviceIcon('PhonePreviewIcon', [
    {
      d: 'M8 3.5h8a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2z'
    },
    { d: 'M9.5 6.5h5' },
    { d: 'M12 17.5h.01' }
  ])

  function defineDeviceIcon(name: string, paths: { d: string }[]) {
    return defineComponent({
      name,
      render() {
        return h(
          'svg',
          {
            viewBox: '0 0 24 24',
            width: '1em',
            height: '1em',
            fill: 'none',
            stroke: 'currentColor',
            'stroke-width': 1.8,
            'stroke-linecap': 'round',
            'stroke-linejoin': 'round'
          },
          paths.map((path) => h('path', path))
        )
      }
    })
  }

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
  $border: var(--el-border-color-lighter);

  .mail-editor {
    display: flex;
    flex-direction: column;
    height: 100%;
    min-height: 0;
    overflow: hidden;
    background: var(--el-bg-color);
    border-radius: var(--el-border-radius-base);

    // ══ 工具栏 ══
    &__toolbar {
      display: grid;
      flex-shrink: 0;
      grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
      gap: 12px;
      align-items: center;
      height: 52px;
      padding: 0 14px;
      background: var(--el-bg-color);
      border-bottom: 1px solid $border;
    }

    &__toolbar-group {
      display: flex;
      gap: 10px;
      align-items: center;
      min-width: 0;
    }

    &__toolbar-left {
      justify-content: flex-start;
    }

    &__toolbar-center {
      justify-content: center;
    }

    &__toolbar-right {
      justify-content: flex-end;
    }

    &__action-btn {
      min-width: 92px;
      height: 32px;
    }

    &__back {
      font-weight: 500;
    }

    &__divider-v {
      width: 1px;
      height: 20px;
      background: $border;
    }

    &__title {
      min-width: 0;
      overflow: hidden;
      font-size: 14px;
      font-weight: 600;
      color: var(--el-text-color-primary);
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    // 设备预览切换
    &__segment {
      display: flex;
      gap: 8px;
      align-items: center;
      transition: transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);
    }

    &__segment-btn {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 32px;
      height: 32px;
      padding: 0;
      font-size: 16px;
      color: var(--el-text-color-regular);
      cursor: pointer;
      background: transparent;
      border: none;
      border-radius: 5px;
      transition:
        color 0.2s cubic-bezier(0.22, 1, 0.36, 1),
        background-color 0.2s cubic-bezier(0.22, 1, 0.36, 1);

      &:hover {
        color: var(--el-color-primary);
        background: var(--el-fill-color-lighter);
      }

      &.is-active {
        color: var(--el-color-primary);
        background: transparent;
      }
    }

    // ══ 工作区三栏 ══
    &__workspace {
      display: flex;
      flex: 1;
      min-height: 0;
    }

    &__resize-handle {
      position: relative;
      z-index: 2;
      flex-shrink: 0;
      width: 6px;
      cursor: col-resize;
      background: transparent;
      transition: background-color 0.16s ease;

      &::before {
        position: absolute;
        top: 0;
        bottom: 0;
        left: 2px;
        width: 1px;
        content: '';
        background: transparent;
        transition: background-color 0.16s ease;
      }

      &:hover {
        background: var(--el-fill-color-lighter);

        &::before {
          background: var(--el-color-primary-light-5);
        }
      }
    }

    &__sidebar {
      display: flex;
      flex-direction: column;
      flex-shrink: 0;
      min-height: 0;
      overflow: hidden;
      background: var(--el-bg-color);

      &--left {
        width: 248px;
        border-right: 1px solid $border;
      }

      &--right {
        width: 340px;
        border-left: 1px solid $border;
      }
    }

    &__left-tabs {
      display: flex;
      flex-shrink: 0;
      border-bottom: 1px solid $border;
    }

    &__left-tab {
      flex: 1;
      padding: 11px 0;
      font-size: 13px;
      font-weight: 500;
      color: var(--el-text-color-regular);
      cursor: pointer;
      background: transparent;
      border: none;
      border-bottom: 2px solid transparent;
      transition:
        color 0.2s cubic-bezier(0.22, 1, 0.36, 1),
        border-color 0.2s cubic-bezier(0.22, 1, 0.36, 1),
        background-color 0.2s cubic-bezier(0.22, 1, 0.36, 1);

      &:hover {
        color: var(--el-color-primary);
        background: var(--el-fill-color-lighter);
      }

      &.is-active {
        color: var(--el-color-primary);
        background: transparent;
        border-bottom-color: var(--el-color-primary);
      }
    }

    &__left-panel,
    &__layers {
      position: relative;
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      isolation: isolate;
    }

    &__left-panel {
      display: flex;
      flex-direction: column;
    }

    &__pane {
      display: flex;
      flex-direction: column;
      border-bottom: 1px solid $border;

      &--grow {
        flex: 1;
        min-height: 0;
        border-bottom: none;
      }

      &--layers {
        flex: 1;
        min-height: 0;
        border-bottom: none;
      }
    }

    &__pane-head {
      padding: 10px 14px 8px;
      font-size: 12px;
      font-weight: 600;
      color: var(--el-text-color-secondary);
      text-transform: uppercase;
      letter-spacing: 0.4px;
    }

    // 组件调色板
    &__palette {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 8px;
      padding: 0 12px 14px;
    }

    &__sidebar-highlight {
      position: absolute;
      top: 0;
      left: 0;
      z-index: -1;
      pointer-events: none;
      background: var(--el-color-primary-light-9);
      border-radius: 8px;

      @include highlightSlide();
    }

    &__palette-item,
    &__layer {
      @include highlightItemColor();
    }

    &__palette-item {
      display: flex;
      flex-direction: column;
      gap: 6px;
      align-items: center;
      padding: 12px 6px;
      cursor: grab;
      background: transparent;
      border: 1px solid $border;
      border-radius: 8px;

      &:enabled:focus-visible {
        color: var(--el-color-primary);
      }

      &:focus-visible {
        outline: 2px solid var(--el-color-primary-light-5);
        outline-offset: 2px;
      }

      &:active {
        cursor: grabbing;
      }
    }

    &__palette-icon {
      display: flex;
      font-size: 18px;
    }

    &__palette-label {
      font-size: 12px;
      color: inherit;
    }

    // 图层列表
    &__layers {
      padding: 0 8px 8px;

      .mail-editor__sidebar-highlight {
        background: var(--el-fill-color-light);
        border-radius: 6px;
      }
    }

    &__layers-empty {
      padding: 20px 12px;
      font-size: 12px;
      color: var(--el-text-color-placeholder);
      text-align: center;
    }

    &__layer-list {
      display: flex;
      flex-direction: column;
      gap: 2px;
    }

    &__layer {
      display: flex;
      gap: 8px;
      align-items: center;
      padding: 7px 8px;
      font-size: 13px;
      color: var(--el-text-color-regular);
      cursor: pointer;
      border-radius: 6px;

      &:hover .mail-editor__layer-del {
        opacity: 1;
      }

      &.is-selected {
        color: var(--el-color-primary);
        background: var(--el-color-primary-light-9);
      }
    }

    &__layer-drag {
      display: flex;
      color: var(--el-text-color-placeholder);
      cursor: grab;

      &:active {
        cursor: grabbing;
      }
    }

    &__layer-icon {
      display: flex;
      font-size: 14px;
    }

    &__layer-label {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    &__layer-del {
      font-size: 13px;
      color: var(--el-text-color-placeholder);
      opacity: 0;
      transition: all 0.14s;

      &:hover {
        color: var(--el-color-danger);
      }
    }

    // ══ 画布 ══
    &__canvas {
      flex: 1;
      min-width: 0;
      padding: 24px;
      overflow: auto;
      background: var(--el-fill-color);
      background-image: radial-gradient(var(--el-border-color) 1px, transparent 0);
      background-size: 18px 18px;

      &::-webkit-scrollbar {
        height: 8px !important;
      }
    }

    &__paper-stage {
      box-sizing: border-box;
      display: flex;
      justify-content: center;
      width: 100%;
    }

    &__paper {
      box-sizing: border-box;
      width: 640px;
      margin: 0;
      overflow: hidden;
      background: #fff;
      border-radius: 10px;
      box-shadow: 0 4px 24px rgb(0 0 0 / 10%);
      transition: width 0.32s cubic-bezier(0.22, 1, 0.36, 1);

      &.is-desktop {
        width: 640px;
      }

      &.is-tablet {
        width: 520px;
      }

      &.is-mobile {
        width: 380px;
      }
    }

    &__mail-head {
      padding: 14px 20px;
      background: #f9fafb;
      border-bottom: 1px solid #eef0f2;
    }

    &__mail-subject {
      font-size: 15px;
      font-weight: 600;
      color: #111827;
    }

    &__mail-from {
      margin-top: 3px;
      font-size: 12px;
      color: #9ca3af;
    }

    &__mail-body {
      padding: 12px 20px 28px;
      container-type: inline-size;
    }

    &__empty {
      display: flex;
      flex-direction: column;
      gap: 10px;
      align-items: center;
      justify-content: center;
      min-height: 220px;
      color: #9ca3af;
      text-align: center;
    }

    &__empty-icon {
      font-size: 32px;
      color: #cbd5e1;
    }

    // 画布上的区块节点
    &__node {
      position: relative;
      padding: 2px;
      cursor: pointer;
      border: 1px dashed transparent;
      border-radius: 6px;
      transition: border-color 0.14s;

      &:hover {
        border-color: var(--el-color-primary-light-5);
      }

      &.is-selected {
        border-color: var(--el-color-primary);
        border-style: solid;
      }

      // 中和 @vue-email 组件外层 table 的默认间距
      :deep(table) {
        width: 100%;
      }
    }

    &__node-tools {
      --node-action-size: 28px;

      position: absolute;
      top: 0;
      right: 8px;
      z-index: 5;
      display: flex;
      gap: 8px;
      align-items: center;
      max-width: calc(100% - 16px);
      transform: translateY(-50%);

      @media (any-pointer: coarse) {
        --node-action-size: 36px;
      }

      @container (width < 280px) {
        right: -16px;
        max-width: calc(100% + 32px);
      }
    }

    &__node-badge {
      padding: 0 7px;
      overflow: hidden;
      font-size: 12px;
      font-weight: 500;
      line-height: var(--node-action-size);
      color: #fff;
      text-overflow: ellipsis;
      white-space: nowrap;
      background: var(--el-color-primary);
      border-radius: 4px;
      box-shadow: 0 1px 3px rgb(0 0 0 / 15%);
    }

    @container (width < 220px) {
      &__node-badge:not(:only-child) {
        display: none;
      }
    }

    &__node-actions {
      display: flex;
      flex: none;
      gap: 8px;
      max-width: 100%;
      padding: 2px 4px;
      background: var(--el-bg-color);
      border: 1px solid $border;
      border-radius: 6px;
      box-shadow: 0 2px 8px rgb(0 0 0 / 10%);

      button {
        position: relative;
        display: grid;
        place-items: center;
        width: var(--node-action-size);
        height: var(--node-action-size);
        padding: 0;
        font-size: 14px;
        color: var(--el-text-color-regular);
        cursor: pointer;
        background: transparent;
        border: none;
        border-radius: 4px;
        transition:
          color 0.14s,
          background-color 0.14s;

        // 扩大命中区，不增加浮层高度或挤占相邻按钮。
        &::after {
          position: absolute;
          inset: -4px;
          content: '';
        }

        &:enabled:is(:hover, :focus-visible) {
          color: var(--el-color-primary);
          background: var(--el-fill-color);

          &.mail-editor__node-danger {
            color: var(--el-color-danger);
            background: var(--el-color-danger-light-9);
          }
        }

        &:disabled {
          color: var(--el-text-color-placeholder);
          cursor: not-allowed;
          opacity: 0.4;
        }
      }
    }

    // ══ 右栏 tabs ══
    &__tabs {
      display: flex;
      flex-shrink: 0;
      border-bottom: 1px solid $border;
    }

    &__tab {
      flex: 1;
      padding: 11px 0;
      font-size: 13px;
      font-weight: 500;
      color: var(--el-text-color-regular);
      cursor: pointer;
      background: transparent;
      border: none;
      border-bottom: 2px solid transparent;
      transition:
        color 0.2s cubic-bezier(0.22, 1, 0.36, 1),
        border-color 0.2s cubic-bezier(0.22, 1, 0.36, 1),
        background-color 0.2s cubic-bezier(0.22, 1, 0.36, 1);

      &:hover {
        color: var(--el-color-primary);
        background: var(--el-fill-color-lighter);
      }

      &.is-active {
        color: var(--el-color-primary);
        border-bottom-color: var(--el-color-primary);
      }
    }

    &__panel-scroll {
      flex: 1;
      min-height: 0;
      overflow-y: auto;
    }

    &__placeholder {
      display: flex;
      flex-direction: column;
      gap: 10px;
      align-items: center;
      justify-content: center;
      padding: 48px 24px;
      color: var(--el-text-color-placeholder);
      text-align: center;
    }

    &__placeholder-icon {
      font-size: 28px;
      color: var(--el-text-color-disabled);
    }

    // 属性组
    &__group {
      padding: 14px 14px 6px;
      border-bottom: 1px solid $border;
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

    // 源码
    &__source-panel {
      display: flex;
      flex: 1;
      flex-direction: column;
      min-height: 0;
      overflow: hidden;
    }

    &__source-actions {
      flex-shrink: 0;
      padding: 10px 14px;
      border-bottom: 1px solid $border;
    }

    &__source-textarea {
      display: block;
      flex: 1;
      width: calc(100% - 28px);
      min-height: 48px;
      padding: 10px 12px;
      margin: 12px 14px 8px;
      overflow: auto;
      font-family: 'JetBrains Mono', 'Fira Code', Menlo, Consolas, monospace;
      font-size: 12px;
      line-height: 1.7;
      color: var(--el-text-color-primary);
      word-break: break-word;
      white-space: pre-wrap;
      resize: none;
      background: var(--el-bg-color);
      border: 1px solid var(--el-border-color);
      border-radius: 6px;
      outline: none;
      transition:
        border-color 0.2s cubic-bezier(0.22, 1, 0.36, 1),
        box-shadow 0.2s cubic-bezier(0.22, 1, 0.36, 1);

      &:focus {
        border-color: var(--el-color-primary);
        box-shadow: 0 0 0 1px var(--el-color-primary-light-7);
      }
    }

    &__source-error {
      flex-shrink: 0;
      padding: 0 14px 12px;
      font-size: 12px;
      line-height: 1.5;
      color: var(--el-color-danger);
    }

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

    // Template lists keep browser defaults rather than the application's list reset.
    // Authored inline margins and padding still take precedence.
    &__passive {
      :deep(ol),
      :deep(ul) {
        padding: revert;
        margin: revert;
        list-style: revert;
      }
    }

    // markdown 块（画布内）—— 邮件正文固定浅色观感
    &__markdown {
      margin: 16px 0;
      color: #374151;

      :deep(a) {
        color: #2563eb;
      }

      :deep(code) {
        font-family: SFMono-Regular, Menlo, Consolas, monospace;
      }
    }

    &__input-mono :deep(.el-textarea__inner) {
      font-family: 'JetBrains Mono', 'Fira Code', Menlo, Consolas, monospace;
      font-size: 12.5px;
      line-height: 1.6;
    }

    // ══ 响应式 ══
    @media (width <= 860px) {
      height: auto;

      &__toolbar {
        grid-template-columns: 1fr;
        height: auto;
        min-height: 52px;
        padding: 8px;
      }

      &__toolbar-left,
      &__toolbar-center,
      &__toolbar-right {
        justify-content: center;
      }

      &__toolbar-left {
        justify-content: flex-start;
      }

      &__toolbar-right {
        .mail-editor__divider-v {
          display: none;
        }
      }

      &__workspace {
        flex-direction: column;
      }

      &__sidebar--left,
      &__sidebar--right {
        width: 100% !important;
        border: none;
        border-bottom: 1px solid $border;
      }

      &__resize-handle {
        display: none;
      }

      &__palette {
        grid-template-columns: repeat(3, 1fr);
      }

      &__canvas {
        min-height: 360px;
        overflow: auto;
      }

      &__source-panel {
        flex: none;
        height: clamp(360px, 64vh, 560px);
      }

      &__source-textarea {
        min-height: 0;
      }
    }
  }

  /*
 * 暗色模式：仅画布"背景"随主题，邮件"纸张"始终保持浅色。
 * 原因：邮件正文颜色是固定值（如 #374151），收件方收到的也是浅底邮件，
 * 编辑器应忠实呈现真实观感，故纸张不跟随暗色（与 easy-email 一致）。
 */
</style>
