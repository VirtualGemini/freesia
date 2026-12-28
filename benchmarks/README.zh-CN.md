<h1 align="center">Freesia · 性能测试数据集</h1>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

使用仓库的[中文](../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql)或[英文](../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) V1 生成合成数据。**行数校验通过不代表性能达标。** 以下命令不计时 SQL，也不发起 HTTP 请求。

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

每次运行仅创建一个 PostgreSQL 18.4 容器（2 CPU、768 MiB），使用独立匿名卷和 Unix 套接字，不联网、不映射端口、不接收外部数据库地址、不挂载应用数据卷。失败自动清理。若会话中断，可用 `docker ps --filter label=org.freesia.benchmark=dataset` 查找 `freesia-bench-…` 后的运行编号。清理时同时核对容器名称和标签。

## 规模与校验

- `SCALE` **只计算** `freesia.sys_api_log` 的行数：`10k`、`100k`、`1m`、`10m`、`100m`。百万行及以上仅在获准的隔离环境执行，须将 `CONFIRM_LARGE` 设为相同规格。CI 只用 `10k`。
- `INDEX_BUILD=during` 在装载时同步维护索引（`10m` 及以下默认）。`INDEX_BUILD=after` 在装载后逐个创建访问日志二级索引（`100m` 默认），减少随机写入。两种模式都保留主键、约束和 WAL。重建后核对 V1 索引定义、注释和可用状态。索引紧凑度可能不同，横向比较要使用相同的 `index_build`，不把造数耗时作为写入基准。
- 装载前检查仓库所在文件系统和 Docker 数据卷，两者均需预留 2 GiB 加每行 2,048 字节（`100m` 约 193 GiB）。这是预检下限，不是空间上限。先实测小样本，另为快照和并发任务预留空间。
- 固定种子 42，UTC 时间窗口为 `[2025-09-03, 2026-01-01)`。最后一天和最活跃账号各占 20%，匿名占 5%，失败占 0.1%。每页 20 条时，同一时间戳跨越分页边界，校验按偏移量和游标取出的 ID 及顺序一致。
- 对照数据另计：20 个组织、禁用账号（10%，最多 10 万）、登录日志、操作日志、文件元数据和发件记录（各 10%，最多 100 万）。邮件包含重试和多收件人，不读写真实文件、不发信、不使用真实登录凭据。

查看 `benchmarks/reports/<run-id>.json` 获取提交版本、输入是否有未提交改动、SQL 输入和分页指纹、镜像、行数、校验结果、表与索引大小及 WAL 生成量。WAL 为累计量，不代表磁盘峰值。对比时使用干净版本和相同规格，SQL 指纹包含所选迁移文件。Git 忽略本地报告。
