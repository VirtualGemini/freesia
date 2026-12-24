<h1 align="center" id="top">Offline IP location data</h1>
<p align="center">For audit investigations only. Never use this data for authorization or as proof of location.</p>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

## Provenance

As approved by the maintainer on November 21, 2026 (issue #9), both xdb files are unchanged from `backend/velox-system/src/main/resources/ip2region/` at revision `9dd4f30af568c3307621c0fe0f63fe2b355308d4`. The Git blobs match upstream ip2region revision `072b6fed24688490e76242caac96e3c795fdb920`. No raw generation sources, old accounts, credentials or production settings were imported.

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `ip2region_v4.xdb` | 10641955 | `cabf0493883e94015da95ce9ef22b514d9494eb47f66b22942c7710c5d6720be` |
| `ip2region_v6.xdb` | 36086712 | `5859527ac7a44b9207d08e303b3d10634d01d0a5ced85dc3f17928c40829877c` |

The [upstream license](../META-INF/licenses/ip2region-LICENSE.txt) and the database provenance are separate matters. Matching the files does not establish every contributor’s rights or guarantee current accuracy.

## Replace the data

Override the default classpath files in YAML with trusted, read-only local `file:` resources. Switch to a new path and restart instead of overwriting files in use. Lookups never download data.

## Localized place names

The Java API uses the JDK for country names and `names.json` for regions and cities. If a translation is missing or ambiguous, it displays the known parent region. Captured records and archives keep the original labels.

To rebuild the index, put GeoNames `cities500.zip`, `alternateNamesV2.zip`, `admin1CodesASCII.txt` and CLDR 48 subdivision files `en.xml`, `zh.xml` in one directory. With Python 3 and ICU `uconv` on `PATH`, run `python3 freesia-admin/tools/ip-locations/generate.py <directory>` from the repository root. Review `overrides.json` when updating the bundled xdb files. [Sources and licenses](../META-INF/licenses/ip-locations.txt)
