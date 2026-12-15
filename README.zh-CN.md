# Freesia

[English](./README.md) | 简体中文

Freesia 是使用 Vue 3、TypeScript 和 Spring Boot 构建的现代化管理系统。

后端中，`freesia-server` 只负责启动和部署配置，业务代码、迁移及资源位于 `freesia-system`；通用技术能力仍在 `freesia-framework`。

## 本地运行

需要 JDK 25、Maven 3.9+、Node 20.19+、pnpm 11 和 Docker。通过 `mvn --version` 确认 Maven 使用 JDK 25。

先准备可访问的 PostgreSQL 18+ 和 Valkey；本地连接使用 `application-dev.yml`，默认端口为 15432、16379，可用 `FREESIA_*` 环境变量覆盖。然后直接启动后端：

```sh
cd freesia-admin
mvn clean package -DskipTests
java -jar freesia-server/target/freesia-admin.jar
```

另一个终端启动前端：

```sh
cd freesia-web
pnpm install --frozen-lockfile
pnpm dev
```

前端：`http://localhost:3000`；后端：`http://localhost:8080`。Vite 将 `/api` 代理到后端。本地 PostgreSQL 和 Valkey 使用 15432、16379 端口，后端配置可通过 `FREESIA_*` 环境变量覆盖。

### 容器测试与生产配置

本地开发保持上述方式：前后端直接运行，后端默认 `application-dev.yml`。根目录的 `docker-compose.yml` 用于完整容器环境，测试与生产共用这一份文件；测试直接指定 `--env-file docker.env`，生产指定 `--env-file docker.prod.env`，不需要额外的 `.env` 文件：

| 运行方式 | 配置入口 | 后端环境 | 应用与依赖 |
| --- | --- | --- | --- |
| 本地开发／测试 | `application-dev.yml` + 本地进程 | `dev` | 本地前后端 + 自行准备的 PostgreSQL／Valkey |
| 容器测试 | `docker.env` | `test` | 容器前后端 + 独立 PostgreSQL／Valkey |
| 生产部署骨架 | `docker.prod.env` | `prod` | 容器前后端 + 独立 PostgreSQL／Valkey |

在仓库根目录构建和启动测试环境：

```sh
docker compose --env-file docker.env config --quiet
docker compose --env-file docker.env up -d --build --wait
# 显式初始化首位管理员，终端隐藏输入密码；不会随容器启动自动创建账号
docker compose --env-file docker.env run --rm freesia-admin bootstrap-admin --username=your-admin
docker compose --env-file docker.env logs -f freesia-admin
```

浏览器访问 `http://127.0.0.1:18080`；前端 Nginx 同源转发 `/api`，Vue history 路由可直接刷新。后端、数据库和 Valkey 不发布宿主机端口，Actuator 不经前端入口暴露。`up --wait` 会等待依赖和应用就绪，但不会初始化管理员或验证账号密码。

应用改动交付前，除 `make check` 外还须执行 `make check-test-docker`。它构建并启动实际 test Compose 环境，要求四个服务全部健康，并检查后端就绪、前端入口、同源受保护 API 及 Actuator 不对外公开。临时集成测试容器或独立 Vite／JAR 环境不能代替此项。命令保留所有卷，不初始化账号；V1 变化后，持久化测试库的旧 checksum 会触发校验失败，须保留原库并使用明确审阅的数据迁移或获准的可丢弃库重建，不能 repair 或关闭校验。

两份环境文件控制项目名、后端 profile、入口、凭据、初始化语言和代理网络；`--env-file` 用于 Compose 变量替换，后端只收到 Compose 明确映射的参数，不会将整份文件作为前端构建参数。测试文件中的口令仅为样例；部署环境变量优先于文件，真实凭据不要提交。

`freesia-test` 和 `freesia-prod` 使用不同容器／网络／卷名，不管理本地开发依赖。停止测试环境用 `docker compose --env-file docker.env down`，数据卷保留；`down -v` 会删除对应环境数据，不要用于需要保留的数据。PostgreSQL 的初始化口令只对空卷生效，修改环境变量不会重置已有账号口令。

代理使用单独网段和固定 Nginx IP，后端只信任该 IP；如网段与主机／VPN 冲突，同时调整环境文件中的 `FREESIA_PROXY_SUBNET` 和 `FREESIA_PROXY_IP`。Nginx 覆盖客户端提供的转发头，不将任意转发链视为可信。当前按直连测试入口解析来源；生产前置 HTTPS 网关时，须另行明确真实来源与代理信任链。

生产配置只提供骨架，当前不执行生产部署。`docker.prod.env` 的数据库和 Valkey 口令留空，部署时通过受保护的环境注入 `FREESIA_DB_PASSWORD`、`FREESIA_REDIS_PASSWORD`。`config` 仅校验配置语法；未提供口令不能初始化空 PostgreSQL 卷，Valkey 也不会以无认证方式启动。生产命令：

```sh
docker compose --env-file docker.prod.env config --quiet
docker compose --env-file docker.prod.env up -d --build --wait
```

默认生产 HTTP 入口仅监听 `127.0.0.1:18081`，供服务器 HTTPS 入口转发；TLS、备份和生产运维配置须在真实部署前完成。不要将未加密的 HTTP 入口直接开放到公网。

PostgreSQL 最低支持版本为 18。实体 ID 契约为数据库生成的 UUIDv7，HTTP 使用 UUID 字符串；计数等非 ID 数值保持数字，不提供旧数据或旧 ID 编码兼容。

后端错误和校验文案按 `Accept-Language`（`zh`／`en`，默认 `zh`）及模块资源文件解析，约定见[开发规范](./specs/DEVELOPMENT_SPEC.zh-CN.md#31-后端国际化)。

### 环境配置与开发数据库

部署配置位于 `freesia-server/src/main/resources/`：`application.yml` 为公共配置，`application-dev.yml`、`application-prod.yml`、`application-test.yml` 分别提供开发、生产、测试环境连接配置。未指定环境时默认 `dev`，连接自行准备的本地依赖。

通过 `SPRING_PROFILES_ACTIVE=prod` 或 `--spring.profiles.active=prod` 切换环境；测试环境选择 `test`，一次只选择一个环境。`prod`／`test` 必须提供 `FREESIA_DB_URL`、`FREESIA_DB_USERNAME`、`FREESIA_DB_PASSWORD`、`FREESIA_REDIS_HOST`；`FREESIA_REDIS_PORT` 默认 6379。生产还须显式设置 `FREESIA_REDIS_PASSWORD`（无认证时显式设空），测试默认无认证；这些环境不会回退到开发库。普通启动和 `bootstrap-admin` 必须使用相同的环境与连接参数。

初始化 SQL 位于 `freesia-system/src/main/resources/db/migration/`：

- `zh/V1__create_product_schema.sql`：中文 SQL 说明、数据库表／字段注释、角色和菜单种子文案；默认选择。
- `en/V1__create_product_schema.sql`：英文注释及英文种子文案。

两份是同一基线的语言选项，只执行一份。首次初始化前设置 `FREESIA_DB_LANGUAGE=en` 选择英文（中文为 `zh`），也可修改公共配置的 `spring.flyway.locations` 指向单个语言目录；不要同时选择两版或扫描父目录。普通启动与 `bootstrap-admin` 保持相同选择，例如：

```sh
export FREESIA_DB_LANGUAGE=en
# 使用英文版初始化，并创建首位超管
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin --username=your-admin
java -jar freesia-server/target/freesia-admin.jar
```

选择影响数据库注释、内置显示文案和账号资料默认语言，不改变角色编码、权限码、路由或 HTTP `Accept-Language` 协商。已有数据库不能靠切换脚本翻译，切换会校验失败。

当前未正式发布的开发阶段每种语言只维护这份 V1，数据库变更同步更新两版，不新增迁移版本。已应用旧基线的临时开发库需要在确认数据可丢弃后手动重建，并重新初始化管理员；不要对需要保留数据的数据库直接执行此操作，也不要用 Flyway repair 或关闭校验绕过差异。迁移文件合并／移动后用 `mvn clean package` 清除旧构建资源。正式发布后冻结基线，再使用版本化增量迁移。

### 个人中心与账号安全

所有已登录账号均可从头像菜单进入原个人中心，不依赖管理菜单权限。个人中心支持可选资料、账号语言和时区；资料联系邮箱与安全邮箱分开保存。顶栏时区选择在语言入口左侧，隐藏入口不清除偏好。配置并启用默认存储后，可裁剪图片并保存为本人的私有头像，无需文件管理权限。服务端校验裁剪结果为小于 2 MiB、宽高均不超过 2048 像素的 PNG。没有可用的默认存储时隐藏上传入口，存储恢复后刷新个人中心即可重新检查。没有头像、文件已删除或读取失败时，本地显示昵称或账号的首字符。

账号可自愿启用 TOTP 和邮箱二次验证。启用需要当前密码及已有另一因素，成功后全端退出。TOTP 使用 SHA1、6 位、30 秒及前后一步，同绑定同一步只能成功一次；绑定成功一次展示 12 枚恢复码，之后仅可查剩余数量。密码正确但尚未完成 MFA 时只返回 300 秒受限 challenge，不发 Access／Refresh。两种因素可并存，登录任选已启用方式，恢复码用于登录或丢失验证器换绑。正常换绑先旧动态码再新动态码；关闭或重生成恢复码需要当前密码＋动态码。重生成保留已有会话并使旧码和在途证明失效。登录页的丢失流程使用当前密码＋一枚恢复码，仅授权受限换绑，确认新绑定后全端撤销。

个人中心验证安全邮箱后取得额外的邮箱直接登录资格；邮箱直接登录不追加 MFA。换绑先验证任一已启用因素，没有因素时验证当前密码，不要求访问旧邮箱。验证码按用途隔离，5 分钟有效、同邮箱同用途 60 秒重发间隔、默认错误 5 次作废。发码只尝试一次，明确未接收才释放间隔，接收不明不自动重发；SMTP 已接收但记录未确认时，页面仍提示发送成功，后台记录警告，保留重发间隔，收到的验证码仍可使用；未知或不合格邮箱的公开发码响应相同，Valkey 不可用时统一返回 503。自助改密保留密码输入原文，按当前 Argon2id 保存并撤销全部会话；安全通知失败单独提示，不回滚已完成的操作。登录审计区分密码、密码加动态码／邮箱码／恢复码，以及邮箱直接登录，并记录阶段和失败结果。

验证设置的查询和修改分别需要自身使用权限及全部数据范围。密码和 MFA 各按账号＋可信 IP 默认 5 次／900 秒／暂停 900 秒；独立 IP 密码请求总量默认不限。保存按新规则重新评估仍有效的事实，已自然到期或消费的状态不复活。管理员重置 TOTP／关闭邮箱因素分别需要 `system:account:reset-totp`／`system:account:disable-email-mfa` 的 M＋目标 D，须填写原因并确认已核实身份；成功保留声明和审计、撤销全部设备，普通管理员不能操作唯一超管。

部署者提供 `freesia.iam.security.keys.current` 与 `freesia.iam.security.keys.versions.v1`，版本如 `v1`，内容为随机 32 字节密钥的标准 Base64。Compose 的 `iam-keys` 卷只读挂到 `/run/secrets/freesia-iam/`，其中同名文件存放对应值。密钥缺失不解除因素，只拒绝依赖该密钥的操作；其他已启用因素和恢复码仍按原用途工作。轮换时先给所有实例提供新旧密钥、将当前版本切到新版本，再用相同数据库配置显式执行：

```sh
java -jar freesia-admin/freesia-server/target/freesia-admin.jar rotate-totp-keys \
  --from-version=v1 --to-version=v2 --spring.profiles.active=test
```

命令逐账号加锁、重加密并审计，保留绑定、恢复码、会话和安全代际；失败账号独立记录失败审计，待确认绑定按当前密钥重加密。所有实例切换新版本后，等待 300 秒让旧在途证明过期，再确认旧版本剩余数量为零，才能从在线实例移除旧钥；仍须保管备份所需旧钥。中断后可显式重跑，常规登录和查询不会隐式轮换。

### 组织、账号与角色授权

系统管理提供组织树、账号查询／开户／资料编辑、角色配置和独立组织调动。组织没有启停状态；每个角色配置一套数据权限、可使用菜单和可分配权限，支持六种范围及按具体功能合并。只有一个内置超管角色和专属根，不能再次分配；普通角色不设等级或所属组织。

管理员开户输入非空初始密码，保持原文、不强制首次改密，可暂不分配角色。角色成员只显示账号查询范围内的身份和可见数量。

管理员直接重置使用 `system:account:reset-password` 的 M＋该操作自己的目标 D，不比较目标完整权限；超管账号受保护。授权管理员在既有账号安全密码行输入非空白新密码，保留原文、不限定 6–32 位；保存后立即成为普通登录密码，并撤销目标全部 Access／Refresh，合法自重置遵守相同规则。不增加临时密码、强制改密、邮件交付或因素重置。

密码哈希、会话代际与成功审计同 PostgreSQL 事务；Valkey 全端撤销沿用保守失败语义，不是跨资源原子事务。数据库／审计失败回滚保留原数据库密码，已撤销会话不补回；基础设施恢复后允许以当前已提交密码重新登录。响应不明不等于回滚，不自动重放；显式重复重置串行执行，以最后成功提交为准。写入失败保留输入，不刷新抽屉。新密码遵循既有正常登录验证链；已启用因素的账号仍须完成二次验证。

自定义角色单删／批删必须先预览影响并确认。预览展示待删角色、账号查询范围内的只读名单和去重可见数量；仅账号查询范围为全部数据时声明名单完整，其他范围不披露范围外身份和数量，可见数量不代表全部影响。删除解除包括范围外账号在内的全部绑定，不要求控制所有持有者。五分钟有效的不透明确认凭据绑定操作者、目标和影响；服务端在管理锁内重新检查当前 M／G／数据范围及完整快照。预览变化或过期整批拒绝（`409`／`10017`），须重新预览；批含内置、不存在或无权目标同样整批拒绝。删除角色、成员／M／G／指定组织解绑及逐角色成功审计在同一 PostgreSQL 事务中完成，失败尝试独立审计。原有会话下次请求失去该角色的授权，其他有效来源保留。

账号启用／停用及单删／批删使用各自 M 和命中目标的 D，不追加角色等级或目标完整授权包含条件。停用撤销全部设备会话；启用后必须重新登录，旧 Access／Refresh 不恢复。超级管理员账号受保护；没有撤销代际的旧版凭证须重新登录。账号状态保留启用、异常和停用；异常为人工标记，不增加自动登录限制。单条和批量删除均须先停用并确认，五分钟预览凭据在执行时复核；任一非法目标整批拒绝。超级管理员账号在后端及列表选择中均受保护。已删除账号不出现在正常查询并解除角色绑定，保留历史审计。账号状态与成功审计同 PostgreSQL 事务，账号行锁串行登录／刷新及管理变更，持久化会话代际防止旧凭证恢复。Valkey 撤销采用保守失败语义而非跨库事务：中间件故障或后续审计／提交失败返回错误、数据库状态回滚，但已撤销会话不补回，可能需要重新登录；结果不明不宣称全部已撤销。

菜单管理沿用既有树表和编辑弹窗，接通查询、新增、编辑、启停、排序与删除；有子节点须先处理下级。菜单定义为全局共享资源，维护各操作要求对应功能及“全部数据”范围。账号导航仍仅显示其可使用菜单，查看维护目录或拥有可分配权限不会扩大导航。外链修改／清空真实保存，清空同时关闭内嵌；非目录页须补齐内部组件或重定向。省略的更新字段保留原值，不把清空过滤为“未修改”。

### 日志审计

在「日志管理」中筛选登录日志、操作审计和 API 访问日志。详情可按 Trace 或会话联查，重置会清除关联条件。每类日志的查询、删除和清空分别检查使用权限和数据范围。组织范围以事件发生时的快照为准，未识别的主体仅对该类日志有全部数据范围的人员可见。授权范围本身不赋予使用权。

单删、批删和整类清空均需确认。批次中有过期或越界记录时整批拒绝。清空要求对应清空权限的全部数据范围，覆盖该类全部在线记录，忽略筛选和分页。删除后显示实际影响条数。清空操作本身仍有审计，新记录可继续写入。删除前不自动备份，未备份的记录可能无法追查。数据库删除不保证立即释放系统磁盘空间。

API 访问日志采集业务请求的路由模板、状态、耗时和来源等元数据，排除日志接口、静态资源、文档和 OPTIONS。请求头原文、查询串及请求和响应正文不入库。`FREESIA_AUDIT_QUEUECAPACITY` 设置进程内队列容量（默认 5000，范围 1–100000）。两个工作线程异步入库，正常关闭时最多等待 5 秒。Micrometer 在 `freesia.audit.api` 下分别统计 `queue.full`、`write.failed`、`capture.failed` 和 `shutdown.dropped`。队列不持久化，故障或停机可能丢失访问日志。登录和管理成功审计仍同步写入。

### 初始化管理员与密码登录

启动前显式初始化首位超管（交互隐藏输入密码，不能传 `--password`）：

```sh
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin --username=your-admin
```

非交互部署添加 `--password-file=/run/secrets/freesia-admin-password`，使用受保护的 Secret 文件；初始化成功后移除初始化秘密。重复／并发执行不会重置账号。没有默认账号、密码或管理员 Token。

初始化与密码登录只校验密码非空且不全为空白，不限制密码长度或字符组合。交互输入为空时，会明确提示并再次隐藏输入，不限制重试次数；可按 Ctrl+C 取消。非交互 Secret 文件为空时明确报错退出，不等待终端输入。

密码登录、当前账号／数据库菜单和当前端退出已接通，登录结果同步审计。Access 默认 30 分钟、固定会话期限 14 天；Refresh 轮换同时更换两种凭据，不改变 sessionId、不延长绝对截止，旧 Refresh 不可重用。既有 Access 按各自期限过期，会话撤销后全部不可用。Argon2id 成本和并发见 `freesia.iam.password`；登录失败默认按账号＋IP 限制。仅在有明确代理时配置 `freesia.web.trusted-proxies`，默认忽略转发头。

浏览器仅在内存保存 Access；登录和刷新响应只返回 Access 与会话信息，不返回 Refresh 明文。持久化 `freesia_refresh` Cookie 为 host-only、HttpOnly、`SameSite=Strict`、`Path=/api/auth`。生产 HTTPS 保持 `freesia.iam.browser-session.cookie-secure=true`，可用 `FREESIA_REFRESH_COOKIE_SECURE` 覆盖；本地 HTTP 开发／测试显式关闭 Secure。登录、刷新和退出须带 `X-Freesia-CSRF: 1`，不要为这些入口开启跨来源携带凭据访问。

浏览器通过 Cookie 恢复有效会话，再查询账号、菜单和权限。仅明确的 Access 过期响应（`401`／`10002`）允许刷新并续接尚未执行的原请求一次，同页并发共享刷新；跨标签认证变更使用 Web Locks 与临时 BroadcastChannel 消息协调，不持久化凭据。浏览器须支持安全上下文中的 Web Locks（生产 HTTPS，本地可用回环 HTTP）。普通网络错误、503 和刷新响应不明不自动重放业务、不清登录。明确会话失效（`401`／`10003`）才结束对应浏览器会话。退出同步到同浏览器其他标签，不影响其他设备。

刷新／退出通过 `X-Freesia-Session` 选择预期会话，同时须有匹配的 Cookie 或 Access 凭据，sessionId 本身不能鉴权。严格一次性刷新已提交、但替换 Cookie 丢失时，可能需要重新登录。迟到响应仍可能覆盖固定名称 Cookie；预期会话校验防止静默恢复其他账号，不保证消除所有 Cookie 可用性故障。

Valkey 启动不可达会拒绝启动；运行故障时存活探针保持可用，就绪探针及依赖请求返回 503，恢复后自动可用。探针为 `/actuator/health/liveness`、`/actuator/health/readiness`。

离线 IPv4／IPv6 归属地沿用旧版两份 xdb；来源、校验值和权利范围说明随资源分发于 `ip2region/README.md`，第三方许可证位于 `META-INF/licenses/`。可在 `freesia.iam.ip-location` 配置受信 `file:` 路径替换；没有后台下载或自动更新。

项目正在开发中。`/api/product` 提供产品信息；账号／角色／菜单编辑及其他管理能力逐步接通。工作台等既有演示保留，不代表真实指标。

### 文件管理与存储

在**配置管理 → 存储配置**中新增本地、数据库、FTP、SFTP 或 S3 兼容配置，测试通过后设为主配置。测试会写入临时对象、读回核对并清理，不切换主配置，也不产生业务文件。配置由所有账号共享，管理操作分别需要对应功能的使用权限和全部数据范围。停用主配置会取消默认目标；没有默认目标时拒绝新上传。修改目录或切换默认目标只影响后续写入，旧文件仍按原位置读取，不自动搬迁。默认或仍有关联对象的配置不能删除。

- **本地**：页面只填相对目录（如 `uploads/photos`）。后端 `FREESIA_FILE_ROOT` 默认为 `${user.home}/.freesia/files`，应使用服务账号独占、可写、非公开的目录。设为主配置或更改主配置目录时，系统会检查目录能否写入或创建；检查失败会保留原配置。这项检查不写文件，不能代替实际的读写测试。Compose 将 `file-data` 持久卷挂到 `/var/lib/freesia/files`，不经静态站点提供内容。多实例须挂载相同的共享目录；更换部署根前须迁移并核对原卷内容。备份时同时保留文件卷和数据库。
- **数据库**：文件内容以不超过 256 KiB 的块写入业务 PostgreSQL，需为数据、WAL 和备份预留空间。分块提交不占用等待整次上传的数据库事务，完整登记前不能读取。
- **FTP**：配置主机、端口、账号、密码、绝对目录及主动／被动模式。使用 UTF-8 路径和二进制传输，服务端须支持 `SIZE`；网络需允许相应数据连接。普通 FTP 不加密，只用于受控网络。
- **SFTP**：配置主机、端口、账号、密码和服务端可见的绝对目录。通过独立可信渠道核对完整 OpenSSH 主机公钥（类型和 Base64 内容），不要填写私钥。公钥不符时拒绝连接。FTP／SFTP 目录须允许创建目录、写入、读取和删除，不接受 `..` 或通配符。
- **S3 兼容存储**：使用私有桶，配置端点、区域、桶、可选前缀、访问密钥对和可选会话令牌。按服务要求启用路径式访问。端点不包含桶名、路径或签名参数；生产使用 HTTPS。已用 MinIO 验证，不代表所有兼容服务。代理使用 5 MiB 分段缓冲，账号需具备桶检查、对象读写、复制、删除及分段上传／中止权限。

**远端凭据**：在各实例提供 `freesia.file.credentials.current`（如 `v1`）和 `freesia.file.credentials.keys.v1`（随机 32 字节的标准 Base64）。Compose 从 `file-keys` 卷只读挂载 `/run/secrets/freesia-file/`；按上述属性名放置同名文件，不将值写入源码或前端。未配密钥时仍可用本地和数据库。配置详情不返回登录身份或秘密；编辑同一端点时留空保留，替换时成对填写账号和密码或访问密钥。清除 S3 会话令牌须显式勾选；更换端点或 SFTP 主机公钥须重填凭据。相同配置、相同端点的新连接（包括旧文件）使用更新后的凭据，其他端点不继承。轮换部署密钥时先向所有实例提供新旧版本，再切换当前版本、重填并验证凭据；历史位置和备份仍依赖的旧密钥须单独保留。

在**系统管理 → 文件管理**中按名称、类型、大小或上传时间筛选。普通上传按实际字节限制，`freesia.file.max-size`（环境变量 `FREESIA_FILE_MAX_SIZE`）默认 `100MB`，即 100 MiB。每次独立上传都生成新记录，保存登记时的上传人和组织；同名、同内容也不合并，调动不改变旧记录。查询、上传、下载（含预览）、发布和删除各自校验使用权限与数据范围。

文件默认私有。在详情中逐个设为公开后，持链接者可匿名读取；转回私有后原链接重新鉴权，但不能收回已下载的副本。被头像等引用不阻止有权删除。批量删除逐项返回结果，删除失败的文件不可读，可在存储恢复后重试。存储操作与数据库不是同一事务；上传失败且清理未完成时，除原上传失败外，还会按对象 ID 单独审计 `file:object:cleanup`。清理失败或结果不明时，应先核对文件状态和对象记录再处理。

**S3 直传和下载**：S3 为默认时可在上传窗口选择直接上传，也可继续走代理。签名端点必须能被浏览器和后端访问。桶的 CORS 仅允许实际前端来源、`PUT` 以及 `If-None-Match`、`Content-Type` 请求头；需支持条件写入、按 ETag 条件复制和预签名下载。浏览器只向存储发送文件和签名所需的请求头，不发送 Freesia 登录凭证。完成时后端重新核对上传人、权限、当前目标、有效期、对象及实际大小。如果显示“上传失败”，再次点击“上传”会重新传送文件。如果显示“暂时无法确认是否上传成功，请重试。”，点击“重试”只会核对并完成原来的上传，不会重传文件或新增第二条记录。

签名 PUT 和下载地址默认有效 30 分钟（`freesia.file.signature-seconds`，单位秒）。下载需按当前下载权限重新申请；转私有或撤权不能撤回已签发的地址，有效期内持有人仍可使用或转发。不要记录或分享带签名的查询参数。每个前缀下的 `.freesia-pending/` 专用于暂存，不存放正式文件。后台默认每分钟检查一次，过期后再等待 5 分钟清理，失败会重试；清理前仍占用配置引用。为每个使用过的暂存前缀设置比签名和最长在途传输更长的过期策略，并为未完成的分段上传设置中止策略。不要对正式文件应用暂存过期策略。

**进程异常退出后的恢复**：先停用目标配置，暂停所有实例对它的上传、头像写入、探测和删除，确认旧进程已退出、没有在途操作。仅停用不等于已停止写入。使用同一数据库、文件卷和部署配置，单次运行：

```sh
java -jar freesia-admin/freesia-server/target/freesia-admin.jar reconcile-file-operations \
  --config-id="$CONFIG_ID" --confirm-writers-stopped
```

命令只处理该配置各历史位置中断的操作，不按时间推测进程已退出。`cleaned` 为已清理的未登记对象数；`retryable` 为改回可重试的中断删除数，这些文件保持不可读，由有权管理员在文件页重试删除。`failed` 非零时命令失败，先核对存储和审计，恢复原位置后再运行。不要并行运行，也不要在恢复期间重新启用配置。

### 发件配置、模板与发送记录

在「配置管理」先建分组，再建 SMTP 账号。只支持连接即 TLS 或强制 STARTTLS，并验证服务器证书与主机名。指定账号试发仅一次；“SMTP 已接收”不代表收件箱送达。账号、分组和模板各操作均需其使用权限及该功能的全部数据范围；记录另需 `system:mail-record:query`。任何长度的收件地址本地部分统一记录为首字符＋一个 `_`＋尾字符，单字符重复作为首尾：`a`→`a_a`、`ab`→`a_b`、`user`→`u_r`；域名完整保留并小写。`x_y` 按同一规则仍为 `x_y`，相同掩码通过独立随机目标编码区分；此格式不保证地址必然改变或不可推断。记录不另存原始收件地址副本，不保存实际正文、附件或 SMTP 原始回应。切账号重试和补写记录不是同一件事，接收不明的邮件不能自动重发。

向后端注入 `freesia.mail.credentials.current`（例如版本名 `v1`）和 `freesia.mail.credentials.keys.v1`（随机 32 字节密钥的标准 Base64），不要在仓库或表单设置密钥。Compose 将项目独立的 `mail-keys` 卷只读挂入后端；部署者在其中提供同名文件。非 Compose 部署也可把文件挂入 `/run/secrets/freesia-mail/`，文件内容为相应值。`freesia.mail.owner-directory` 可指向同一主机各实例共享的专用本地 POSIX 卷；Compose 使用 `mail-owner` 卷并为 JDK 25 的 `flock(2)` 调用启用原生访问；独立 JVM 显式指定 `--enable-native-access=ALL-UNNAMED`，未启用时不推断退出。此锁绑定打开的文件描述，不会因同进程读者关闭另一个描述符而释放。只要任一实例仍可能运行，不得删除、复制、替换、恢复该目录或锁文件。失联、断线或不同文件系统不是进程退出证据；不重投结果不明的邮件。未配密钥仍可启动、预览模板和查询记录，不能加解密相应凭据。轮换时设置新当前版本并保留旧版本，用原编辑入口重填旧凭据、确认版本迁移后才能移除旧密钥；数据库备份的密钥须另行保管。编辑同一认证端点时密码留空保留原凭据；更改主机、端口、加密模式或用户名必须重新输入，以免将旧凭据交给新端点。

`notification.api.MailSender` 的调用方显式传入用途、`zh`／`en`、来源和输入；自定义模板只覆盖同用途同语言的内置模板。后台没有通用群发或重发接口，IAM 通过该公共接口完成安全邮箱、邮箱登录及 MFA 邮件；注册和找回仍未接通。新基线不能直接覆盖已使用的持久库；保留原库和卷，通过经过验证的旁路库接续，不能修改 Flyway 历史绕过校验。

## 验证

```sh
make check
make check-commits BASE_REF=origin/main HEAD_REF=HEAD
```

后端测试显式使用 `test` 环境及临时 PostgreSQL 和 Valkey 容器，不连接本地开发库。前端检查包含 ESLint、TypeScript 和生产构建。

安全 HTTP 回归覆盖 LOST 审计回滚、MFA 账号生命周期，以及因素已验证但登录尚未激活时的密码／因素变更。通过公开 API 检查 Access 与 Refresh 撤销、因素与恢复码保留，以及无关会话不受影响。
生命周期回归验证异常状态账号仍可发起新的 MFA 登录，重新启用后保留因素，但不恢复旧 Access、Refresh 或待验证挑战。
响应丢失回归通过 HTTP 代理丢弃已提交的绑定／恢复码响应，验证重放无法取回原码，重新通过验证器证明后可替换。管理员改密回归在邮箱单因素和两因素账号授权后暂停 Valkey，核对故障期间不发凭证、恢复后可以完成 MFA，显式重试改密也不恢复旧会话。
邮箱回归单独验证既有安全邮箱的额外登录资格、Valkey中验证码过期，以及并发直接登录只能消费一次。验证策略测试使用两个应用实例，检查延长仍有效的窗口会保留此前失败，并在两个实例按新阈值判定。

## 文档

- [前端开发](./freesia-web/README.zh-CN.md)
- [开发规范](./specs/DEVELOPMENT_SPEC.zh-CN.md)
- [提交规范](./specs/COMMIT_SPEC.zh-CN.md)
- [PR 流程](./specs/PR_SPEC.zh-CN.md)
- [贡献指南](./CONTRIBUTING.zh-CN.md)

## 许可证

见[后端 LICENSE](./freesia-admin/LICENSE)和[前端 LICENSE](./freesia-web/LICENSE)。前端构建产物包含 `LICENSE.txt`。
