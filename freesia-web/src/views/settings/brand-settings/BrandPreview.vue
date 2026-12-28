<template>
  <ElDialog
    v-model="visible"
    :title="t('brand.preview')"
    width="min(940px,94vw)"
    align-center
    append-to-body
  >
    <div class="flex flex-wrap items-center justify-center gap-4 mb-4">
      <ViewportSwitch v-model="device" :widths="widths" />
      <ElSwitch v-model="dark" :active-text="t('brand.dark')" :inactive-text="t('brand.light')" />
    </div>
    <div
      class="frame"
      :class="{ night: dark }"
      :style="{ width: widths[device] + 'px', '--accent': accent }"
    >
      <div class="bar">
        <img :src="brandImage('favicon', false, draft) || logo" alt="" />
        <span class="truncate">{{ text('title') || text('system') }}</span>
      </div>
      <div class="screen">
        <div
          v-if="device === 'desktop'"
          class="art"
          :class="{ decorated: draft.showDecorations !== 'false' }"
        >
          <img
            v-if="draft.showIllustration !== 'false'"
            :src="brandImage('illustration', dark, draft) || loginIcon"
            alt=""
          />
          <strong>{{ text('headline') || t('login.leftView.title') }}</strong>
          <small>{{ text('subtitle') || t('login.leftView.subTitle') }}</small>
        </div>
        <div class="credentials">
          <div class="flex items-center gap-2">
            <img :src="logo" :alt="text('product')" class="size-8 object-contain" />
            <strong>{{ text('system') }}</strong>
          </div>
          <h3 class="text-lg mt-5">{{ t('login.title') }}</h3>
          <div class="field">{{ t('login.placeholder.username') }}</div>
          <div class="field">{{ t('login.placeholder.password') }}</div>
          <div class="sign-in">{{ t('login.btnText') }}</div>
        </div>
      </div>
      <BrandFooter :draft="draft" />
    </div>
  </ElDialog>
</template>
<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { brandImage, brandText, type BrandValues } from '@/config/product'
  import { useSettingStore } from '@/store/modules/setting'
  import loginIcon from '@imgs/svg/login_icon.svg'
  import { colors } from './draft'
  const visible = defineModel<boolean>({ required: true })
  const props = defineProps<{ draft: BrandValues }>()
  const { t } = useI18n()
  const widths = { desktop: 860, tablet: 600, mobile: 360 }
  const device = ref<keyof typeof widths>('desktop')
  const dark = ref(useSettingStore().isDark)
  const logo = computed(() => brandImage('logo', dark.value, props.draft))
  const accent = computed(() =>
    dark.value
      ? props.draft.darkColor || colors.darkColor
      : props.draft.lightColor || colors.lightColor
  )
  const text = (key: string) => brandText(key, props.draft)
</script>
<style scoped lang="scss">
  .frame {
    --surface: #fff;
    --ink: #242735;

    max-width: 100%;
    max-height: 62vh;
    margin: auto;
    overflow: auto;
    color: var(--ink);
    overflow-wrap: anywhere;
    background: var(--surface);
    border: 1px solid var(--el-border-color);
    border-radius: var(--el-border-radius-base);

    @media (prefers-reduced-motion: no-preference) {
      transition: width 0.28s cubic-bezier(0.22, 1, 0.36, 1);
    }

    &.night {
      --surface: #17181c;
      --ink: #eee;
    }
  }

  .bar {
    display: flex;
    gap: 8px;
    align-items: center;
    padding: 8px 12px;
    font-size: 12px;
    background: color-mix(in srgb, var(--ink) 6%, transparent);
  }

  .bar img {
    width: 16px;
    height: 16px;
    object-fit: contain;
  }

  .screen {
    display: flex;
    min-height: 340px;
  }

  .art,
  .credentials {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 12px;
    justify-content: center;
    min-width: 0;
    padding: 24px;
  }

  .art {
    align-items: center;
    text-align: center;
    background: color-mix(in srgb, var(--accent) 10%, var(--surface));
  }

  .art img {
    width: 70%;
    height: 150px;
    object-fit: contain;
  }

  .decorated {
    background-image: radial-gradient(
      circle at 95% 9%,
      color-mix(in srgb, var(--accent) 25%, transparent) 12%,
      transparent 12.3%
    );
  }

  .credentials {
    max-width: 340px;
    margin: auto;
  }

  .field,
  .sign-in {
    padding: 10px;
    font-size: 12px;
    border: 1px solid var(--el-border-color);
    border-radius: var(--el-border-radius-base);
  }

  .field {
    opacity: 0.65;
  }

  .sign-in {
    color: var(--surface);
    text-align: center;
    background: var(--accent);
    border: 0;
  }
</style>
