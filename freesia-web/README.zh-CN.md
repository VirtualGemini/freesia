<h1 align="center" id="top">Freesia Web</h1>
<p align="center">Freesia 的 Vue 3 管理端。</p>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

## 本地启动

使用 Node.js 26.15.1 和 pnpm 11.29.1。先按[项目说明](../README.zh-CN.md)启动后端，再在 `freesia-web/` 下运行：

```sh
pnpm install --frozen-lockfile
pnpm dev
```

打开 [localhost:3000](http://localhost:3000)。本地覆盖项写入 `.env.development.local`，不提交到仓库。

## 配置

| 配置                                  | 用途                                                   |
| ------------------------------------- | ------------------------------------------------------ |
| `VITE_API_PROXY_URL`                  | 开发时 `/api` 的代理目标，默认 `http://localhost:8080` |
| `VITE_BASE_URL`                       | 部署路径，默认 `/`                                     |
| [product.ts](./src/config/product.ts) | 产品名称、标志和链接                                   |

## 检查与构建

`pnpm lint` 检查代码；`pnpm test` 运行回归测试；`pnpm build` 构建 `dist/` 并执行类型检查。发布时保留 [LICENSE](./LICENSE)。

构建后可用 Chromium 检查 `dist/`，接口使用模拟数据，无需启动后端：

```sh
pnpm exec playwright install --only-shell chromium
pnpm test:browser
```

测试自动检查布局和动画中间帧。可在 `.vite/browser-results/` 或 CI 产物 `browser-results` 中查看截图和失败时的追踪记录。
