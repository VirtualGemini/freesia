# Freesia 开发规范

[English](./DEVELOPMENT_SPEC.md) | 简体中文

本规范是 Freesia 的开发约定。项目按“先共同底座、再业务能力”的顺序建设。

## 1. 产品与仓库

- 产品为 Freesia，管理端为 Freesia Admin。
- `freesia-admin/`：Java 25、Spring Boot 4.1 的 Maven reactor；BOM、framework 技术底座、system 业务实现、server 启动装配和按需 extensions。
- `freesia-web/`：Vue 3 / TypeScript / Vite / Element Plus / Pinia 前端。
- `infra/`：本地 PostgreSQL / Valkey 编排；业务 schema 由 Flyway 管理。
- `specs/`：纳入版本管理的开发、提交、架构和产品约定；任务范围与验证结果记录在 PR 或关联 GitHub issue 中。`docs/` 仅存放被忽略的本地 skill 工作材料。
- 根目录负责共同协作；专属构建与检查配置放对应子包。

## 2. 后端组织

`freesia-server` 仅为可执行启动模块：生产代码只保留 `com.freesia.admin.FreesiaAdminApplication`，生产资源只保留 `application.yml` 与 `application-dev.yml`、`application-prod.yml`、`application-test.yml` 部署配置，负责启动、引入业务装配并生成 `freesia-admin.jar`；不放业务 Controller、用例、Mapper、SQL、翻译、离线数据或业务专属依赖。

`application.yml` 维护共同配置，通过 `spring.profiles.default=dev` 默认选择本地开发环境；不得用固定 `spring.profiles.active` 阻止部署选择环境。端口、凭据、连接与超时、缓存限额、存储、可信代理、Cookie 安全、密码成本、IP 库、迁移语言、文档开关和滚动日志参数等部署选择放对应环境文件，使用 `SPRING_PROFILES_ACTIVE` 或 `--spring.profiles.active` 显式选择 `prod`／`test`，一次只选择一个部署环境。只有 `dev` 提供本地编排地址与开发口令；`prod`／`test` 必须注入专用数据库连接、凭据和 Valkey 地址，不回退开发库。生产 Valkey 密码必须显式提供，未启用认证时显式设空；自动化测试显式使用 `test` 和临时容器，不依赖本地服务。仅环境专项验证可以在依赖隔离或不连接外部服务时加载其他环境。共享国际化、安全、迁移和探针约定不因环境拆分而弱化。

`freesia-system` 为普通 JAR 业务实现模块，根包为 `com.freesia.system`，由 `FreesiaSystemConfiguration` 装配。五个直接业务子包仍是 `iam`、`file`、`notification`、`audit`、`dashboard`，不因 Maven 拆分改变领域边界。登录开关、验证策略和 TOTP 归入 `iam`；模块根包只放 `package-info.java`，对其他模块或启动模块公开的 Java 契约、DTO 和事件放 `api/` 并声明 `@NamedInterface("api")`，实现放 `internal/<capability>/`。`api/` 不等于 HTTP 接口层，Controller 和仅供本能力使用的请求／响应 DTO 属于内部实现。模块的表、SQL、消息资源、离线数据及对应第三方声明随 system JAR 分发。

依赖方向为 `server → system → framework/common`；system 和 framework 不引用启动模块，system 的集成测试使用自身 test-only 启动装配，不为测试增加反向依赖。启动模块测试验证实际装配和产物归属。

framework 包为 `com.freesia.common` / `com.freesia.framework.*`，负责技术装配，不引用 `com.freesia.system..` 或 `com.freesia.admin..`、不拥有业务表或 SQL。三个 starter 之间没有生产依赖，本工程内只依赖 common；测试可组合 starter。扩展提供连接与资源限制，业务 QueryPort 和 SQL 留在 system 所属模块。

跨模块仅使用命名 API，依赖写入 `package-info.java` 的 `allowedDependencies`，例如 `"iam :: api"`。出现真实调用后才声明依赖，跨模块不引用内部实体/Mapper，不直接操作其他模块表。通知的调用方传入收件语言，通知不反查账号。`ApplicationModules.of(...).verify()` 和 framework 不依赖业务包的结构检查必过。

### 2.1 system 模块的能力与职责分包

整个 system 统一按 **业务模块 → 功能能力 → 职责** 组织，不恢复 `domain/application/infrastructure` 等繁琐 DDD 分层，也不因分包新增 Maven 模块。先确定代码属于哪个能力，再按实际职责拆包，不能把整个业务模块的 Controller、Service 或 Mapper 集中到模块根级目录。

当前实现布局如下；花括号列出同级职责包，不代表每个能力必须具备全部职责：

```text
com.freesia.system/
├── FreesiaSystemConfiguration
├── iam/
│   ├── api/
│   └── internal/
│       ├── account/{controller,dto,entity,mapper,query}
│       ├── auth/{controller,dto,filter,service}
│       ├── authorization/{controller,dto,query,service}
│       ├── availability/{controller,service}
│       ├── bootstrap/{mapper,service}
│       ├── config/
│       ├── menu/{controller,dto,query}
│       ├── origin/{config,service}
│       ├── password/{config,service}
│       ├── profile/{controller,dto,mapper,query,service}
│       ├── role/{controller,dto,query}
│       └── session/{config,controller,dto,query,service}
├── audit/
│   ├── api/
│   └── internal/
│       ├── config/
│       ├── access/{controller,dto,filter,mapper,service}
│       ├── login/{mapper,service}
│       ├── lifecycle/{controller,dto,mapper,query,service}
│       ├── management/{controller,dto,query,service}
│       └── operation/{dto,mapper,query,service}
├── dashboard/
│   ├── api/
│   └── internal/product/{controller,dto}
├── file/{api,internal/{config,management,metadata,storage}}
└── notification/{api,internal/{config,management,account,group,credential,delivery,transport,template,record}}
```

审计按登录、操作、API 采集与日志查询、归档和保留策略分别分包。HTTP 查询与生命周期路由分别归 `management/controller` 和 `lifecycle/controller`；访问采集过滤器归 `access/filter`；跨模块只经 `audit/api`，登录与成功管理审计同步写入并遵守所属事务，API 访问日志才使用有界异步队列。

| 职责包 | 放置内容 |
| --- | --- |
| `controller` | HTTP 路由、参数校验、请求／响应转换及对应异常出口；不写 SQL。仅由 Controller 使用的 Cookie／HTTP 辅助类可就近保留。 |
| `service` | 具体用例、业务规则、事务入口及能力实现；按用例命名，如 `PasswordLogin`、`InitializeAdministrator`，不强制添加 `Service` 后缀。 |
| `query` | JdbcClient 查询及查询结果组装，如 `AccountQueries`、`RoleQueries`；不混用 Controller 注解或 HTTP 请求对象。 |
| `mapper` | MyBatis-Flex 写入 Mapper，SQL 留在所属能力；初始化标记和初始角色绑定归 `bootstrap`，不塞进通用账号 Mapper。 |
| `entity` | 数据库行映射，如 `AccountRow`；不为了分层包装成无行为的领域对象。 |
| `dto` | 本能力请求、响应及跨职责传递的明确数据结构；不因 Java 类型为 `public` 就移入模块 `api/`。只服务单个类的局部结果／辅助 record 可嵌套保留。 |
| `config` | 本能力的配置属性与 Bean 装配；只有模块级共享装配放 `internal/config`，如模块 Mapper 扫描。 |
| `filter` | 本能力的 Servlet 过滤器，如认证凭证入口保护；不集中到整个 system 的公共业务过滤目录。 |

认证请求与密码失败计数归 `auth`，Access／Refresh 生命周期、会话策略归 `session`，账号查询归 `account`，角色归 `role`，菜单导航归 `menu`，权限判定归 `authorization`；密码哈希、来源 IP／离线归属地和可用性分别归 `password`、`origin`、`availability`。审计按登录、操作等能力拆开，不能把所有审计写入和监听器混在 `login`。

只为已有职责建包，不创建空目录、空 Service、占位 Mapper 或转发层。HTTP 直接调用所属 Query／用例即可，不添加仅转发调用的 Service。notification 的发件配置、凭据、发送、传输、模板和记录分别由对应能力负责。跨模块使用 `notification :: api` 的 `MailSender`；功能鉴权由 IAM 实现 framework 技术契约，提交不明审计只通过 `audit :: api` 的关联凭据核实。不得通过查询记录重放投递。

`file` 管理存储配置、不可变位置、对象状态、内容和文件登记。IAM 实现 `file :: api` 的 `FileAuthority`，逐操作核验功能权限；个人资料通过 `AvatarFiles` 保存并读取头像，绑定只由 IAM 在登记事务内完成。每次独立上传生成新记录，组织取登记时快照，不能用上传人当前组织重算。存储传输放在短事务之外，只有完整登记成功才能读取；登记失败清理未登记对象，提交不明时先通过 `audit :: api` 核实，不自动重放或删除可能已提交的内容。

共享配置及普通文件的查询、上传、下载、发布和删除分别核对各自功能权限。服务端生成对象键，不接受客户端指定的物理位置。配置版本固定本地目录、PostgreSQL 内容或 FTP／SFTP／S3 的位置；远端认证材料单独按配置和端点加密维护，不随位置复制。传输按实际字节限流并有界缓冲，手动执行存储测试时必须写入、读回核对和清理。设置默认目标时，预检只检查本地目录、数据库配置、FTP／SFTP 连接或 S3 桶的可访问性。远端预检通过不能保证有写入和删除权限。默认私有，只有逐文件显式公开才允许匿名读取。网站下载地址在转为私有和重新公开时不变；浏览器直接打开私有文件地址时，先由同源前端恢复登录，再按下载权限读取。地址中不放登录凭据。删除先禁止读取，失败保留可重试记录。

S3 直传 `POST /api/file/direct` 只签发独占暂存键；`POST /api/file/direct/complete?id=…` 复核本人、目标、有效期、大小和当前权限后，从暂存对象按 ETag 条件复制至独立正式键。同一申请只允许一次登记和成功上传审计，并发请求只能清理自己的副本。`POST /api/file/signed-download?id=…` 按当前下载权限签发短期地址，不将签名当作永久定位，不记录查询串。匿名链接的公开状态与已签发地址的有效期分别处理。

同一模块内的不同能力可直接使用所需内部类型，保持依赖方向清晰；优先 package-private，确需跨包调用或框架要求时才使用 `public`。Java 的 `public` 不解除 Spring Modulith 的 `internal` 限制。禁止全局职责包、强制接口＋`Impl` 配对以及没有真实变化点的 Repository／Manager／Facade。调整包名时同步 import、Mapper 扫描与实际装配，执行 `mvn clean test`，避免旧字节码掩盖漏迁；`ModuleStructureTest` 同时约束能力优先布局、HTTP／查询／持久化职责归属和既有模块依赖。

## 3. 读写与事务

- JdbcClient 负责列表、详情、聚合以及命令校验查询，直接映射明确 DTO。
- MyBatis-Flex 负责写入；共用一个 DataSource 与 Spring JDBC 事务管理器。项目显式共享一个 FlexDataSource Bean，关闭 Flex 独立事务装配并使用 SpringManagedTransactionFactory，确保 JdbcClient 与 Flex 共享事务。data starter 注册原生 UUID 类型处理器，支持数据库生成键回填及 UUID 参数绑定；数据库生成的实体主键使用 `@Id(keyType = KeyType.Auto)`。
- 写用例在明确的应用入口使用事务；不用 Flex 私有事务、Flex 动态多数据源或跨库事务。只读副本路由随审计查询落地，默认关闭，只允许在连接池层实现；授权、敏感校验和写后读始终访问主库。
- SQL 使用绑定参数，排序/列名必须来自服务端白名单；原生查询显式包含状态/逻辑删除条件。
- 业务错误由明确异常表达，HTTP 状态与业务码保持一致；不将异常吞掉返回成功。
- 错误消息按受支持的 `Accept-Language` 解析，默认简体中文。设置 `spring.messages.fallback-to-system-locale=false`，应用翻译缺失时使用默认资源或错误文案，避免回退到主机语言。
- 外部邮件、对象存储操作不属于数据库原子事务；明确失败补偿，禁止长事务等待外部网络。

### 3.1 后端国际化

- 导航、菜单维护和角色权限候选在原 `title` 旁返回 `titleI18n`，包含授权按钮。名称不参与授权或路由标识。
- 菜单写入可选 `titleI18n` 对象，仅接受 `zh`、`en` 字符串（去首尾空白后最多 120 字符）。省略键保留；空白或 null 仅清除该键，整个对象不能为 null。
- `sys_menu.title_i18n` 是可编辑的 IAM 元数据，不是消息翻译中心。两份 V1 的 `title` 保持安装语言，仅译名种子例外，显式补齐另一种语言。
- 使用 Spring `MessageSource` 与 UTF-8 `.properties` 资源，不另建翻译框架、数据库翻译中心或后台翻译管理。固定系统文案随代码审核和发布；账号昵称、自定义角色名、备注等业务数据保持原文，不自动翻译。
- 仅启用的 OpenAPI 文档使用 Swagger 语言选择器（默认英文 `lang=en`，简体中文 `lang=zh`）；关闭后的路径沿用下述错误语言协商。
- 对外支持 `zh`（简体中文）和 `en`。HTTP 按 `Accept-Language` 的偏好顺序及权重协商；`zh-CN`、`zh-TW` 等中文标签统一选择现有简体资源，`en-US` 等选择英文资源，不暗示支持繁体等额外译本。缺失或没有支持语言时默认 `zh`，不以 URL `lang`、Cookie、服务器区域或 IP 推断语言。
- 请求使用 Spring 自带的语言上下文，不增加第二套 ThreadLocal、静态 Spring 容器或静态 `MessageUtils`。邮件、导出和后台任务显式接收语言／`Locale`，不从残留请求线程推断收件语言；locale 不改变普通 API 的 UTC 时间、数值类型或字段名。
- 操作反馈、确认正文、校验和业务错误提示使用完整的句末标点：中文补「。」，英文补「.」，已有问号、感叹号、省略号等标点时保留原样。输入框占位、标题和按钮文案与提示分开维护。
- `ErrorCode` 明确提供业务码、稳定翻译 key、HTTP 状态及英文诊断兜底。key 使用 `<module>.error.<name>`，例如 `iam.error.invalid-credentials`；不能从 Java 类名／枚举名派生，也不能把中文作为身份。common 保持 JDK-only，只定义契约与携带资源，不引用 Spring。
- 业务抛出错误码＋参数，在 HTTP 响应出口翻译 `msg`；`ApiException.getMessage()` 保持不随请求变化的诊断文本。保留 `code/msg/data`、成功码 200 和既有 `OK`；前端仅展示符合接口约定且已面向用户翻译的业务原因；异常回复和通用故障按操作给出本地化提示，不照搬原始 `msg`，也不要求前端再次翻译业务错误 key。日志／审计以稳定码、动作和必要脱敏参数表达，不保存依赖操作者语言的业务语义。
- 通用错误资源归 common：`i18n/common/messages.properties`（简体默认）与 `messages_en.properties`；共享系统资源为 system 的 `i18n/messages*`，业务资源为所属模块的 `i18n/<module>/messages*`。业务 key 使用 `iam/file/notification/audit/dashboard` 命名空间，不堆进 common；非错误 key 使用 `.validation.`、`.message.`、`.export.` 分类。
- 通过 `spring.messages.basename` 显式注册实际资源路径，多个路径用列表或逗号分隔；每个 basename 必须有默认文件，英文与默认 key 完整对应。starter 自动在应用 basenames 后加入 common 资源，共用一个可注入的 MessageSource；应用路径顺序决定优先级，业务模块之间不得重复定义同一个 key。
- `spring.messages.encoding=UTF-8`，禁止宿主语言回退和返回原始 key（`fallback-to-system-locale=false`、`use-code-as-default-message=false`，默认装配也强制这两项）。按资源顺序解析并使用资源自身的默认译本，仍缺失时记录错误码及缺失的 key，对外使用相应状态的通用业务提示，不返回内部诊断。后端自有运行日志按进程显示语言输出（中文含繁中使用简中，其余英文）；前端控制台跟随用户语言，上报诊断使用英文。不得记录密码、验证码、邮件正文、签名链接或原始请求和响应。
- Bean Validation 使用同一个 MessageSource，约束写 `message="{iam.validation.login-identifier-required}"`，不在生产注解硬编码文案。错误文案使用 `MessageFormat` 的 `{0}` 参数，带参数的句子中单引号写为 `''`，不能把占位符意外引成字面量；校验资源使用约束属性如 `{min}`、`{max}`、`{value}`。禁止拼接完整句子，参数不得包含密码／Token；未解析校验 key 和绑定内部详情返回本地化通用 400，返回值校验／未知故障返回通用 500。Servlet `/error` 分派同样返回本地化 JSON 信封，不输出 Boot 默认错误对象、HTML 或内部错误详情。
- `MessageCatalogTest` 作为资源契约检查，验证默认／英文文件配对、key 唯一性与命名、非空文案、占位参数和通用错误覆盖；新增业务错误也须验证其 key 存在。公开 HTTP 测试覆盖语言权重／地区标签、缺失翻译、校验／鉴权／框架错误、状态码与 Trace，不能仅断言私有翻译工具。
- 账号语言偏好由 IAM 存 PostgreSQL，framework 不为解析每个请求查询账号。可编辑邮件模板属于 notification 业务内容：调用方传入收件语言，同用途同语言自定义模板不可用时使用同语言内置模板，不与系统消息资源合并；语言选择不能隐式创建跨 Module 依赖。

## 4. 数据库

只维护 PostgreSQL 方言，最低支持版本为 18；不支持 17 及更早版本，不为旧版本提供 UUIDv7 生成回退。SQL 放 `freesia-admin/freesia-system/src/main/resources/db/migration/`，由启动模块从依赖 JAR 的 classpath 加载。

**当前未正式发布的开发阶段每种语言只维护 `V1__create_product_schema.sql` 一份初始化迁移。** 中文版位于 `db/migration/zh/`，英文版位于 `db/migration/en/`，是同一基线的两个互斥选择，不是两个迁移步骤。表、索引、约束和种子每次更新同步修改这两份文件，禁止按开发步骤新增 V2／V3 等 migration SQL；任一语言均须能完整初始化空库。

空库仅预置一个默认邮箱分组，不写入发件账号。九种用途的中英文内置邮件模版来自 `notification/templates`，不复制到自定义模版表。

空库预置五种存储：默认写入私有本地目录，数据库存储可用。FTP、SFTP 和 S3 示例停用且不含凭据，首次填写凭据时追加可用的位置版本，未配置前不得启用、测试或设为默认。

SQL 使用对应语言的分段说明，以及 PostgreSQL `COMMENT ON SCHEMA/TABLE/COLUMN` 为 schema、每张表、每个字段写入可查询的数据库注释；约束、索引及种子说明业务含义、单位、枚举、可空性和关键默认值，不只复述类型。英文版的注释、角色／菜单／按钮显示文案均为英文，中文版使用中文；账号资料默认语言分别为 `en`／`zh`。两版的结构、约束、权限映射与稳定业务编码保持一致，只允许注释、显示文案及默认资料语言不同，测试以真实 PostgreSQL 检查注释完整性和双版本一致性。

`spring.flyway.locations=classpath:db/migration/${FREESIA_DB_LANGUAGE:zh}` 默认选择中文；初始化前设置 `FREESIA_DB_LANGUAGE=en` 选择英文，也可直接指定单个 `spring.flyway.locations`。不得扫描共同父目录或同时指定两版。保持 `fail-on-missing-locations=true`，语言／路径错误直接失败。启动和 `bootstrap-admin` 必须选择同一版本；已初始化数据库切换语言会校验失败，不能作为在线翻译或重写业务数据的方法。此选择与 `Accept-Language` 的运行时消息协商独立。

不承诺升级此前的临时开发库。已执行旧基线的开发库会触发 Flyway 校验失败，确认数据可丢弃后由开发者手动重建专用数据库，再重新初始化管理员；保留数据的数据库先备份并单独制定迁移方案，禁止自动删库、关闭校验或用 repair 掩盖差异。合并／移动／删除迁移文件后执行 `mvn clean`，避免旧 SQL 残留在构建产物。

进入正式发布与版本迭代后，发布的基线／已执行迁移冻结，后续变更恢复为新增版本的单一线性历史，不修改已发布文件；当前单文件开发规则不能用于改写正式环境历史。

Flyway 历史表通过 `spring.flyway.default-schema=public` 固定位置，业务 SQL 显式指定模块表所在的 `freesia` schema，避免账号同名 schema 影响 `search_path` 后重复迁移。

账号/角色/菜单/配置先普通表。独立实体主键使用 PostgreSQL 原生 `uuid`，默认由数据库 `uuidv7()` 生成，Java 获取生成值并使用 `UUID`；关联表可按模型使用复合键。所有 HTTP 入参与响应中的实体 ID 使用 UUID 字符串，不兼容旧数值 ID、Base62 或 Snowflake，不在应用层另行发号。前端不将实体 ID 解析为数字，也不扫描 JSON 文本修补旧大整数 ID。计数、大小和耗时等非 ID 数值保持 JSON 数字，不因包装类型 `Long` 全局转为字符串。接口已定义的可空字段为空时返回 `null`，仅在契约明确允许时省略；写入中的省略与明确清空由写契约分别定义。时间使用数据库 `timestamptz` 和 Java `Instant`，JSON 输出 ISO-8601 UTC；前端决定显示时区，邮件和导出显式传入时区。唯一/非空/必要外键约束由数据库兜底。

审计大表有真实时间查询/保留周期后才分区，唯一键包含分区键；维护分区预建、迟到数据与封存策略。partial index、GIN、BRIN 根据实际 SQL/执行计划选择。BM25 是可选扩展，不作为原生 PG 保证。大日志采用时间与 UUID ID 组成的稳定游标，按数据库排序进行后续查询；客户端只持有不透明游标，不能用 Java `UUID.compareTo` 的有符号顺序替代 PostgreSQL UUID 排序。普通后台页面可用页码分页。

## 5. 认证与 RBAC

不引入租户。使用账号→角色→菜单／按钮 RBAC；每个角色配置菜单权限与一套按需生效的数据权限。仅内置唯一 `R_SUPER`，无账号／角色等级、角色所属组织或专用子管理员身份。组织仅承载树与数据范围，没有状态或启停功能。

- 数据权限选项固定为仅本人、仅所在组织下级组织、所在组织、所在组织及下级、指定组织、全部数据；相对组织取实际持有者当前所属组织。无组织账号可绑定相对组织角色，此时相对组织范围为空。指定组织仅向下联动，手动勾选父组织选中当前子树，取消子组织同时移除上级勾选。即使仅有一个子组织或逐个选中全部子组织，未勾选的上级仍只显示半选，不计入数据范围。菜单权限保留半选的导航路径，不额外授予上级独立权限或同级操作。两棵树回显时均不自动授权新增子节点。
- 内置管理资源默认全局，逐操作校验功能权限，不以数据权限过滤账号、角色、组织、菜单、邮箱、存储、文件、日志或配置。个人资源归属、唯一超管、上传任务、头像绑定和凭据保护仍独立生效。
- 数据权限按需接入。IAM 实现 framework 的 `DataScope.resolve(actor, permission)`：仅合并当前有效且授予该功能的角色，不跨功能借用范围；缺少功能权限时拒绝。查询使用 `DataRange.predicate` 和代码内固定列名，列表、总数和选项采用相同条件；单条和批量操作对每个目标用 `require` 复核。空范围不匹配任何行，写入在锁内复核。
- 角色是全局资源。创建和基本资料更新接口拒绝权限字段。`system:role:create` 新建角色时不绑定成员，不授予菜单和按钮，数据范围为 `SELF`。只有权限配置接口（`system:role:permission`）接收 `menuIds`、`customOrganizationIds` 和 `dataScope`，可配置任意普通菜单／按钮及六种范围，不要求操作者先持有。已有角色的基本资料、权限、状态和删除分别鉴权。`system:account:assign-role` 可为本人或其他允许操作的账号增减普通角色，新增仅限启用角色，未指定的绑定保留。权限配置和分配是高信任操作。角色删除预览仅在有账号查询权限时披露账号和数量，确认时始终复核全部绑定。
- 账号可空地属于一个组织。组织调动使用独立功能权限，检查目标账号及目标组织是否合法；允许合法自我调动，不自动解绑角色。组织改父不追加子树权限天花板。组织存在下级、账号或有效指定组织引用时不可删除。
- 根节点和 `R_SUPER` 绑定仅供初始化唯一超管，不可再次分配；唯一超管不可停用、删除、迁出根或解除 `R_SUPER` 绑定，但可按分配规则增减自己的普通角色。根节点和内置超管角色不可停用或删除。根仅超管能改名称备注，身份、编码及父节点固定。普通角色不解除超管保护；超管正常资料操作保留。
- 账号创建允许零角色；管理员输入初始密码，仅校验非空且不全为空白，不 trim、不回显、不强制首次改密。已有账号通过独立授权命令直接重置密码：管理员输入非空白新密码并保持原文，立即作为正常登录密码生效并撤销目标全部会话，不引入临时凭据或强制改密；不能借普通资料接口修改凭据、角色、组织或状态。
- 账号编辑从 `GET /api/account/{id}/detail-card` 读取实际资料、安全邮箱验证状态和 MFA 状态。`PUT /api/account/{id}` 仅允许用户名、备注和个人资料白名单，按 `system:account:update` 功能权限校验。只发送改动项；省略保留，`null` 清空可选值，空白资料文本及空标签列表明确清除，未知字段拒绝。管理端与本人共用资料写入逻辑，先比较原值，再规范化改动过的文本和标签。两端分别校验昵称、邮箱与电话；联系资料不授予登录资格。组织、角色、状态及安全恢复必须单独授权，后续失败保留草稿，不重发已确认的改动。
- `PUT /api/account/{id}/security/email` 只用邮箱行内按钮提交，单独校验 `system:account:manage-security-email` 功能权限，保护唯一超管。`email` 必填，仅显式 `null` 可清除；规范化后地址未变不产生副作用。管理端保存、本人请求激活码及确认激活必须携带读取到的 `securityVersion`。版本缺失、为 `null` 或负数时返回 `400`，版本过期返回 `409`（`10104`）。冲突时重新读取安全状态，不自动重放，不重置其他草稿。新邮箱在保存或发码前校验：总长最多 254 字符，`@` 前最多 64 字符，域名每段最多 63 字符；点分隔的各段不可为空，域名各段不能以连字符开头或结尾。
- 安全邮箱仅有未绑定、待激活、已激活三态。管理端设置地址后待激活，不代发激活码；清除后未绑定。两者清除两项验证时间、关闭邮箱 MFA、使旧证明及验证码失效，仅原先启用了邮箱 MFA 时撤销全部会话。保留 TOTP 和恢复码，仅向已激活的旧地址发变更通知。本人通过 `POST /api/account/security/email/qualification/send-code` 和 `PUT /api/account/security/email/qualification` 激活当前邮箱；该验证和本人绑换新邮箱均同时写入归属与登录资格时间，不自动开启 MFA。仅激活地址可用于邮箱验证码登录、邮箱 MFA 和密码找回。
- 密码登录和邮箱验证码登录分别由 `PUT /api/settings/access-control/password-login`、`PUT /api/settings/access-control/email-login` 与对应的 `settings:access-control:*` 权限控制。`loginMethods` 仅枚举普通账号开放方式；关闭时递增对应代际，签发、校验以及会话激活时核验。初始超级管理员保留密码入口，不豁免二次验证。不改变已有会话、找回或其他因素。
- `settings:log:{query,retention,cleanup,archive}` 分权管理全局策略。入库时间按 UTC 计算，保留至少 180 天，清理阈值严格更大。只允许计划任务清理，禁止提供删除接口。设置页按账号时区展示 `nextCleanupAt`。归档预览与提交传入不带偏移量的本地起止时间（含结束秒）和设备时区；后端优先读取账号时区，仅自动检测时使用设备时区，将范围转换为左闭右开的 UTC 区间。`system:log:{login,operation,api}:archive` 与相应查询权限同时校验；归档列表、下载和重试按 `system:log:archive:{query,download,retry}` 及来源日志权限检查。只使用指定的启用存储；每卷最多 1000 条，按授权详情投影写出 ZIP，回读一致后事务登记逐条覆盖。启用清理前归档时，必须复核分卷摘要、任务状态、策略与过期 ID，不可用时保留原文。
- `GET /api/settings/access-control` 和 `PUT /api/settings/access-control/forgot-password` 分别要求 `settings:access-control:query`、`settings:access-control:forgot-password` 功能权限。仅写找回开关（默认开）及关闭时代际；管理成功审计同事务。`GET /api/auth/access-config` 返回找回开关，不探测发件账号。登录页始终显示找回入口，直达表单不受配置加载影响。找回关闭时发码和重置返回 `403/10112`。发码时在查找邮箱前检查发件账号、组、健康状态和密钥；不可用时统一返回 `503/10115`，不启动倒计时。发件故障不影响已发出且仍有效的验证码。
- `POST /api/auth/forgot-password/code` 和 `POST /api/auth/forgot-password/reset` 要求同源请求头，与登录使用同一保护。仅匹配已激活安全邮箱，不另查邮箱登录资格。发码中性响应。匿名找回审计只将账号记为目标，不作为操作者。倒计时只作提示，服务端强制执行发送间隔，明确拒收时释放间隔，受理不明时保留。账号锁内复核邮箱和开关，找回码绑定账号、安全与会话版本及开关代际，沿用同用途 60 秒间隔、5 分钟有效期和邮箱码错误上限。关闭后重开不恢复旧码。
- 找回时先原子消费验证码，再检查新旧密码是否相同。相同则返回 `400/10114`，要求重新获取验证码。否则按原文计算非空白密码的 Argon2id 摘要，撤销全部会话，并在同一数据库事务更新密码、会话及安全版本与成功审计。失败不恢复已用验证码或已撤销会话；结果不明返回 `503/10113`，不自动重放。保留 MFA 和恢复码；提交后同步发安全通知，单独返回通知结果。升级保留数据的基线时在旁路库保留历史邮件记录，单独归档已废弃的注册模板及开关，补充访问控制菜单和超管权限。
- 管理员代换头像使用 `POST /api/account/{id}/avatar`（`application/octet-stream`，小于 2 MiB 的 PNG），本人入口仍为 `/api/account/avatar`。同源代理对这两个上传入口单独设置 2 MiB 上限，普通 API 的上限不变。禁止用任意 URL 或文件 ID 绑定。传输前检查会话和目标编辑权限，传输不持有管理锁；登记时在锁内复核会话、权限和目标账号。文件记录实际上传人及登记时组织，绑定目标账号；头像读取要求当前绑定及本人身份或目标账号查询权限。文件登记、绑定和两项成功审计同事务，明确失败独立审计，提交结果不明不自动重试。
- 菜单定义的查询、新增、编辑／启停／排序和删除分别要求对应 `system:menu:*` 功能权限。导航 `/api/v3/system/menus/simple` 只来自账号有效菜单权限，有直属 `:query` 按钮的页面按有效查询权限展示，半选页面也可进入；没有查询按钮的页面须显式授权。祖先仅连通路由，不授予其他操作。停用上级节点时同步暂停下级功能权限、授权选项和数据范围。
- 菜单维护复用既有手填路径／组件和展示设置。更新省略字段保留原值，可空文本的 `null`／空串明确清除；清空外链同时关闭 iframe，非目录页须保留内部组件或重定向。有子节点禁止删除，删除同事务解除该节点的角色绑定；普通保存不改角色绑定，已被普通角色引用的权限标识须先解除引用再修改。新增定义仅为专属 `R_SUPER` 补齐既有最高能力，不给普通角色自动授权。

后端始终执行鉴权，隐藏菜单、前端按钮和恢复标签都不是安全边界。功能码同步后端、种子和前端。权限及敏感校验默认直接查主库；管理写事务锁定权威状态后复核，成功审计同事务，失败回滚后独立记录。`AuthorizationSource` 仅提供技术入口所需功能集合，数据范围解析规则由 IAM 拥有，framework 不反向引用 system。现有标准 Caffeine 设施不代表授权缓存获批；未来 versioned 缓存须验证版本、并发失效与旧值回填，不能只靠 TTL 或广播。

每个能力同时接通必要页面和公开行为验证；保留原前端架构与演示，不添加假登录、假权限或默认管理员令牌。

### 5.1 密码认证底座

- 首位超管只通过服务器显式 `bootstrap-admin` 命令创建，默认用户名为 `Super`，可用 `--username` 显式指定；密码由隐藏输入或 Secret 文件提供，不接受明文命令参数，不输出秘密。数据库锁定一次性初始化标记，重复／并发执行不能重置账号或密码；迁移初始化唯一根组织「系统」、内置 `R_SUPER` 角色及其全部菜单与按钮授权，不种子账号。
- `POST /api/auth/login` 的 `userName` 接受用户名或待激活、已激活的安全邮箱（最长 254 字符），不放宽用户名创建限制。先精确匹配未删除的用户名，未命中才按规范化安全邮箱查询；匹配后不因密码错误或账号停用改试其他账号。资料邮箱不参与。两种输入共用真实用户名＋来源 IP 的密码失败计数、MFA 与密码登录审计；在账号锁内复核标识归属。只有邮箱验证码直接登录要求额外邮箱登录资格，不追加 MFA。账号安全接口不管理登录方式，登录页从 `/api/auth/access-config` 读取入口。
- TOTP 仅支持首次绑定与关闭，不提供直接换绑或登录页找回。恢复码仅限登录二次验证，每枚只能使用一次。前端按服务端返回的 `expiresInSeconds` 计算验证期限，切换方式不重置期限。超时本身不触发跳转或提示。用户再次操作时清除已过期的临时信息，保留原跳转目标并返回登录页；仅在登录页挂载后显示一次自动消失的 toast，不使用弹窗或内嵌提示。
- 密码固定 Argon2id，自描述 PHC 记录保留验证参数；默认 65536 KiB／3 次／4 lanes，可由 `freesia.iam.password` 调整，计算并发有界。成功登录需要升配时逐项取已有／配置成本的较大值，不因混合调参降低任一已有维度；不接受旧算法。Spring crypto 只用于密码，不引入第二套登录框架。
- PostgreSQL 保存 Access／会话策略，默认 30 分钟／14 天。每次登录有独立稳定 sessionId 和随机 Access／Refresh，绝对截止从登录固定计算；Valkey 仅保存 Refresh 摘要，不建历史会话表。短期 Access 过期与会话撤销分别表达，Refresh 轮换由独立能力实现，初始签发不等于刷新闭环。
- 仅可见页面的真实操作触发 `POST /api/session/activity`。使用服务端时间，在 Valkey 有效会话上最多每 60 秒更新一次最近活跃。按各账号的最新有效活跃判断状态，不续期、不影响鉴权、不留操作历史。账号列表与详情使用限时只读快照，按批遍历账号和会话。每次查询从入口到返回共用 5 秒预算，包含数据库等待和所有 Valkey 批次；超预算或数据库事务无法启动时返回 503，不返回部分总数。
- 登录业务码：`10001`／400 为中性密码失败；`10002`／401 为执行前明确 Access 过期；`10003`／401 为会话失效；`10004`／429 为账号＋来源 IP 暂停；`10005`／503 为密码计算繁忙。数据库／Valkey 暂不可用返回通用 503；不能改成 401，也不能因网络故障清除浏览器凭证。
- 相同账号＋可信来源 IP 默认 15 分钟失败 5 次暂停 15 分钟，策略存 PostgreSQL，计数与转换由 Valkey 原子执行。触发前成功清计数；不锁整个账号、不影响其他来源或已有会话。权限、账号和角色状态仍直接查库，角色名不是权限绕过。
- 登录成功审计同步提交后才激活并返回凭证；失败补偿仅撤销本次新会话，不启用 Sa-Token 默认会话数量挤出。主动退出先撤当前 IAM 会话与 Refresh 映射，即使 Sa-Token 清理暂不可用也不能恢复权限；已过期 Access 仅能在绝对截止前用于撤销，不能执行业务。退出审计失败的重试上下文在 Valkey 最多保留 24 小时，只含摘要寻址及必要快照，不恢复凭证；重试审计按 sessionId 去重，不承诺永久队列投递。common 只携带最小审计数据；同步事件由 audit 持久化，不形成 IAM→audit→其他业务环。后续管理成功审计必须加入业务事务，失败审计在原事务回滚后独立记录。
- Valkey 是启动硬依赖；运行中故障进程存活但未就绪，相关请求 503，恢复后探针与请求自动恢复。不回退内存；`liveness` 不包含外部依赖，`readiness` 检查数据库和 Valkey。
- 登录、限流和审计使用同一个字面量 IP 解析器：默认直连，只有 `freesia.web.trusted-proxies` 明确配置的代理才解析转发链，禁止 DNS。离线双栈归属地沿用已确认的历史 xdb，仅供排查；保留来源、校验值和第三方声明，不保证数据时效或实际位置，不把库许可等同所有输入数据的权利证明。Searchers 独占、有界，无结果缓存；缺失／未命中／饱和返回未知并保留 IP。
- 登录页滑块只是交互，不请求后端票据，不显示无效“记住密码”。“记住账号”默认关闭，勾选后仅在登录成功（含必要的 MFA）时向独立本地键写入本次登录标识，取消勾选立即清除；不持久化密码、验证信息或会话凭证。不提供公开注册；演示工作台和既有前端架构继续保留。

## 6. 前端

目录职责为 `api`、`views`、`components`、`hooks`、`router`、`store`、`utils`、`types`、`locales`、`config`。业务页面按能力放入 views，避免在模板组件中放具体业务规则。

产品信息集中在 `freesia-web/src/config/product.ts`；名称、标志和链接从该处读取，未配置的外部链接隐藏。静态 HTML 标题与 favicon 同步维护。组件和样式使用 Freesia 前缀，持久化键使用 Freesia Admin 命名空间。响应使用 `code/msg/data`，页码与游标分页分别为 `Api.Common.PaginatedResponse` / `Api.Common.CursorResponse`。

业务页面涵盖认证、账号、角色、菜单、文件、邮件、设置、审计和工作台。通用主题、布局、图表、表单、媒体组件、hooks、指令和工具放入相应公共目录。各能力内同步前后端契约。构建、Lint、格式和提交工具位于前端包内，不纳入个人配置与失效脚本。设置面板复制的是默认配置代码，维护者可在 `freesia-web/src/config/setting.ts` 中核对 `SETTING_DEFAULT_CONFIG`；复制操作不会写入源码。

同组按钮（包括图标按钮）间距与列表左上角工具栏一致，水平和换行间距均为 8px，避免叠加组件默认外边距。

弹窗和抽屉承载表单时禁用遮罩与 Esc 关闭，不触发放弃确认；保留显式取消、关闭和成功提交。只读详情、预览及主题设置允许遮罩关闭。

抽屉的纵向滚动区统一使用 `ElScrollbar`，不与同一内容区的原生滚动条叠加；固定操作区放在滚动区外。树节点展开、收起时，滚动条显隐不得改变内容可用宽度。

请求错误分别保留 HTTP 状态、业务码、面向用户的提示和 Trace ID。会话和动态菜单注册使用后端认证与权限，公共页面使用静态路由。前端分发产物包含对应 LICENSE 为 `LICENSE.txt`。

TypeScript 开启 strict；新代码避免 any，边界未知值使用 unknown 后校验。遵循 Prettier/ESLint/Stylelint 规则，使用类型化 props/emits，异步操作表达 loading/错误/空状态。前端权限只控制体验，后端判定为准。

## 7. 依赖与可选设施

Java 依赖由 `freesia-dependencies` 导入 Boot/Modulith/Sa-Token BOM 并锁定少量显式版本，父工程继承该 BOM、管理插件及 `release=25` / `-parameters`；禁止混入旧 Boot BOM、Boot 3 和 MyBatis-Plus。前端提交 lockfile，使用冻结锁安装。启动时装配标准 Caffeine 缓存管理器，业务仅在明确选择后接入，不自动缓存查询或权限。Caffeine 用于有界本地缓存；Valkey 用于会话和共享状态，二者不自动组成二级缓存。

DuckDB/ClickHouse 当前仅在 BOM 锁版本，不进入默认依赖、连接池或任务。需求成立后按业务查询接口接入；DuckDB 通过 optional 依赖、显式 profile 和条件装配启用并限制线程/内存/临时目录，关闭时没有外部启动依赖；不提供用户任意 SQL。S3 冷归档先验证文件/manifest/时间边界再移除在线数据，实时分析单独定义同步与数据新鲜度。

## 8. 能力实现

先通过底座验证，再在所属模块中实现一个完整能力。每次记录前后端契约、依赖和验收条件。文件存储、邮件和 TOTP 需要明确行为、配置、接口、数据、扩展点和错误码，并在能力 PR 中提供验收证据。

产品信息、标志、邮件主题、模板、OpenAPI、日志、缓存键、包名、数据库/容器/卷名和文档链接统一使用 Freesia。必要的第三方许可证与版权声明随对应组件提供。

## 9. 验证与协作

仓库统一通过任务分支和 PR 开发，维护者可使用 Merge commit、Squash 或 Rebase 手动合并，详见 [PR_SPEC.zh-CN.md](./PR_SPEC.zh-CN.md)。agent 完成实现、验证及获准发布的 PR 后交维护者；不直接提交/push main、不合并或自动合并。用户当前“不提交”“不 push”等限制优先。

后端在 `freesia-admin/` 执行 `mvn test`，涉及 SQL/事务使用真实 PostgreSQL 测试；模块改动包含结构验证，公开边界复杂时增加模块集成测试。打包使用 `mvn package`，启动入口为 `freesia-server/target/freesia-admin.jar`，开发运行命令见根 README。前端在 `freesia-web/` 执行 `pnpm lint` 和 `pnpm build`，界面变化验证布局及关键交互。不为简单可逆改动增加复刻实现的测试。

SMTP 并发投递测试使用本机回环 TLS 服务。正常收到 `QUIT` 时，测试服务先回复 `221`，再在已有读取超时内等待读到 TLS 流结束，避免提前关闭底层连接导致转发失败。模拟中途断连的场景仍按测试脚本执行。

远端存储协议测试独立于 `make check`。在仓库根目录执行 `python3 freesia-admin/freesia-system/src/test/fixtures/storage/run.py`。除后端测试环境和 Docker 外，需在当前 Python 环境安装 `pyftpdlib==2.2.0`，并在 `PATH` 提供 `ssh-keygen` 和 `minio` 服务端命令。脚本只在本机回环地址开放临时端口，为 FTP、OpenSSH SFTP 和私有 MinIO 生成一次性身份及临时数据，运行 `RemoteStorageIT` 后回收服务和临时目录。不使用已部署的存储账号或存储桶。

测试必须能捕获实际风险：事务回滚、权限边界、分页、分区裁剪或跨模块协作。构建产物、依赖、日志、凭据和临时参考归档不提交。根文档中英文同步；明确区分已实现、目标和待验证。

提交遵循 [COMMIT_SPEC.zh-CN.md](./COMMIT_SPEC.zh-CN.md) 中的 Conventional Commits 规则。
