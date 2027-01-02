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
python3 benchmarks/sql_runner.py "$RUN" --case failureMiss --case failureDay --compare-baseline
make benchmark-clean RUN="$RUN"
```

[场景脚本](./queries.py) 对照 `LogQueries` 和 `LogConditions` 的 SQL 编写，不经过 Java 调用链。变更查询时请同步维护。不传 `CASE` 则运行当前规模支持的全部场景。

| 用途 | CASE |
| --- | --- |
| 详情、首页、跨相同时间戳的游标续页 | `detail`、`latest`、`cursor` |
| 热点账号、单组织、空权限范围 | `hot`、`organization`、`denied` |
| 最后一天、跨月 | `recent`、`crossMonth` |
| 失败、失败且 HTTP 500、另加业务码 500 | `failure`、`failureStatus`、`rare` |
| 失败且 HTTP 503（无匹配）、最后一天失败且 HTTP 500 | `failureMiss`、`failureDay` |
| Trace ID 命中 / 未命中、会话 ID | `trace`、`none`、`session` |
| 路径子串，无匹配 / 全匹配 | `textMiss`、`textMatch` |
| 页码跳转 | `half`、`p90`（90% 深度）、`last`、`offset800k`（仅百万行及以上） |

计时前重新核对清单与实际数据，校验 ID、顺序及精确总数。每个列表分别测量取页（20+1）、精确计数、同一快照下的完整查询，**不能将拆分耗时相加**。单独运行的 EXPLAIN 以 JSON 记录缓冲区及临时块等信息。

跳页的 `page` 仅用于诊断不含计数的正向取页。只有 `full` 使用精确总数从较近的一端取键。

子串、Trace ID、会话 ID、结果、HTTP 状态或业务码筛选的首页，若未取到第 21 条，就用本页行数作为精确总数；否则仍完整计数。`failureDay` 在 10 万行样本中恰好命中 20 条。用 `--compare-baseline` 对比完整语句 `full` 与优化前的 `baseline`，不要用拆分耗时替代。

- `CLIENTS` 从 1（默认）逐级增加至 8、32。通过本地只读套接字使用简单协议，每个客户端每轮执行 `TRANSACTIONS` 次（1–1,000，默认 1），共三轮。先小规模试跑，单条语句限时 150 秒，单个 pgbench 进程限时 900 秒。
- `BENCH_CACHE=warm` 在三轮测量前每个客户端预热一次，不计入样本。`restart` 每轮前只重启隔离实例，每个客户端测一次。**不会清空宿主机缓存。**
- 只采用 `reports/<run>-sql-<UTC>.json` 中标记完成的报告。每轮记录不含初始连接的 TPS、样本量及按最近秩法计算的延迟。P95 至少 100 个样本，P99 至少 1,000 个，否则为 null。不要对分位数求平均。可用的 cgroup 计数包含数据库和压测端，内存峰值覆盖该 cgroup 的生命周期，不是单轮峰值。
- 遇到执行错误或日志不完整即停止。CI 只用 1 万行验证正确性，不评判速度。对照时固定硬件、干净版本、索引装载方式、并发和缓存模式。固定输入反复测量不代表 HTTP 延迟或混合负载容量。

## 分析 HTTP 日志列表的执行计划

清理隔离实例前运行 `python3 benchmarks/sql_runner.py "$RUN" --suite log-plans`。可重复传入 `--case` 指定列表。参见[万行执行计划演练](./evidence/log-plans-10k.md)和[千万行 SQL 归因](./evidence/log-plans-10m.md)。

- 与简单协议基准不同，[诊断脚本](./log_plans.py)绑定 [HTTP 历史时间范围和筛选条件](./http_cases.py)、游标、条数和偏移量。用独立的偏移查询和已核验的数据集校验 20+1 条记录与精确总数。跳页的 `page` **只在诊断时**传入已知总数，保留正反向分支。实际一条语句内执行了哪些分支要看 `full`。
- 每个列表分别检查取页、计数、完整语句的定制计划与通用计划。每个只读会话强制使用其中一种计划，执行一次预编译语句校验结果，再执行一次 JSON EXPLAIN ANALYZE。先看 `Actual Loops`，为零表示未执行。逻辑块访问次数取根节点共享命中与读取之和，不累加嵌套节点，不对独立计时做减法。
- 只使用完整报告。不运行 pgbench 或 HTTP，不模拟 JDBC 自动选计划，不判断延迟达标与否。历史时间范围是基准输入，不是页面默认条件。

使用 `python3 benchmarks/log_costs.py REPORT.json` 离线复核已保存的报告。[查询成本分析](./evidence/log-query-costs.md)将同一条语句中全量计数的共享块访问与其余访问分开。即便单独执行计数开销很大，整句中跳过的计数仍按零计算。

加上 `--buffers`，可分别查看整句、计数及其余部分的[共享块命中与读入](./evidence/log-buffers-10m.md)。读入次数不代表物理磁盘读取次数。

运行 `python3 benchmarks/log_residency.py --scale 100k`（默认 1 万行演练），[对比共享缓冲区大小的影响](./evidence/log-residency-100k.md)。需要支持 cgroup v2 的 Docker。同一个临时库依次按 2、16、16、2 MiB 重启。确认 `benchmarks/reports/*-log-residency.json` 中的 `complete` 为真，再逐项核对 `matched`。执行计划的读入次数与每批 40 次调用的开销分开测量，不能当作 HTTP 响应时间分位数。

## 观察 JDBC 执行计划复用

运行 `python3 benchmarks/failure_reuse.py` 使用 1 万行数据，或加上 `--scale 100k` 复现[组合失败筛选实验](./evidence/failure-reuse-100k.md)。需要 JDK 25、默认 Maven 本地缓存中的 pgJDBC 42.7.15，以及 Docker 可用的 `eclipse-temurin:25-jre-alpine` 镜像。

通过 Unix 套接字装载后，临时 Java 客户端与离线数据库共享回环网络，不映射端口。脚本只替换临时库中的对照数据，结束后清理两个容器。仅查看 `benchmarks/reports/*-failure-reuse.json` 中已完成的报告，核对实际执行计划与计数变化，不用于延迟验收。

## 验证仅覆盖失败日志的时间索引

沿用上面的 JDBC 环境，运行 `python3 benchmarks/failure_index.py` 使用 1 万行数据，或加上 `--scale 100k`。单独运行 `python3 benchmarks/failure_index_writes.py`，在新的 1 万行临时库中轮换写入对照顺序。两个命令都不接受外部数据库，结束后自动清理。

参见[读写对照结果](./evidence/failure-index-100k.md)。检查 `benchmarks/reports/*-failure-index*.json` 的 `complete` 后，再逐次对比查询或逐轮核对写入。执行完成不代表性能达标。

## 验证日志时间单列索引

运行 `python3 benchmarks/log_time_index.py --scale 100k`（默认 1 万行），[对比增加时间索引前后相同的列表查询](./evidence/log-time-index-100k.md)。脚本依次使用四个临时数据库。查看 `benchmarks/reports/*-log-time-index.json` 时，先确认 `complete`，再看 `passed`。这里比较的是共享块访问次数，不是延迟。

## 区分日志维护对查询的影响

运行 `python3 benchmarks/log_maintenance.py --scale 100k`（默认 1 万行），[对比顺序追加和历史补写](./evidence/log-maintenance-100k.md)在删除前后的查询开销。每个临时库分别复制出四份，测试不维护、仅 ANALYZE、仅 VACUUM 和两者一起执行。先确认 `benchmarks/reports/*-log-maintenance.json` 中的 `complete` 为真。结果不代表维护成本或响应时间。

## 验证日志按日汇总

沿用上面的 JDBC 环境，运行 `python3 benchmarks/slice_summaries.py --scale 100k`，省略参数时使用 1 万行。仅使用临时库。先检查 `benchmarks/reports/*-slice-summaries.json` 的 `complete`，再查看 `passed`。[静态读取对照](./evidence/slice-summaries-100k.md)包含未汇总的尾段和回表查询，单列构建成本，不评估写入维护。

对完整报告运行 `python3 benchmarks/slice_routing.py REPORT.json`，离线比较查询前的选择规则。[回退分析](./evidence/slice-routing-100k.md)将回退原句计为零收益，不算目标达标。

## 验证 URI 搜索首页

运行 `python3 benchmarks/uri_scan.py` 使用 1 万行临时数据，或加上 `--scale 100k` 复现 [10 万行窗口计数对照](./evidence/uri-scan-100k.md)。脚本会标记少量 URI 以验证边界，结束后清理临时环境。只分析 `benchmarks/reports/*-uri-scan.json` 中已完成的报告。完成仅代表结果校验通过，不代表性能达标。

运行 `python3 benchmarks/uri_cover.py --scale 100k`（默认 1 万行），[分别核对先取主键和新增覆盖索引的效果](./evidence/uri-cover-100k.md)。脚本先后使用两个临时数据库。查看 `benchmarks/reports/*-uri-cover.json` 时，先确认 `complete`，再看各组的 `passed`。这里比较的是共享块访问次数，不是延迟。

## 对比筛选计划与索引成本

```sh
python3 benchmarks/filter_runner.py codes --scale 100k --clients 8 --transactions 15
python3 benchmarks/filter_runner.py uri --scale 100k --clients 8 --transactions 15
```

[每组试验](./filter_runner.py)依次新建并销毁独立离线库（仅 `10k` 或 `100k`，`after`），不接受已有运行编号或外部数据库。每组计时前均与原查询核对有序结果和精确总数。示例每轮 120 个样本，可计算 SQL P95，不计算 P99。

- `codes`：先在 V1 上对比原首页查询和窗口计数，再分别为原查询测试复合索引、仅含失败记录的局部索引。`bound_plans` 对同一失败条件强制使用定制和通用计划，仅用于诊断，不代表 JDBC 实际选用的计划。
- `uri`：先在 V1 上对比字面子串匹配和 LIKE，再为**相同的 LIKE** 测试三元组 GIN 索引。仅该临时库启用 `pg_trgm`。[固定搜索词](./filter_queries.py)不含通配符，不能据此认定任意用户输入都等价。

只看已完成的 `reports/*-filters.json`，分开比较执行计划、预热后的 pgbench 结果与写入成本。`build` 记录普通建索引的耗时、WAL、体积和提交前持有的表锁，不代表线上迁移停写时间。一次检查点后，`writes` 连续回放三批各 1 万行，生成新的 ID 和跟踪标识。表增长与整页写入会影响后续批次，须按相同批次对比。WAL 增量覆盖整个实例，单连接批量写入不代表持续或混合负载吞吐。

对完整的 URI 报告运行 `python3 benchmarks/uri_costs.py REPORT.json`，即可[离线核对每个搜索词的三份计划及对应批次的写入成本](./evidence/uri-costs-100k.md)。只有实际执行了索引扫描才算使用 GIN。单轮不足 100 个样本时不显示 SQL P95。

## 测量已登录的 HTTP 查询

使用干净的工作区，无需本机安装 k6、Node，也不依赖已保留的数据集或运行中的应用。

```sh
make benchmark-http                                          # 1 万行，全部可用场景
make benchmark-http SCALE=100k INDEX_BUILD=after BENCH_LANGUAGE=zh CASE=cursor CLIENTS=8 TRANSACTIONS=125
```

[运行器](./http_runner.py) 从当前工作区构建后端，在独立 Docker 内部网络启动 PostgreSQL 18.4 和 test 环境后端（各 2 CPU、768 MiB）、Valkey 8.1.6（1 CPU、128 MiB）与 k6 1.6.1（1 CPU、256 MiB）。不映射端口、不接收外部目标、不共享数据卷。先运行 Flyway 和 `bootstrap-admin`，再装载数据。仅在临时库将初始清理阈值延长至 365,000 天，防止历史样本被定时清理。规模、空间和大样本确认规则同上。

- [预检](./k6/preflight.ts) 通过 HTTP 创建普通账号，验证未登录返回 401、授权前返回 403、授权后可查询全局访问日志但不可查询操作日志。SQL 基准另有权限范围和筛选组合，HTTP 场景以[接口清单](./http_cases.py)为准。所有列表均使用固定历史窗口，排除本轮产生的日志。
- 每个场景每位虚拟用户先预热一次，再运行[三轮固定请求量测试](./k6/trial.ts)。并发 1、8 或 32，每位用户每轮请求 1–1,000 次，默认均为 1。每轮共用一个新登录的普通账号会话。登录和获取真实游标不计时。单次请求超时 150 秒，单轮测量限时 15 分钟。
- 每次请求校验 HTTP 状态、业务码、有序 ID 和事件结果，列表还需与[独立 SQL](./http_cases.py) 的页码、游标边界及精确总数一致。日志接口避免递归写入访问日志；带筛选的查询及详情必须逐次提交成功的操作审计，且 Trace ID 唯一。错误、缺失或丢弃迭代、审计不一致都会使本次测试无效。
- 只采用标记完成的 `reports/<run>-http.json`。延迟取 k6 响应耗时（发送、等待、接收），不含建连、代理或浏览器耗时。吞吐从场景开始算至最后一次校验完成。分位数采用 k6 Trend，与 SQL 的样本下限相同，但算法不是最近秩法。CPU 计数含准备阶段，内存峰值覆盖容器生命周期。运行完成不代表容量或延迟达标，深页单独评估，不对分位数求平均。

退出时自动删除本轮容器、匿名卷和网络。若被强制终止，用 `docker ps -a --filter label=org.freesia.http=freesia-http-<run>` 检查容器及同名网络，只清理核实属于本轮的资源及匿名卷。报告与凭据不提交。

## 测量发送记录分页

```sh
make benchmark-prepare SCALE=100k INDEX_BUILD=after
RUN=YOUR_RUN_ID
python3 benchmarks/sql_runner.py "$RUN" --suite mail --compare-baseline --clients 8 --transactions 125
make benchmark-clean RUN="$RUN"
python3 benchmarks/http_runner.py --suite mail --scale 100k --clients 8 --transactions 40
```

`100k` 数据集包含 **1 万条发送记录**，不是 10 万条。每 10 封邮件中有 1 封包含两位收件人，每 20 封有 1 封重试，不会实际发信。可用 `--case` 选择首页（`mailFirst`）、下一页（`mailNext`）、按页码跳转（`mailHalf`、`mail90`、`mailLast`）、90% 深度后续页（`mailContinue`）、发件账号筛选（`mailSender`）或无匹配（`mailEmpty`）。

- [SQL](./mail_queries.py) 对比含精确总数的完整语句。仅为查询发生变化的场景提供正向 OFFSET 对照（`baseline`）。游标查询多取一封邮件。计时外使用[独立查询](./mail_records.py)核对邮件顺序、最后一次发件账号、尝试次数及有序脱敏收件人。
- HTTP 在计时前获取上一页的游标，检查权限，逐次核对响应及异步访问日志。本套件仅用于诊断，未设定发送记录的延迟预算，每轮 320 个样本不足以评估 P99。

## 测量品牌与模板读取

```sh
make benchmark-hot BENCH_LANGUAGE=zh CLIENTS=8 TRANSACTIONS=125
python3 benchmarks/http_runner.py --observe --case latest --case cursor --clients 8 --transactions 125
```

[热点测试](./hot_reads.py)只用 1 万行数据集。对比匿名读取品牌（`brand`）、登录模板详情（`builtin`）、全部内置模板（`catalog`）、单语言内置模板（`localized`）和空的自定义列表（`custom`）。预检设置不同的中英文产品名，只授予模板查询权限，验证无法读取管理端品牌配置。按仓库内置目录核对模板标识、主题和语言。每次探测和计时请求都须匹配异步访问日志，且 Trace ID 唯一。

- 先确认单独登录不读品牌，再为每个场景串行发起三次独立单请求，不计入计时。品牌表由数据库约束为单例，`serial` 记录每次 SELECT 次数和重复占比 `sum(max(calls_i - 1, 0)) / sum(calls_i)`（无读取时为 null）。这不是耗时降幅。不能从并发总量反推请求内重复次数，也不能用归一化 SQL 推断一般查询的参数值。
- 热点测试自动开启[观测](./http_metrics.py)，日志测试可选。仅在隔离环境开启语句统计及 Actuator 指标。热点场景记录品牌查询次数、共享缓冲块和执行时间。`gc_pause` 记录观测窗口内整个 JVM 的 GC 暂停次数与累计毫秒数，不能归因到某个请求。Hikari 获取连接耗时并非纯排队时间。PostgreSQL 每隔 100 ms 加轮询开销采样活跃 TCP 会话和锁等待。无活跃样本时锁样本为 null，观察到零次也不能排除锁竞争。观测窗口包含准备阶段，可能包含审计和后台任务，仅比较观测配置一致的结果。

## 对照混合只读与业务读写负载

```sh
python3 benchmarks/http_runner.py --suite mixed --language zh
python3 benchmarks/http_runner.py --suite mixed --scale 100k --index-build after --seconds 50
python3 benchmarks/http_runner.py --suite mixed --scale 100k --index-build after --seconds 50 --writes
```

[固定速率配置](./mixed_reads.py)每秒计划发起 20 次查询：首页 5 次、详情 4 次、游标续页 3 次，热点账号、最后一天、组合失败条件、无匹配各 2 次。每个 [k6 场景](./k6/mixed.ts)独占 4 个虚拟用户，错峰启动，不等上一次响应返回才调度下一次。先预热 5 秒，再跑三轮，每轮 10–600 秒（默认 10 秒）。每轮使用新的读取会话，登录和获取真实游标不计时。只读请求仍写入操作审计。

加上 `--writes` 后，独立写入会话和额外 4 个虚拟用户每秒通过真实 HTTP 接口创建 2 个停用的邮箱分组。七路读取速率不变。写入账号仅有创建权限，不发送邮件。固定速率测试含预热在内，临时库最多新增 3,610 个分组。

- 预热和每轮结束后[逐笔核对](./mixed_writes.py)返回的 UUID 和跟踪标识是否匹配已提交的分组、创建人、操作审计与 POST 访问日志。仅异步访问日志可延迟到达（最多等待 10 秒），不重试写入。`createGroup` 只保存汇总指标，不保留回执标识。
- 使用相同的干净版本、数据集、硬件和时长，依次运行最后两条命令。按读取场景逐轮对照，单独报告写入延迟与吞吐。这只测一种配置操作，不代表通用写入能力。
- 在 `reports/*-http.json` 中分开查看预热 `warmup` 和各轮 `results[].cases`。对照计划到达率、实际迭代完成率、HTTP 请求速率和校验成功吞吐。后三者统一按完整窗口计算，若有未完成的请求，延长至最后一次校验结束。**每场景每轮**至少 100 个样本才显示 P95，至少 1,000 个才显示 P99。上面的 50 秒示例只够评估 P95。
- 请求缺失或多发、丢弃迭代、超时、其他 HTTP 失败、返回内容错误、审计对不上，均判为无效。k6 缺少 cgroup 指标、CPU 被限流、CPU 用量或生命周期内存峰值达到上限的 90%、启动延迟达到 100 毫秒，均停止测试。这些检查不能排除宿主机资源争用。
- 观测包含准备阶段。PostgreSQL 记录采样时未结束事务的最大年龄（毫秒），包括事务内空闲时间，不能代表每笔事务的完整耗时。本测试不同于下方固定并发的 v1 验收。报告完整不代表容量达标。

### 对照混合读写期间的日志归档

```sh
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --archive control
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --archive run
```

在相同的干净版本与硬件上串行执行。核对数据集摘要、语言、规模、索引构建方式、负载和资源限制。两组均在主样本之外[额外装入三个 UTC 自然日](./datasets/archive.sql)的访问日志，每天 30,001 条。数据集统计描述追加前的主样本。前台查询仍只覆盖 2025 年 9 至 12 月。两组使用内置 PostgreSQL 存储和独立账号，该账号仅有访问日志查询与归档权限。

- 仅 `run` 组在每轮计时开始 1 秒后由独立 k6 用户通过 HTTP 提交一次归档，不预热归档、不重试、不计入前台速率。常规后台任务按**入库时间**依次归档 2025 年 8 月 1、2、3 日。前台核对结束后最多额外轮询 30 秒。
- [逐轮核对](./mixed_archive.py)提交跟踪标识、人工提交与系统完成审计、原始记录摘要、归档覆盖关系和 31 个 ZIP 分卷中的有序事件，同时校验存储对象及清单摘要。对照组不得产生归档。两组都不删除在线记录。
- 按场景对照整轮延迟。在 `results[].archive` 中区分排队时间 `queue_ms` 和执行时间 `running_ms`。`overlapping_reads` 和 `overlapping_writes` 必须均大于零，按本轮操作审计事务在后台任务执行期间的启动次数统计，不计排队期间的请求。短暂重叠不能证明归档期间的尾延迟、持续处理能力或清理性能。

### 对照混合读写期间的定时清理

```sh
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --cleanup control
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --cleanup run
```

在相同版本、硬件、数据集摘要与 UTC 调度日期下串行执行，不与 `--archive` 混用。两组均启用 PostgreSQL 事务提交时间记录，在主样本之外[额外装入 96,005 条历史访问日志](./datasets/cleanup.sql)。此模式每轮默认且最少 20 秒。

- 每轮计时期间首次成功创建分组后，[运行器](./mixed_cleanup.py)仅在临时 HTTP 库重置上次调度完成日期，模拟错过 03:00 UTC 的定时任务，不调整时钟。保留期固定为 180 天，清理天数必须严格大于保留期，三轮截止时间依次为 2025 年 8 月 2、3、4 日 03:00 UTC。实验期间避免跨越 03:00 UTC。
- 两组均要求常规后台任务更新调度完成日期，最多额外轮询 30 秒。`control` 禁用清理，`run` 仅由后台任务每轮删除 32,001 条（32 个满批和 1 条尾批），均不自动归档。逐轮核对每批系统审计、三类主样本日志数量及保留批次的有序摘要。恰好在截止时刻及其后 1 微秒入库的记录，即使事件时间早于截止时刻也必须保留。
- `results[].cleanup` 中，`cycle_ms` 包含轮询间隔；`batch_ms` 累加删除事务从启动到提交的时间，不是单条 DELETE 的耗时。分开统计两种区间内启动的前台操作审计事务。清理周期内必须同时有读和写，删除事务内至少有一次读**或**写。`batch_writes` 为零表示未观测到写入与删除事务直接重叠。整轮分位数不能代表清理期间的延迟或容量。

### 诊断持续加压后的恢复情况

```sh
python3 benchmarks/http_runner.py --suite mixed --writes --recovery --language zh
python3 benchmarks/http_runner.py --suite mixed --writes --recovery --scale 100k --index-build after --seconds 50
```

与归档、清理分开执行。预热 5 秒后运行三轮，每轮[连续七个窗口](./mixed_recovery.py)。`--seconds` 指**每个窗口**的时长（10–90 秒，默认 10 秒）。第二条命令每轮计划 350 秒、13,200 次请求。只测预设的负载，不寻找系统极限。

| 窗口 | 基线 | 加压 | 峰值 | 持续峰值 | 降载后第 1–3 窗（每窗） |
| --- | ---: | ---: | ---: | ---: | ---: |
| 每秒读取 | 20 | 40 | 60 | 60 | 20 |
| 每秒写入 | 2 | 4 | 6 | 6 | 2 |

- 每路独占一个 [k6 调度器](./k6/steps.ts)和 4 个虚拟用户，`GOMAXPROCS=1`。不同于固定速率测试，各路同时启动，经过各自的一个请求间隔后首次发起。轮内共用会话和游标，窗口之间不暂停、不重启、不查询审计。每轮结束后核对回执，含预热全程最多创建 6,490 个分组。
- 在 `results[].windows[].cases` 查看各路指标。按计划启动时间归入窗口，含右端点。速率计入各窗口尾部请求的处理时间，窗口耗时可能重叠。分窗计数须与整轮一致。若丢弃迭代，只能确定所属场景，后续分窗不再可靠，整组作废。压测端仍执行相同检查。CPU、连接池和数据库观测覆盖**整轮**，含准备阶段。
- `results[].recovery` 只参考下方七路读取的 P95。输入有未提交的改动或任一读取窗口缺少 P95 时标为 `insufficient`，每窗至少 50 秒才能保证各路都有 100 个计划样本。`first_exceedance` 标记首次超出参考值的窗口，不是精确时刻。基线已超出、全程未超出或持续峰值时已回到参考值内，均不能证明降载后恢复。
- 仅当基线正常、持续峰值窗口仍超出参考值时，才判断降载后是否恢复。要求连续两个窗口均未超出，且后续不再超出。`confirmed_after_ms` 从计划降载时刻算至第二个正常窗口结束，包含尚未完成的校验；未确认时为 null。此时间只精确到窗口，不代表写入或 P99 预算、固定并发验收或容量结论。

## HTTP 延迟预算 · v1

[目标值](./http_budget.py)单位为毫秒，不代表实测容量。固定资源，使用干净版本，预热后并发 8，每个场景三轮，**每轮至少 1,000 次**。列表每页 20 条，含精确总数。

| 场景 | P95 | P99 |
| --- | ---: | ---: |
| 公开品牌 | 100 | 200 |
| 日志详情及全部模板场景 | 150 | 300 |
| 首页与游标连续翻页 | 300 | 600 |
| 热点账号 | 400 | 800 |
| 时间范围 | 500 | 1,000 |
| 组合筛选与无匹配 | 600 | 1,200 |
| 任意深跳页，单独评估 | 1,500 | 3,000 |

完整报告的 `latency_budget.cases` 按轮依次比较两项分位数：均在预算内为 `within`，任一超出为 `exceeded`，输入有未提交改动、并发不符或样本不足为 `insufficient`。不对各轮分位数取平均。小样本仅验证工具。对外声明容量之前，须在同一版本和硬件上使用 `INDEX_BUILD=after` 验证千万与亿行的全部相关场景，并另行完成混合负载验收。

### 复现与复核 v1 基线

在 `bcf22ce450575fd3a12aabc903ed75918c3a0053`（#112）的**干净工作树**中依次执行两组万行演练。原始 JSON 仅保留在本地。

```sh
python3 benchmarks/http_runner.py --suite logs --scale 10k --language en --index-build after --observe --clients 8 --transactions 125
python3 benchmarks/http_runner.py --suite hot --scale 10k --language en --index-build after --observe --clients 8 --transactions 125
```

在包含[离线复核工具](./http_baseline.py)的工作树中，分别传入报告路径、预期套件和固定版本：

```sh
BASE=bcf22ce450575fd3a12aabc903ed75918c3a0053
python3 benchmarks/http_baseline.py LOGS_REPORT.json --suite logs --scale 10k --revision "$BASE"
python3 benchmarks/http_baseline.py HOT_REPORT.json --suite hot --scale 10k --revision "$BASE"
```

工具核对数据集输入指纹、服务资源上限、场景与轮次完整性、审计数量及 v1 预算。口径不符时拒绝生成结果，**有效但超预算的轮次照常展示**。使用原始精度判断，Markdown 只显示两位小数。硬件、镜像 ID 和资源观测另行记录。报告本身不能证明宿主机没有其他负载。

- **万行**：13 个日志场景、5 个热点场景，合计 54,000 次计时请求。仅验证流程，不评估容量。
- **千万和亿行**：须另行授权。日志命令使用对应的 `--scale` 和同值的 `--confirm-large`，再按相同规模复核。每组必须包含 `offset800k` 在内的 14 个场景，共 42,000 次计时请求。热点套件仍只用万行。保留超时与中断记录，不以跑通的子集替代全量结果。
- 对超预算场景再做数据库和运行时诊断。不单凭逻辑块增加判断用户体验退化。保留精确分页、鉴权和审计校验，混合负载独立验收。

### 中断记录

[千万行诊断，2026-12-31](./evidence/http-v1-10m.md)：完成 18/42 轮。首页、游标续页、热点账号各三轮均超预算，详情、最近一天和跨月范围均在预算内。失败组合筛选首轮触及 15 分钟上限，仅完成 185/1,000 次，丢弃 807 次，另有 8 次未计入两者。其余 23 轮未启动。**不能据此宣称千万行达标。**

若报告以 `InvalidTrial` 结束，在对应规模的离线复核命令后加 `--diagnose-interruption`。该模式仅输出此前连续通过审计的轮次和中断轮计数，退出码为 **1**。默认复核仍拒绝不完整的报告，不输出表格。

### 超时后继续采集后续日志场景

[#115 万行演练](./evidence/http-v1-10k-rehearsal.md)：54 轮全部通过严格复核，均在 v1 预算内。本次未触发真实超时，之前的千万行测试仍未完成。

[#115 千万行超时诊断](./evidence/http-v1-10m-timeouts.md)：14 个场景均已启动。42 轮中 12 轮在 v1 预算内、21 轮超预算、3 轮超时、6 轮跳过。失败组合筛选和两种 URI 搜索均超时，这三轮已启动的 477 次请求均有成功审计。**整套测试未通过严格复核。**

[逐轮成本与同门槛对照](./evidence/http-round-costs-10m.md)：对已保存且开启观测的日志报告执行 `python3 benchmarks/http_round_costs.py REPORT.json --scale 10m --revision COMMIT`，填写报告对应的规模和完整提交哈希。逐轮对照 v1 预算差值、CPU、限流和连接获取耗时。报告不完整时退出码为 **1**，无效时为 **2**，不能代替严格验收。

[相同请求能否合并查询？](./evidence/log-coalescing.md) 运行 `python3 benchmarks/log_coalescing.py`，离线比较不同就绪顺序与等待上限。仅推算最多能省下多少条列表 SQL，不代表实测重复率或接口延迟。

在**包含此选项的干净新版本**上，给上方日志运行命令追加 `--continue-on-timeout`。先做万行演练，复核时指定新版本，不与 #112 的基线拼接。默认仍在首个无效轮次停止。

- 仅当计时轮达到 15 分钟、k6 计数一致且无校验错误时才允许继续。运行器等待**所有已启动请求**（包括中断请求）各自对应一条成功且追踪号唯一的操作审计，轮询期限为 150 秒。核对后跳过该场景剩余轮次，不重试，预热下一场景。预检、预热、请求、审计或进程失败仍会停止。
- 只要发生此类超时，`complete` 就保持为 `false`，不生成整套预算比较，退出码非零。遍历结束后，`--diagnose-interruption` 逐轮核对全量报告，单列超时与跳过情况，只对完整通过审计的轮次输出比较（退出码 **1**）。服务端有审计不代表客户端已收到完整响应。
