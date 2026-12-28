<template>
  <div class="login-left-view">
    <div
      v-if="values.showDecorations !== 'false'"
      class="geometric-decorations"
      aria-hidden="true"
    ></div>
    <div class="text-wrap">
      <FreesiaLogo
        :brand="values"
        :language="language"
        :dark="preview?.dark"
        class="logo"
        size="1.547em"
      />
      <h1 class="title" :class="{ compact: title.length > 32 }" data-language-static>{{
        title
      }}</h1>
      <p v-if="values.showSubtitle !== 'false'" class="subtitle">
        {{
          brandText('subtitle', values, language) ||
          t('login.leftView.subTitle', {}, { locale: language })
        }}
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { brandText, loginTitle, published } from '@/config/product'
  import type { LoginPreview } from './preview'

  const props = defineProps<{ preview?: LoginPreview }>()
  const { t, locale } = useI18n()
  const values = computed(() => props.preview?.values ?? published.value)
  const language = computed(() => props.preview?.language ?? locale.value)
  const title = computed(() => loginTitle(values.value, language.value))
</script>

<style scoped lang="scss">
  .login-left-view {
    --paper: #f9fafb;
    --ink: #211f36;
    --caption: #615f76;
    --grid: rgb(105 87 175 / 9.5%);
    --light: url('@imgs/login/dawn.webp');

    position: relative;
    display: grid;
    grid-template: minmax(0, 1fr) / minmax(0, 1fr);
    place-items: center;
    width: min(62vw, 100vw - 520px);
    overflow: hidden;
    background: var(--paper);
    container-type: size;

    @media (width < 1180px) {
      display: none;
    }
  }

  .dark .login-left-view {
    --paper: #0c0b12;
    --ink: #f7f6ff;
    --caption: #b6b4c7;
    --grid: rgb(205 194 255 / 7.3%);
    --light: url('@imgs/login/moonlight.webp');
  }

  .text-wrap {
    position: relative;
    z-index: 1;
    width: min(85%, 800px);
    max-height: calc(100% - 48px);
    overflow-y: auto;
    font-size: clamp(42px, min(3.95vw, 7vh), 58px);
    color: var(--caption);
    text-align: center;
    text-wrap: balance;
    overflow-wrap: anywhere;
    // Keep the top inset when custom titles or subtitles wrap onto many lines.
    transform: translateY(max(-10%, 50% - 50cqh + 24px));
  }

  .logo {
    margin: 0 auto 0.06em;
  }

  .title {
    font-size: 1em;
    font-weight: 400;
    line-height: 1.2;
    color: var(--ink);
    letter-spacing: 0.003em;
    word-spacing: 0.02em;
  }

  .title.compact {
    font-size: clamp(26px, 2vw, 30px);
  }

  .title:has(+ .subtitle) {
    margin-bottom: 0.32em;
  }

  .subtitle {
    font-size: clamp(15px, 1.23vw, 18px);
    line-height: 1.75;
    letter-spacing: 0.025em;
  }

  .geometric-decorations {
    position: absolute;
    inset: 0;
    overflow: hidden;
    color: var(--el-color-primary);
    pointer-events: none;
    container-type: size;
    mask-image: linear-gradient(to right, black 71%, transparent);

    &::before,
    &::after {
      position: absolute;
      inset: 0;
      content: '';
    }

    // Both light maps share a square frame with 5% bleed around the source.
    &::before {
      inset: -5cqmax auto auto -5cqmax;
      width: 110cqmax;
      aspect-ratio: 1;
      background: var(--light) center / cover;
      transform-origin: 4.545% 4.545%;

      @media (prefers-reduced-motion: no-preference) {
        animation: sunlight 8s ease-in-out infinite alternate;
      }
    }

    &::after {
      background:
        linear-gradient(90deg, var(--grid) 1px, transparent 1px) center / 7cqmin 7cqmin,
        linear-gradient(var(--grid) 1px, transparent 1px) center / 7cqmin 7cqmin,
        radial-gradient(ellipse at center, rgb(from currentcolor r g b / 5%), transparent 68%);
      mask-image: radial-gradient(ellipse 55% 53% at 50% 47%, black 13%, #000c 47%, transparent);
    }
  }

  @keyframes sunlight {
    from {
      transform: rotate(-1.1deg);
    }

    to {
      transform: rotate(1.1deg);
    }
  }
</style>
