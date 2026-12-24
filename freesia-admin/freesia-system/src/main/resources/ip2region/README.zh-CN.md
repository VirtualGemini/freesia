<h1 align="center" id="top">离线 IP 归属地数据</h1>
<p align="center">仅供审计排查，不用于鉴权，也不能证明用户的实际位置。</p>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

## 数据来源

按维护者于 2026 年 11 月 21 日确认的方案（issue #9），原样沿用旧项目 `9dd4f30af568c3307621c0fe0f63fe2b355308d4` 的 `backend/velox-system/src/main/resources/ip2region/` 下两份 xdb 文件。Git 对象与上游 ip2region `072b6fed24688490e76242caac96e3c795fdb920` 一致。未引入生成原料、旧账号、凭据或生产配置。

| 文件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `ip2region_v4.xdb` | 10641955 | `cabf0493883e94015da95ce9ef22b514d9494eb47f66b22942c7710c5d6720be` |
| `ip2region_v6.xdb` | 36086712 | `5859527ac7a44b9207d08e303b3d10634d01d0a5ced85dc3f17928c40829877c` |

[上游许可证](../META-INF/licenses/ip2region-LICENSE.txt)与数据库来源是两回事。核对文件来源不能证明每位数据贡献者的权利，也不保证数据仍然准确。

## 替换数据

在 YAML 中使用本地 `file:` 资源覆盖默认的 classpath 文件。使用可信的只读文件，切换到新路径后重启，不要覆盖正在读取的文件。查询不会下载数据。

## 地名国际化

Java 接口通过 JDK 获取国家名称，通过 `names.json` 获取省州和城市名称。译名缺失或有歧义时，只展示已知的上级地区。原始记录和归档保留采集时的地名。

重建索引时，将 GeoNames 的 `cities500.zip`、`alternateNamesV2.zip`、`admin1CodesASCII.txt` 和 CLDR 48 的行政区文件 `en.xml`、`zh.xml` 放在同一目录。确保 `PATH` 中有 Python 3 和 ICU `uconv`，在仓库根目录执行 `python3 freesia-admin/tools/ip-locations/generate.py <目录>`。更新内置 xdb 时一并核对 `overrides.json`。[数据来源与许可证](../META-INF/licenses/ip-locations.txt)
