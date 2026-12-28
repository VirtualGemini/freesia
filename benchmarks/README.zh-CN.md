<h1 align="center">Freesia · SQL 与 HTTP 性能基准</h1>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

使用仓库的[中文](../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql)或[英文](../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) V1 生成合成数据。**行数校验通过不代表性能达标。** 使用 `benchmark-sql` 测量数据库语句，使用 `benchmark-http` 测量真实登录后的接口请求。

## 运行

准备 Git、Make、Python 3.9+ 和本地 Docker，在仓库根目录执行：

```sh
make benchmark-smoke                    # 1 万条访问日志，完成后自动清理
make benchmark-smoke BENCH_LANGUAGE=zh
python3 -m unittest discover -s benchmarks -v
```

如需检查数据，可保留独立实例，结束后按输出的运行编号清理：

```sh
make benchmark-prepare SCALE=100k
make benchmark-clean RUN=YOUR_RUN_ID
```

每个离线数据集仅创建一个 PostgreSQL 18.4 容器（2 CPU、768 MiB），使用独立匿名卷和 Unix 套接字，不联网、不映射端口、不接收外部数据库地址、不挂载应用数据卷。失败自动清理。若会话中断，可用 `docker ps --filter label=org.freesia.benchmark=dataset` 查找 `freesia-bench-…` 后的运行编号。清理时同时核对容器名称和标签。

## 规模与校验

- `SCALE` **只计算** `freesia.sys_api_log` 的行数：`10k`、`100k`、`1m`、`10m`、`100m`。百万行及以上仅在获准的隔离环境执行，须将 `CONFIRM_LARGE` 设为相同规格。CI 只用 `10k`。
- `INDEX_BUILD=during` 在装载时同步维护索引（`10m` 及以下默认）。`INDEX_BUILD=after` 在装载后逐个创建访问日志二级索引（`100m` 默认），减少随机写入。两种模式都保留主键、约束和 WAL。重建后核对 V1 索引定义、注释和可用状态。索引紧凑度可能不同，横向比较要使用相同的 `index_build`，不把造数耗时作为写入基准。
- 装载前检查仓库所在文件系统和 Docker 数据卷，两者均需预留 2 GiB 加每行 2,048 字节（`100m` 约 193 GiB）。这是预检下限，不是空间上限。先实测小样本，另为快照和并发任务预留空间。
- 固定种子 42，UTC 时间窗口为 `[2025-09-03, 2026-01-01)`。最后一天和最活跃账号各占 20%，匿名占 5%，失败占 0.1%。每页 20 条时，同一时间戳跨越分页边界，校验按偏移量和游标取出的 ID 及顺序一致。
- 对照数据另计：20 个组织、禁用账号（10%，最多 10 万）、登录日志、操作日志、文件元数据和发件记录（各 10%，最多 100 万）。邮件包含重试和多收件人，不读写真实文件、不发信、不使用真实登录凭据。

查看 `benchmarks/reports/<run-id>.json` 获取提交版本、输入是否有未提交改动、SQL 输入和分页指纹、镜像、行数、校验结果、表与索引大小及 WAL 生成量。WAL 为累计量，不代表磁盘峰值。对比时使用干净版本和相同规格，SQL 指纹包含所选迁移文件。Git 忽略本地报告。

## 测量访问日志查询

在 macOS 或 Linux 下，将 `YOUR_RUN_ID` 替换为造数命令输出的编号。即使测量失败，也要清理保留的实例。

```sh
make benchmark-prepare SCALE=10k
RUN=YOUR_RUN_ID
make benchmark-sql RUN="$RUN" CASE=latest CLIENTS=8 TRANSACTIONS=125
make benchmark-sql RUN="$RUN" CASE=detail BENCH_CACHE=restart
make benchmark-clean RUN="$RUN"
```

[场景脚本](./queries.py) 对照 `LogQueries` 和 `LogConditions` 的 SQL 编写，不经过 Java 调用链。变更查询时请同步维护。不传 `CASE` 则运行当前规模支持的全部场景。

| 用途 | CASE |
| --- | --- |
| 详情、首页、跨相同时间戳的游标续页 | `detail`、`latest`、`cursor` |
| 热点账号、单组织、空权限范围 | `hot`、`organization`、`denied` |
| 最后一天、跨月、失败记录、无匹配 | `recent`、`crossMonth`、`rare`、`none` |
| 页码跳转 | `half`、`p90`（90% 深度）、`last`、`offset800k`（仅百万行及以上） |

计时前重新核对清单与实际数据，校验 ID、顺序及精确总数。每个列表分别测量取页（20+1）、精确计数、同一快照下的完整查询，**不能将拆分耗时相加**。单独运行的 EXPLAIN 以 JSON 记录缓冲区及临时块等信息。

- `CLIENTS` 从 1（默认）逐级增加至 8、32。通过本地只读套接字使用简单协议，每个客户端每轮执行 `TRANSACTIONS` 次（1–1,000，默认 1），共三轮。先小规模试跑，单条语句限时 150 秒，单个 pgbench 进程限时 900 秒。
- `BENCH_CACHE=warm` 在三轮测量前每个客户端预热一次，不计入样本。`restart` 每轮前只重启隔离实例，每个客户端测一次。**不会清空宿主机缓存。**
- 只采用 `reports/<run>-sql-<UTC>.json` 中标记完成的报告。每轮记录不含初始连接的 TPS、样本量及按最近秩法计算的延迟。P95 至少 100 个样本，P99 至少 1,000 个，否则为 null。不要对分位数求平均。可用的 cgroup 计数包含数据库和压测端，内存峰值覆盖该 cgroup 的生命周期，不是单轮峰值。
- 遇到执行错误或日志不完整即停止。CI 只用 1 万行验证正确性，不评判速度。对照时固定硬件、干净版本、索引装载方式、并发和缓存模式。固定输入反复测量不代表 HTTP 延迟或混合负载容量。

## 测量已登录的 HTTP 查询

使用干净的工作区，无需本机安装 k6、Node，也不依赖已保留的数据集或运行中的应用。

```sh
make benchmark-http                                          # 1 万行，全部可用场景
make benchmark-http SCALE=100k INDEX_BUILD=after BENCH_LANGUAGE=zh CASE=cursor CLIENTS=8 TRANSACTIONS=125
```

[运行器](./http_runner.py) 从当前工作区构建后端，在独立 Docker 内部网络启动 PostgreSQL 18.4 和 test 环境后端（各 2 CPU、768 MiB）、Valkey 8.1.6（1 CPU、128 MiB）与 k6 1.6.1（1 CPU、256 MiB）。不映射端口、不接收外部目标、不共享数据卷。先运行 Flyway 和 `bootstrap-admin`，再装载数据。仅在临时库将清理阈值延长至 365,000 天，防止历史样本被定时清理。规模、空间和大样本确认规则同上。

- [预检](./k6/preflight.ts) 通过 HTTP 创建普通账号，验证未登录返回 401、授权前返回 403、授权后可查询全局访问日志但不可查询操作日志。仅 SQL 使用的 `organization` 和 `denied` 不是 HTTP 筛选条件。所有列表均使用固定历史窗口，排除本轮产生的日志。
- 每个场景每位虚拟用户先预热一次，再运行[三轮固定请求量测试](./k6/trial.ts)。并发 1、8 或 32，每位用户每轮请求 1–1,000 次，默认均为 1。每轮共用一个新登录的普通账号会话。登录和获取真实游标不计时。单次请求超时 150 秒，单轮测量限时 15 分钟。
- 每次请求校验 HTTP 状态、业务码、有序 ID 和事件结果，列表还需与[独立 SQL](./http_cases.py) 的页码、游标边界及精确总数一致。日志接口避免递归写入访问日志；带筛选的查询及详情必须逐次提交成功的操作审计，且 Trace ID 唯一。错误、缺失或丢弃迭代、审计不一致都会使本次测试无效。
- 只采用标记完成的 `reports/<run>-http.json`。延迟取 k6 响应耗时（发送、等待、接收），不含建连、代理或浏览器耗时。吞吐从场景开始算至最后一次校验完成。分位数采用 k6 Trend，与 SQL 的样本下限相同，但算法不是最近秩法。CPU 计数含准备阶段，内存峰值覆盖容器生命周期。运行完成不代表容量或延迟达标，深页单独评估，不对分位数求平均。

退出时自动删除本轮容器、匿名卷和网络。若被强制终止，用 `docker ps -a --filter label=org.freesia.http=freesia-http-<run>` 检查容器及同名网络，只清理核实属于本轮的资源及匿名卷。报告与凭据不提交。
