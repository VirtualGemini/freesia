<template>
  <div class="login-left-view">
    <div class="logo">
      <FreesiaLogo
        :brand="preview?.values"
        :language="preview?.language"
        :dark="preview?.dark"
        class="icon"
        size="46"
      />
      <h1 class="title truncate" data-language-static>{{
        brandText('system', preview?.values, preview?.language)
      }}</h1>
    </div>

    <div
      v-if="(preview?.values ?? published).showDecorations !== 'false'"
      class="geometric-decorations"
    >
      <div class="petals" aria-hidden="true"></div>
      <div class="petals upper" aria-hidden="true"></div>
      <button
        type="button"
        class="circle-top-right"
        :aria-label="
          t(
            (preview?.dark ?? settings.isDark) ? 'brand.light' : 'brand.dark',
            {},
            { locale: preview?.language ?? locale }
          )
        "
        @click="(preview?.toggleTheme ?? themeAnimation)()"
      ></button>
    </div>

    <div class="text-wrap">
      <h1>
        {{
          brandText('headline', preview?.values, preview?.language) ||
          t('login.leftView.title', {}, { locale: preview?.language ?? locale })
        }}
      </h1>
      <p>
        {{
          brandText('subtitle', preview?.values, preview?.language) ||
          t('login.leftView.subTitle', {}, { locale: preview?.language ?? locale })
        }}
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { brandText, published } from '@/config/product'
  import { useSettingStore } from '@/store/modules/setting'
  import { themeAnimation } from '@/utils/ui/animation'
  import type { LoginPreview } from './preview'

  defineProps<{ preview?: LoginPreview }>()
  const { t, locale } = useI18n()
  const settings = useSettingStore()
</script>

<style scoped lang="scss">
  .login-left-view {
    position: relative;
    display: grid;
    grid-template: minmax(0, 1fr) / minmax(0, 1fr);
    place-items: center;
    width: min(62vw, 100vw - 520px);
    overflow: hidden;
    background: color-mix(in srgb, var(--el-color-primary) 5%, var(--default-box-color));

    @media (width <= 1180px) {
      display: none;
    }
  }

  .logo {
    position: absolute;
    top: 20px;
    left: 24px;
    z-index: 1;
    display: flex;
    gap: 8px;
    align-items: center;
    max-width: 72%;

    .title {
      font-size: 20px;
      font-weight: 500;
    }
  }

  .text-wrap {
    position: relative;
    width: 86%;
    max-height: calc(100% - 200px);
    overflow-y: auto;
    text-align: center;
    text-wrap: balance;
    overflow-wrap: anywhere;

    h1 {
      font-size: clamp(28px, 2.65vw, min(5vh, 54px));
      font-weight: 600;
      line-height: 1.35;
      color: var(--freesia-gray-900);
    }

    p {
      margin-top: 18px;
      font-size: clamp(16px, 1.15vw, min(2.4vh, 22px));
      line-height: 1.75;
      color: var(--freesia-gray-700);
    }
  }

  .geometric-decorations {
    position: absolute;
    inset: 0;
    color: var(--el-color-primary);
    background:
      radial-gradient(ellipse at 5% 95%, rgb(from currentcolor r g b / 22%), transparent 45%),
      radial-gradient(ellipse at 96% 0%, rgb(from currentcolor r g b / 18%), transparent 42%);
  }

  .petals {
    position: absolute;
    bottom: 0;
    left: 0;
    width: min(100%, 138vh);
    height: 40%;
    pointer-events: none;
    mask-image: linear-gradient(to right, black 45%, transparent);

    &.upper {
      inset: 0 0 auto auto;
      width: min(82%, 110vh);
      height: 35%;
      opacity: 0.8;
      transform: rotate(180deg);
    }

    &::before,
    &::after {
      position: absolute;
      bottom: -65%;
      left: -28%;
      width: 125%;
      height: 117%;
      content: '';
      background: linear-gradient(155deg, rgb(from currentcolor r g b / 50%), transparent 63%);
      border: 1px solid rgb(255 255 255 / 55%);
      border-radius: 50%;
      box-shadow: inset 0 8px 36px rgb(255 255 255 / 28%);
      transform: rotate(-16deg);
    }

    &::after {
      bottom: -46%;
      left: -48%;
      background: linear-gradient(140deg, transparent 45%, rgb(from currentcolor r g b / 28%));
      transform: rotate(24deg);
    }
  }

  .circle-top-right {
    position: absolute;
    top: 6%;
    right: 10%;
    width: 42px;
    aspect-ratio: 1;
    cursor: pointer;
    background: linear-gradient(135deg, white, rgb(255 255 255 / 25%));
    border: 1px solid rgb(255 255 255 / 70%);
    border-radius: 50%;
    box-shadow: 0 0 34px rgb(255 255 255 / 80%);

    @media (prefers-reduced-motion: no-preference) {
      transition: scale 0.25s;
    }

    &:hover {
      scale: 1.08;
    }
  }

  .dark {
    .petals {
      opacity: 0.46;

      &::before,
      &::after {
        border-color: rgb(from currentcolor r g b / 50%);
        box-shadow: inset 0 8px 36px rgb(from currentcolor r g b / 25%);
      }
    }

    .circle-top-right {
      background: transparent;
      border: 0;
      box-shadow: inset 10px -5px 1px #fff;
    }
  }
</style>
