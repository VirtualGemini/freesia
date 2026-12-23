<h1 align="center" id="top">Freesia 开发规范</h1>
<p align="center">模块边界、数据契约与界面约定。</p>
<p align="center"><a href="./DEVELOPMENT_SPEC.md">English</a> | 简体中文</p>

## 模块边界

| 位置 | 职责 |
| --- | --- |
| `freesia-admin/freesia-server` | 应用启动、环境配置和打包，不放业务实现 |
| `freesia-admin/freesia-system` | 账号与权限、文件、通知、审计、工作台及各自的 SQL 和消息资源 |
| `freesia-admin/freesia-framework` | 通用契约和技术组件，不依赖业务模块或启动模块 |
| `freesia-web` | 页面、组件、路由、状态管理和接口调用 |

- 后端按 `模块/internal/能力/职责` 分包。Controller 处理 HTTP，Service 执行业务和事务，Query 负责查询，Mapper 负责写入。按需建包，不增加纯转发层。
- 跨模块只使用 `@NamedInterface("api")` 公开的契约，在 `package-info.java` 声明 `allowedDependencies`。不要引用其他模块的内部类型或直接操作其表。
- Java 依赖统一由 `freesia-dependencies` 管理，前端提交 `pnpm-lock.yaml`。可选集成默认关闭，不增加启动依赖。

## 数据与事务

- 使用 PostgreSQL 18+。正式发布前同步维护 [中文 V1](../../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql) 和 [英文 V1](../../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql)，两版结构、约束和授权一致，表和字段写清注释。正式发布后冻结已执行的迁移，只追加版本。
- 空库按 `FREESIA_DB_LANGUAGE` 选择一份基线，启动与 `bootstrap-admin` 使用同一语言。已有库校验失败先备份并制定迁移方案，不自动删库、关闭校验或用 `repair` 掩盖差异。
- `JdbcClient` 查询与 MyBatis-Flex 写入共享数据源和 Spring 事务。SQL 使用绑定参数，排序字段和列名由服务端限定。鉴权、敏感校验和写后读走主库。
- 管理操作的成功审计随业务提交，失败审计在回滚后独立记录。邮件和文件传输放在事务外，明确失败时补偿，提交结果不明时先核实，不盲目重试。

## 权限与安全

- 账号通过角色获得菜单和按钮权限，后端逐操作鉴权，敏感写入在锁内复核。前端按权限控制入口和表单，不替代后端校验。
- 管理资源默认全局。业务按需接入 `DataScope.resolve`，只合并授予当前功能的有效角色范围。列表、总数和选项使用相同条件，单条和批量操作逐项校验，空范围不返回数据。
- 菜单半选只保留导航路径，不授予额外操作。组织权限只向下联动，选齐子节点也不自动授权父组织。
- 唯一的 `R_SUPER` 由 `bootstrap-admin` 绑定，不可转授。密码使用 Argon2id；密钥按用途隔离。禁止提交凭据或在日志中记录密码、验证码、令牌、邮件正文和签名链接。
- 会话依赖 Valkey，故障时不回退到内存，不把服务不可用误判为登录失效。文件默认私有，上传、下载和公开分别鉴权。在线日志至少保留 180 天，仅允许定时清理，清理阈值必须大于保留期。

## 接口与国际化

- 响应使用 `code/msg/data`。实体 ID 由数据库 `uuidv7()` 生成，接口传 UUID 字符串；计数、大小和耗时保持数字。更新时区分省略字段与显式清空。
- 时间使用 `timestamptz` 和 `Instant`，接口返回 ISO 8601 UTC。前端通过统一日期工具按用户时区显示，邮件和导出显式传入时区。
- 中英文消息键和占位符一一对应。后端使用 Spring `MessageSource`，按 `Accept-Language` 协商，默认简体中文。菜单译名使用 `titleI18n`，不参与路由或鉴权，不自动翻译用户数据。
- 错误保留 HTTP 状态、稳定业务码和 Trace ID。仅向用户展示本地化提示，不暴露内部异常。提示使用完整句末标点，按钮和标题单独维护。

## 前端

- 沿用现有页面和公共组件，业务逻辑留在对应功能目录。品牌信息由 [product.ts](../../freesia-web/src/config/product.ts) 管理。TypeScript 使用严格模式，外部数据先校验再使用。
- 同组按钮的水平和换行间距均为 `8px`。表单弹窗、表单抽屉与二次确认弹窗不允许点击遮罩或按 Esc 关闭；只读详情、预览和主题设置允许点击遮罩关闭。
- 抽屉使用 `ElScrollbar`，固定操作区放在滚动区外。滚动条显隐不得改变内容宽度。异步操作明确展示加载、错误和空状态。

## 验证

按 [PR 流程](./PR_SPEC.zh-CN.md)执行检查。重点验证模块边界、权限、事务回滚和受影响的页面交互。SQL 与事务测试使用真实 PostgreSQL；远程存储协议另用[隔离测试](../../freesia-admin/freesia-system/src/test/fixtures/storage/run.py)，不用真实业务账号。
