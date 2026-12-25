<h1 align="center" id="top">Freesia Web</h1>
<p align="center">The Vue 3 interface for Freesia.</p>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

## Run locally

Use Node.js 26.15.1 and pnpm 11.29.1. Start the backend as described in the [project README](../README.md), then run these commands in `freesia-web/`:

```sh
pnpm install --frozen-lockfile
pnpm dev
```

Open [localhost:3000](http://localhost:3000). Keep local overrides in the untracked `.env.development.local` file.

## Configuration

| Setting | Purpose |
| --- | --- |
| `VITE_API_PROXY_URL` | Development proxy target for `/api`, default `http://localhost:8080` |
| `VITE_BASE_URL` | Deployment path, default `/` |
| [product.ts](./src/config/product.ts) | Product name, logo and links |

## Check and build

`pnpm lint` checks the code. `pnpm test` runs the regression suite. `pnpm build` builds `dist/` and runs type checks. Retain the [license](./LICENSE) when distributing.

After building, run the Chromium checks against `dist/` with mocked APIs (no backend needed):

```sh
pnpm exec playwright install --only-shell chromium
pnpm test:browser
```

The suite checks layout and animation frames. Review screenshots and failure traces in `.vite/browser-results/` or the CI artifact `browser-results`.
