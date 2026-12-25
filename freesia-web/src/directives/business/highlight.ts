/**
 * v-highlight 代码高亮指令
 *
 * 为代码块提供语法高亮、行号显示和一键复制功能。
 * 基于 highlight.js 实现，支持多种编程语言的语法高亮。
 *
 * ## 主要功能
 *
 * - 语法高亮 - 使用 highlight.js 自动识别并高亮代码
 * - 行号显示 - 自动为每行代码添加行号
 * - 一键复制 - 提供复制按钮，点击即可复制代码（自动过滤行号）
 * - 性能优化 - 批量处理代码块，避免阻塞渲染
 * - 动态监听 - 使用 MutationObserver 监听新增代码块
 * - 防重复处理 - 自动标记已处理的代码块，避免重复处理
 *
 * ## 使用示例
 *
 * ```vue
 * <template>
 *   <!-- 基础用法 -->
 *   <div v-highlight v-html="codeContent"></div>
 *
 *   <!-- 配合 Markdown 渲染 -->
 *   <div v-highlight>
 *     <pre><code class="language-javascript">
 *       const hello = 'world';
 *       console.log(hello);
 *     </code></pre>
 *   </div>
 * </template>
 * ```
 *
 * ## 性能优化
 *
 * - 批量处理：每次处理 10 个代码块，避免长时间阻塞
 * - 延迟处理：使用 requestAnimationFrame 分批处理
 * - 按需加载：加载失败时保留原文，网络恢复或内容更新时重试
 * - 智能监听：只在有新代码块时才触发处理
 *
 * @module directives/highlight
 */

import { $t } from '@/locales'
import type { App, Directive } from 'vue'
import type { HLJSApi } from 'highlight.js'
import { logger } from '@/utils/sys/logger'

export type HighlightDirective = Directive<HTMLElement>

// 插入行号
function insertLineNumbers(block: HTMLElement) {
  const lines = block.innerHTML.split('\n')
  const numberedLines = lines
    .map((line, index) => {
      return `<span class="line-number">${index + 1}</span> ${line}`
    })
    .join('\n')
  block.innerHTML = numberedLines
}

// 添加复制按钮：调整 DOM 结构，将代码部分包裹在 .code-wrapper 内
function addCopyButton(block: HTMLElement) {
  const copyButton = document.createElement('i')
  copyButton.className = 'copy-button'
  copyButton.innerHTML =
    '<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24"><path fill="currentColor" d="M7 6V3a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-3v3c0 .552-.45 1-1.007 1H4.007A1 1 0 0 1 3 21l.003-14c0-.552.45-1 1.006-1zM5.002 8L5 20h10V8zM9 6h8v10h2V4H9z"/></svg>'
  copyButton.onclick = () => {
    // 过滤掉行号，只复制代码内容
    const codeContent = block.innerText.replace(/^\d+\s+/gm, '')
    navigator.clipboard.writeText(codeContent).then(() => {
      ElMessage.success($t('common.copied'))
    })
  }

  const preElement = block.parentElement
  if (preElement) {
    // 如果代码块还没有被包裹，则创建包裹容器
    if (!block.parentElement.classList.contains('code-wrapper')) {
      const codeWrapper = document.createElement('div')
      codeWrapper.className = 'code-wrapper'
      preElement.replaceChild(codeWrapper, block)
      codeWrapper.appendChild(block)
    }
    // 将复制按钮添加到 pre 元素（而非 codeWrapper 内），这样它不会随滚动条滚动
    preElement.appendChild(copyButton)
  }
}

// 检查代码块是否已经被处理过
function isBlockProcessed(block: HTMLElement): boolean {
  return (
    block.hasAttribute('data-highlighted') ||
    !!block.querySelector('.line-number') ||
    !!block.parentElement?.querySelector('.copy-button')
  )
}

function processBlock(block: HTMLElement, hljs: HLJSApi) {
  try {
    hljs.highlightElement(block)
    insertLineNumbers(block)
    addCopyButton(block)
    block.dataset.highlighted = 'true'
  } catch (error) {
    logger.warn('highlight', error)
  }
}

function pendingBlocks(el: HTMLElement) {
  return Array.from(el.querySelectorAll<HTMLElement>('pre code')).filter(
    (block) => !isBlockProcessed(block)
  )
}

function observeBlocks(el: HTMLElement, load: () => Promise<HLJSApi>) {
  let stopped = false
  let loading = false
  let highlighter: HLJSApi | undefined
  let frame: number | undefined

  async function refresh() {
    if (stopped || loading) return
    let blocks = pendingBlocks(el)
    if (!blocks.length) return
    if (!highlighter) {
      loading = true
      try {
        highlighter = await load()
      } catch (error) {
        // Leave the original text intact. Vite still emits preloadError for the update prompt.
        logger.warn('highlight', error)
        return
      } finally {
        loading = false
      }
      if (stopped) return

      // v-html may have replaced the whole subtree while the chunk was loading.
      blocks = pendingBlocks(el)
    }
    const hljs = highlighter
    let index = 0
    function batch() {
      const end = Math.min(index + 10, blocks.length)
      while (index < end) {
        const block = blocks[index++]
        if (el.contains(block) && !isBlockProcessed(block)) processBlock(block, hljs)
      }
      frame = index < blocks.length ? requestAnimationFrame(batch) : undefined
    }
    if (frame !== undefined) cancelAnimationFrame(frame)
    batch()
  }

  const observer = new MutationObserver((records) => {
    for (const record of records) {
      for (const node of Array.from(record.addedNodes)) {
        if (
          node instanceof Element &&
          ((node.matches('pre code') && !node.hasAttribute('data-highlighted')) ||
            node.querySelector('pre code:not([data-highlighted])'))
        ) {
          void refresh()
          return
        }
      }
    }
  })
  observer.observe(el, { childList: true, subtree: true })
  window.addEventListener('online', refresh)
  void refresh()

  return {
    refresh,
    stop() {
      stopped = true
      observer.disconnect()
      window.removeEventListener('online', refresh)
      if (frame !== undefined) cancelAnimationFrame(frame)
    }
  }
}

export function setupHighlightDirective(
  app: App,
  load = async () => (await import('highlight.js')).default
) {
  const observers = new WeakMap<HTMLElement, ReturnType<typeof observeBlocks>>()
  const directive: HighlightDirective = {
    mounted(el) {
      observers.set(el, observeBlocks(el, load))
    },
    updated(el) {
      void observers.get(el)?.refresh()
    },
    unmounted(el) {
      observers.get(el)?.stop()
      observers.delete(el)
    }
  }
  app.directive('highlight', directive)
}
