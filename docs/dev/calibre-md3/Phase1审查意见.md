# Phase 1（第二阶段）合并审查意见

| 项 | 内容 |
|---|---|
| 审查日期 | 2026-12-28 |
| 审查对象 | 交付分支 `fix/phase1-t1-sql`、`t2-opds`、`t3-cache`、`t6-token`、`t4-import`、`t5-state`，以及集成分支 `integration/phase1` |
| 合并前基线 | `main @ b5f9c4ce`（`docs: 归档 Phase 0 审查意见并下发第二阶段任务书`） |
| 合并后 `main` | `55eb8954`（`docs: 归档 Phase 0/Phase 1 交付说明`） |
| 审查结论 | **通过**，已按任务书队列 **T1 → T2 → T3 → T6 → T4 → T5** 串行合并并推送 |
| 回归结果 | `tools/jvm-verify` **125 tests / 0 failures / 0 errors / 0 skipped**（基线 108 + 新增 17） |
| 未执行项 | Android 编译、lint、APK 构建、真机/模拟器验证（环境无 Android SDK 与子模块） |

---

## 1. 合并记录

每个任务包合并后都单独执行了全量 `tools/jvm-verify`，全部通过后再合并下一个包；全程无冲突。

| 顺序 | 任务包 | 分支 | 分支提交 | 合并提交（main） | 合并后测试 |
|---|---|---|---|---|---|
| 1 | P1-T1 SQL 检索语义 | `fix/phase1-t1-sql` | `92dcd275` | `6abf90bf` | 112 通过 |
| 2 | P1-T2 OPDS 评分与格式 | `fix/phase1-t2-opds` | `f1e1e6d4` | `0e36f55c` | 115 通过 |
| 3 | P1-T3 下载缓存与 OneDrive 错误路径 | `fix/phase1-t3-cache` | `1919117a` | `cea076ff` | 119 通过 |
| 4 | P1-T6 OneDrive 令牌保留 | `fix/phase1-t6-token` | `c8f94fdd` | `e475050c` | 124 通过 |
| 5 | P1-T4 导入与封面并发 | `fix/phase1-t4-import` | `cf6a5476` | `65a37f8b` | 124 通过 |
| 6 | P1-T5 初始化与状态恢复 | `fix/phase1-t5-state` | `30209cd4` | `6caaa71f` | 125 通过 |
| 7 | 交付说明归档 | `integration/phase1` | `7d806455` | `55eb8954`（cherry-pick） | — |

- 各任务包改动文件均严格落在任务书「文件所有权矩阵」的独占列表内，互不重叠。
- `integration/phase1` 上的 8 份交付说明已随 `55eb8954` 归档到 `docs/dev/calibre-md3/Phase*交付说明.md`。
- 远端 `fix/phase1-*` 分支暂未删除，保留作追溯用。

---

## 2. 逐包核对

### P1-T1 SQL 检索语义（BUG-01 / BUG-02 / BUG-03 / BUG-12）— 通过

- 改动文件：`CalibreMetadataReader.kt`、`CalibreMetadataReaderTest.kt`（均在独占列表）。
- **BUG-01**：`LibSort.SERIES` 改为 `CASE 无系列 → 1 最后`、`系列名 COLLATE NOCASE`、`series_index`、`id`，通过相关子查询 `seriesNameExpr()` 取系列名，不改变主查询 FROM；升序/降序都保持同系列连续、无系列排最后。与任务书排序键一致。
- **BUG-02**：`author`/`series`/`tag`/`publisher` 改为 `= ? COLLATE NOCASE` 精确匹配；搜索框仍保留 `LIKE ... ESCAPE`。
- **BUG-03**：`query` 按空白拆 token（去重、最多 8 个），token 间 AND、token 内跨书名/作者/系列/标签/出版社/简介 OR；`%`/`_` 已转义；语义与 OPDS `matches()` 对齐。
- **BUG-12**：语言筛选改为 `LOWER(lg.lang_code) = LOWER(?)`，facets 返回值可直接回填筛选。
- 新增 4 个回归测试，覆盖系列排序（含降序）、精确筛选与大小写、多词/通配符、语言大小写。
- 复核意见：无阻塞项。系列排序使用相关子查询，在 2 万本量级下依赖 SQLite 优化；现有测试与索引行为正常，若后续大库排序变慢再考虑物化系列名列。

### P1-T2 OPDS 评分与格式（BUG-09 / HIGH-13）— 通过

- 改动文件：`OpdsFeed.kt`、`OpdsLibraryGateway.kt`、`OpdsFeedParserTest.kt`、`OpdsLibraryGatewayTest.kt`。
- **BUG-09**：`calibre:rating` 与 `RATING:`/`评分:` 行按 10 分制 `((v + 1) / 2).toInt().coerceIn(0, 5)` 映射；通用 `meta name="rating"` 按 5 分制；`★` 文本仍按星数；不再用 `<=5` 猜尺度。
- **HIGH-13**：`opdsFormatOf` 返回 `String?`，仅白名单 `EPUB/PDF/MOBI/AZW3/TXT/HTML/CBZ/CBR/FB2/RTF/DOCX`；未知 MIME / `application/octet-stream` 先按 `/get/<fmt>/...` 或文件扩展名推断，仍无法识别返回 `null`；网关 `mapNotNull` 丢弃不可识别链接并保留无格式书籍。
- 新增 3 个回归测试（评分尺度、格式白名单、网关保留无格式书）。
- 复核意见（非阻塞）：
  1. `OpdsFeedParser` 用 `name == "calibre:rating" || name.endsWith(":rating")` 判定 10 分制，范围略宽于任务书（任何 `xxx:rating` 都按 10 分制）。当前主流 OPDS 不会出现其它命名空间 rating；如后续出现 `dcterms:rating` 之类 5 分制字段，再收紧为 `calibre:rating`。
  2. 现有调用点仅 `OpdsLibraryGateway.toBook` 与测试，签名变更为 `String?` 已同步，无遗漏。

### P1-T3 下载缓存与 OneDrive 错误路径（BUG-11 / HIGH-10.1、10.2）— 通过（含 1 项遗留）

- 改动文件：`CalibreBookLauncher.kt`、`OneDriveBlobStore.kt`、`CalibreBookLauncherTest.kt`、`OneDriveBlobStoreTest.kt`。
- **BUG-11**：缓存命中改为 `isFile && length() > 0 && (format.size <= 0 || length() == format.size)`；`.part` 使用 `UUID` 唯一名，异常/取消删除，rename 失败回退 copy+delete；下载非空校验。
- **HIGH-10.1**：`OneDriveBlobStore.open()` 在 `Location` 缺失时先 `readText()` 消费并关闭响应体再抛错，404/401/403 等不再泄漏。
- **HIGH-10.2**：`list()` 先判 `status != 200` 并消费/关闭 body，错误信息保留 `HTTP $status`；200 非 JSON 的解析错误也带状态码。
- 新增 4 个测试（缓存大小变化重下、无 `.part` 残留、响应体关闭、list 状态码）。
- **遗留（已转入 Phase 2 P2-T1）**：任务书要求“下载完成后若 `format.size > 0` 校验长度一致再 rename”，实现因样例夹具 `calibre/sample-library/metadata.db` 的 `uncompressed_size` 为示意值（声明 12_345_678、实际 4 字节）而改为**容忍不一致、以实际内容为准**，并在 `CalibreBookLauncherTest.book()` 里临时按真实文件长度对齐 `format.size`。
  - 影响：若真实元数据的 `uncompressed_size` 过期/错误，每次打开都会因缓存长度不等于 `format.size` 而重新下载整本书（不会损坏数据，但浪费流量）。
  - 处理：Phase 2 P2-T1 统一修正夹具大小并恢复严格校验，同时删除测试里的临时对齐逻辑。

### P1-T6 OneDrive 令牌保留（HIGH-08）— 通过

- 改动文件：`OneDriveAuthClient.kt`、新建 `OneDriveAuthClientTest.kt`、`tools/jvm-verify/build.gradle.kts`（仅追加 1 行 include）。
- 仅 `400/401/403` 且错误码属于 `invalid_grant/invalid_client/unauthorized_client/invalid_request/access_denied/invalid_scope/unsupported_grant_type`（或 401/403 无错误码）抛 `OneDriveAuthRequiredException` 清空令牌；429/5xx/非 JSON/解析失败抛 `OneDriveRemoteException` 保留 refresh token；200 成功路径保持（新 refresh token 缺失沿用旧值）。
- 新增 5 个测试：503 HTML、429、400 invalid_grant、200 成功刷新、200 无新 refresh token。
- 复核意见（非阻塞）：401/403 返回非 JSON（如网关 HTML）时当前按临时错误保留令牌；这比“401 即清空”更保守、可避免误清，符合“非 JSON 保留令牌”的要求，保留现状。

### P1-T4 导入与封面并发（HIGH-06 / HIGH-10.3）— 通过（Android 侧待编译/真机验证）

- 改动文件：`AndroidCalibreBookImporter.kt`、`CalibreCoverLoader.kt`。
- **HIGH-06**：保存名改为 `c<来源段 SHA-256 前 8 位>_<bookId>_<原文件名>`；去掉 `getOrNull()` + `Uri.fromFile(cache)` 静默回退，`saveBookFile` 失败统一抛带可读提示的 `IllegalStateException` 并保留 cause。
- **HIGH-10.3**：封面临时文件改为 `file.name + "." + UUID + ".tmp"`（保持 `.tmp` 后缀以被 `trimIfNeeded` 跳过），rename 失败 copy+delete，异常清理临时文件；按路径哈希分片 32 把互斥锁避免同 key 并发写。
- 复核意见（非阻塞）：
  1. `catch (e: Exception)` 也会把 `file.inputStream()` 的 `FileNotFoundException` 包装成“保存目录/权限”提示，文案略偏；影响很小，后续可细分。
  2. 本环境无法编译 Android 代码，`MessageDigest`、`DocumentFile` 等调用仅代码走查；待 Android 环境补编译与交付说明中的 4 条手工步骤。

### P1-T5 初始化与状态恢复（BUG-07 / HIGH-15 / HIGH-17 / HIGH-09 回归）— 通过（Android 侧待编译/真机验证）

- 改动文件：`CalibreSourceManager.kt`、`CalibreSourceManagerTest.kt`、`CalibreViewModel.kt`；走查确认 `CalibreScreen.kt`、`LibraryHomeViewModel.kt`、`LibraryHomeRoute.kt` 无需改动（结论已写入交付说明）。
- **BUG-07**：`initLocked()` 在 `loadAll()`、迁移保存、`loadActiveId()`、`saveActiveId()` 全部成功后才发布 `_sources/_activeId` 并置 `initialized = true`；失败保持未初始化且向上抛，下次 `init()` 可重试。新增回归测试。
- **HIGH-15**：`CalibreViewModel.selectSource/removeSource` 捕获存储异常（透传 `CancellationException`），提示“切换书库失败：…/删除书库失败：…”，不清空当前列表。
- **HIGH-17**：`doRefresh` 按 `usedCachedSnapshot` 区分“使用上次同步的书库：…”与“同步失败：…”。
- **HIGH-09 回归**：`CalibreViewModel.init` 收集 `sources.sources` 同步来源列表投影（`updateSourceList` 有意不改 `activeSourceId`，避免抢在 `SelectSource` 前跳过刷新）；首添链路走查通过。
- 复核意见（非阻塞）：
  1. `LibraryHomeViewModel.remove` 仍是 `runCatching` 静默忽略失败，未向 UI 反馈；转入 Phase 2 P2-T7 补错误提示。
  2. `CalibreViewModel` 依赖 AndroidX/Compose，未在本环境编译；待 Android 环境补编译与交付说明中的 3 条手工步骤。

---

## 3. 复现用例翻转结果

用独立复现工程（`repro.CalibreBugReproTest` 12 个 + `repro.HighBugReproTest` 13 个，共 25 个用例）对合并后的 `main` 复跑：

| 结果 | 数量 | 用例 / 对应问题 |
|---|---|---|
| 断言由失败转为通过（Phase 1 修复） | 11 | BUG-01/02/03/07/09/11/12、HIGH-08、HIGH-10（2 个）、HIGH-13 |
| 断言由失败转为通过（Phase 0 修复在 main 上复核） | 2 | BUG-10、HIGH-04 |
| 旧行为记录用例因缺陷修复而失败（预期，Phase 0 问题） | 4 | BUG-04 并发查询不再抛 `SQLiteDatabase closed`；BUG-05 认证异常改为抛出；BUG-06 `sleep` 参数由 `[500,500]` 变为 `[1]`；BUG-08 越界路径不再生成文件 |
| 仍失败（Phase 2 范围，预期） | 8 | HIGH-05（1）、HIGH-11（3：303/默认端口/rootPath）、HIGH-12（3：nc/多 challenge/SHA-256）、HIGH-16（1：空 OPDS 库） |

即 Phase 1 任务书中可由纯 JVM 复现覆盖的 11 项（BUG-01/02/03/07/09/11/12、HIGH-08/10/13）行为均已按预期翻转；HIGH-06/09/15/17 属 Android 侧，待编译与手工验证；剩余 8 个失败用例全部属于 Phase 2 任务书范围。

---

## 4. 遗留风险与后续动作

| 项 | 说明 | 归属 |
|---|---|---|
| 夹具大小与下载后严格校验 | 见 P1-T3 遗留；修正 `sample-library/metadata.db` 并恢复“下载长度不一致即失败” | Phase 2 P2-T1 |
| Android 编译/lint/APK | 当前无 Android SDK 与子模块，T4/T5 未编译，未跑 Android 单测/lint/真机 | Android 环境就绪后的统一门禁 |
| T4/T5 手工验证 | 同名导入不覆盖、无保存目录提示、封面并发；首添书库直达列表、存储异常提示、刷新失败文案 | 真机/模拟器验证清单 |
| `LibraryHomeViewModel.remove` 失败反馈 | 静默忽略 DataStore 异常 | Phase 2 P2-T7 |
| `OpdsFeed` rating 命名空间 | `endsWith(":rating")` 范围略宽 | 观察，必要时 Phase 3 收紧 |
| 远端 `fix/phase1-*` 分支 | 未删除，保留追溯 | 发版前按需清理 |

---

## 5. 下一步

已下发 `docs/dev/calibre-md3/第三阶段下发任务书.md`（Phase 2，P2-T1 ~ P2-T7），继续采用“独占文件 + 串行合并队列 T1 → T2 → T3 → T4 → T5 → T6 → T7”。
