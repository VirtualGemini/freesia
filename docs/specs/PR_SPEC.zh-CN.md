<h1 align="center" id="top">分支与 Pull Request</h1>
<p align="center">任务分支 → Pull Request → 人工审核 → 维护者合并</p>
<p align="center"><a href="./PR_SPEC.md">English</a> | 简体中文</p>

## 开始任务

每个任务从最新 `main` 创建一个 `type/kebab-case` 分支。先检查工作区并保留已有改动；issue 编号可选。

```sh
git fetch origin
git switch main
git pull --ff-only origin main
git switch -c feat/account-query
```

**权限边界**：遵守用户对提交和发布的限制。Agent 不得直接提交或推送到 `main`、合并 PR、启用自动合并或绕过检查。只有获准时才发布任务分支。

## 验证与提交

| 改动 | 验证 |
| --- | --- |
| 后端 | 在 `freesia-admin/` 运行 `mvn test`，使用真实 PostgreSQL 和 Valkey 测试容器 |
| 前端 | 在 `freesia-web/` 运行 `pnpm lint`、`pnpm test`、`pnpm build`，验证受影响的交互 |
| 文档或仓库流程 | 运行 `make check-policy`，核对改动涉及的链接 |
| 应用交付 | 运行 `make check-test-docker`，确认实际 test Compose 四个服务、就绪探针和同源 HTTP 检查通过 |

不要用临时测试容器代替 Compose 验证。V1 校验不匹配时先保留现有数据，明确处理差异，不能关闭校验或用 `repair` 掩盖问题。

仅暂存本次改动，检查 `git diff --cached` 和 `git diff --cached --check`，按[提交规范](./COMMIT_SPEC.zh-CN.md)签署提交。发布分支、创建 PR 或标记可审核前，执行：

```sh
make check
make check-commits BASE_REF=origin/main HEAD_REF=HEAD
```

Husky 在本地校验分支、暂存代码和提交消息，推送前检查完整提交范围。CI 独立验证。纯合并提交不重复校验消息，来源提交、冲突解决和额外编辑仍须符合规范。

## 提交审核

- PR 目标为 `main`，标题使用 Conventional Commits。按[模板](../../.github/pull_request_template.md)说明问题、行为、范围、已执行的验证与限制；未完成时使用 Draft。
- 新增运行时依赖前，说明用途、许可证、替代方案和移除成本，并征得维护者确认。依赖升级单独开 PR。
- 破坏已发布 API、数据库、配置或界面契约前，先在 issue 或 PR 中取得维护者确认，并附上确认链接、迁移与回退方案。
- 人工审核关注功能、模块边界、权限、事务、失败处理和测试。严重或高风险问题必须修复；中风险问题修复或由维护者说明接受理由。作者和 Agent 不为自己的改动批准审核。

## 可信检查与合并

[CI](../../.github/workflows/ci.yml) 验证后端、前端和仓库规则。[Trusted Policy](../../.github/workflows/policy.yml) 只执行可信目标分支的策略，将 PR 代码作为 Git 数据读取。不得在 `pull_request_target` 中执行未经信任的代码。

[策略文件](../../.policy-files)受 [CODEOWNERS](../../.github/CODEOWNERS) 保护。修改策略需[维护者](../../.github/maintainers.txt)对最新提交的有效人工批准；唯一维护者本人发起 PR 时仅豁免该脚本检查，不替代平台要求。批准后重跑 Trusted Policy，更新提交后重新审核。

维护者确认必要检查通过、讨论已解决后，使用 merge commit、squash 或 rebase 手动合并。不要改写已共享历史。合并后确认 `main` 的 CI 状态，再清理任务分支。
