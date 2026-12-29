# CalibreMD3 交接文档（HANDOFF）

> 面向接手的开发同学 / 新 Agent。最后更新：2026-12-29，`main` 已包含上游同步提交 `e4b529f9`、Phase 0/1/2/3 缺陷修复合并与交付说明归档、CI 提速 PR #49/#50；**`1.1.1228` 已于 12-29 发布**（tag `1.1.1228`，3 个 APK，`official.json` 已指向该版本）；PR #51（`publish-release.sh` SIGPIPE 修复 + `verify` 超时 60）待合并。
> 先读本文件，再按需查 `PATCHES.md`（上游改动登记与缺陷修复记录）与 `docs/dev/calibre-md3/`（原始需求书、审查报告、审查意见、各阶段任务书、后续优化项目书）。

## 1. 项目一句话

基于上游 [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)（基线 `0fa3bcb`，上游版本 `3.26.34`）的独立分支，做 **Calibre 云书库安卓客户端**：手机上浏览远端 Calibre 书库（`metadata.db` 或 OPDS），按需下载正文，交给 Legado 阅读器打开。包名 `io.github.qishangjh.kureader`（debug 为 `.debug`），可与官方 Legado 共存。

- 私有仓库：`qishangjh/CalibreMD3`，分支 `main`
- 本地 `origin` **保持上游地址不动**，推送私有仓库时用临时 URL（见 §8）
- 需求文档已归档：`docs/dev/calibre-md3/项目书.md`、`docs/dev/calibre-md3/全来源方案.md`

## 2. 里程碑进度

| 批次 | 状态 | 提交 | 内容 |
|---|---|---|---|
| **M0** | ✅ 完成 | `89fc775`、`70dafc8`、`4f9ca81` | 出包改造（去 Firebase、独立 applicationId、禁更新）、只读 SQLite 元数据内核（SQL 下推搜索/分面/排序/分页）、OneDrive 适配（设备码 OAuth、Keystore 加密 token、429 退避、共享目录）、多格式按需下载 + 导入阅读闭环、OneDrive 默认配置复用 `Calibre-Cloud-Format-Sync` |
| **M1** | ✅ 完成 | `1ff79d9`、`133b8f2` | 两层抽象之上的多书库管理（DataStore 持久化 + Keystore 存密码 + 每来源独立缓存）、WebDAV、Calibre Content Server、通用 OPDS、Basic/Digest 认证、书库页来源弹层与设备码授权对话框 |
| **M2** | ⬜ 未开始 | — | Google Drive / Dropbox / Box 三家云盘（OAuth + BlobStore 适配） |
| **M3** | ⬜ 未开始 | — | FTP / SFTP / SMB |
| **M4** | ⬜ 未开始 | — | Wi-Fi 接收（桌面 Calibre 无线推书）、标注笔记、分面补齐 |

书库页上未实现来源目前置灰并标“即将支持”（`CalibreScreen.kt` 的 `SOURCE_TYPE_CHOICES`），不要留假入口。

## 3. 架构地图

```
feature/calibre (Compose Screen + ViewModel + Contract, UDF)
        │ intent / effect
        ▼
CalibreSourceManager ──(DataStore: calibre_library_sources) ── 来源列表 + 当前来源
        │ 通过 CalibreSourceRuntimeFactory 按来源类型创建
        ├── 文件型来源（OneDrive / WebDAV）
        │     BlobStore → CalibreLibraryRepository → CalibreMetadataReader(SQLite 只读)
        │                                         └ CalibreBookLauncher（下载缓存→导入→阅读器）
        └── 协议型来源（CONTENT_SERVER / OPDS）
              OpdsClient(HttpAuthClient) → OpdsLibraryGateway（内存搜索/分面/分页）
                                         └ CalibreBookLauncher(OpdsLinkBlobStore)
```

| 路径 | 职责 |
|---|---|
| `domain/model/CalibreLibraryModels.kt` | 领域模型：`CalibreBook/CalibreFormat/LibFilter/LibPage/LibFacets/LibrarySourceConfig/LibrarySourceType` 等 |
| `domain/gateway/{MetadataProvider,BlobStore,CalibreLibraryGateway}.kt` | 三个窄接口：元数据查询、字节存储、可刷新的书库网关 |
| `data/source/calibre/CalibreMetadataReader.kt` | 只读 `metadata.db`：schema 探测、字段白名单、新旧表结构降级、SQL 下推查询 + 分面 |
| `data/source/calibre/CalibreQueryRunner.kt` | SQL 执行平台接口（Android 用 `AndroidCalibreQueryRunner`，JVM 测试用 JDBC） |
| `data/source/calibre/CalibreLibraryRepository.kt` | 刷新编排：下载 `metadata.db` → SHA-256 去重 → 打开新句柄 → 原子切换；失败保留旧快照 |
| `data/source/calibre/CalibreBookLauncher.kt` | 选格式（EPUB > MOBI > AZW3 > PDF > TXT）→ 按需下载到缓存 → 调用导入器返回 `bookUrl` |
| `data/source/calibre/HttpTransport.kt` + `OkHttpTransport.kt` | 通用 HTTP 抽象；生产用 OkHttp，**关闭自动重定向**；`OneDriveHttp.kt` 保留 typealias 兼容 |
| `data/source/calibre/HttpAuth.kt` | `HttpAuthClient`：Basic / Digest(MD5, qop=auth)、手动重定向、仅同源带 Authorization |
| `data/source/calibre/WebDavBlobStore.kt` | WebDAV：PROPFIND 列目录、GET + Range、PUT；仅 Basic |
| `data/source/calibre/OneDrive*.kt` | `OneDriveDefaults`（默认配置/配额校验）、`OneDriveAuthClient`（设备码/刷新）、`OneDriveBlobStore`（children 分页、downloadUrl、共享、429 退避）、`OneDriveAuthorizer` |
| `data/source/calibre/opds/{OpdsFeed,OpdsClient,OpdsLibraryGateway}.kt` | Atom/OPDS 1.x 解析、认证客户端、目录发现与抓取、内存检索网关、`OpdsLinkBlobStore` |
| `data/source/calibre/{PrefixedBlobStore,LibrarySourceStore,DataStoreLibrarySourceStore}.kt` | 目录前缀装饰、来源持久化接口与 DataStore 实现 |
| `data/security/AndroidOneDriveTokenStore.kt`、`AndroidLibrarySecretStore.kt` | Keystore AES-GCM 加密存储：OneDrive token、WebDAV/OPDS 密码 |
| `data/repository/CalibreSourceManager.kt` | 来源增删切换、默认来源兜底、活动来源状态流 |
| `data/repository/CalibreSourceRuntime.kt` | `SourceRuntimeFactory`：按类型装配 Gateway / Launcher，隔离来源缓存目录 |
| `di/calibreModule.kt` | Koin 绑定 |
| `feature/calibre/{CalibreContract,CalibreViewModel,CalibreScreen}.kt` | 书库页 UDF：状态、意图、效果；来源弹层、来源表单、OneDrive 设备码授权对话框 |
| `tools/jvm-verify/` | 脱离 Android 的纯 JVM 单测工程（52 用例，秒级反馈），见 §6 |

上游挂载点（3 处，改动细节全部登记在 `PATCHES.md`）：`App.kt` 启动 Koin 注册 `calibreModule`；`MainNavKey/MainNavGraph` 新增 `MainRouteCalibre` 并接入 `MainRouteReadBook`；`MainScreen/MyScreen` 增加“Calibre 书库”入口。其余 Calibre 代码全为新文件。

## 4. 来源矩阵与接入状态

| 来源 | 元数据/列表 | 正文 | 认证 | 状态 |
|---|---|---|---|---|
| OneDrive | `metadata.db`（Graph children/content + 共享 `/shares`） | downloadUrl + Range | 设备码 OAuth；token Keystore 加密 | ✅ |
| WebDAV | `metadata.db`（PROPFIND/GET） | GET + Range | Basic | ✅（未接 Digest） |
| Calibre Content Server | `/opds` Atom（兼容 xhtml 内 `RATING:/TAGS:/SERIES:` 行） | acquisition `/get/<fmt>/<id>` 直链 | Basic / Digest | ✅ |
| 通用 OPDS | 根 feed 自动发现“全部图书”或合并导航 feed | acquisition 直链 | Basic / Digest | ✅（见限制） |
| Google Drive / Dropbox / Box | — | — | — | ⬜ M2 |
| FTP / SFTP / SMB | — | — | — | ⬜ M3 |
| Wi-Fi 接收 | — | — | — | ⬜ M4 |

**新增一个来源要动 6 处**：
1. `LibrarySourceType` 加枚举；
2. 新增 `BlobStore`（若元数据是 `metadata.db`）或 `MetadataProvider`（协议型），能复用 `HttpTransport` 就复用；
3. `CalibreSourceRuntimeFactory.create()` 加装配分支，缓存目录用 `cache/sources/<safeSegment(id)>`；
4. `CalibreSourceManager` 加 `addXxx(...)`（含 URL 校验、密码写 `LibrarySecretStore`、失败回收 secret），并更新 `CalibreScreen` 的 `SOURCE_TYPE_CHOICES` 与表单；
5. `CalibreContract` / `CalibreViewModel` / `CalibreScreen` 加对应 intent 与表单；
6. 补测试：仿真服务器 + `InMemoryLibrarySourceStore` / `InMemoryLibrarySecretStore`，并把新文件加进 `tools/jvm-verify/build.gradle.kts` 的 include 列表。

## 5. 关键约定与容易踩的坑

- **缓存目录**：`cache/sources/<safeSegment(sourceId)>/calibre/`，`metadata.db` 快照与 `books/<bookId>/<name>.<ext>` 都在这；**每个来源必须隔离**，否则多库互相覆盖。
- **刷新回滚**：`metadata.db` 下载到临时文件，SHA-256 相同直接复用；新句柄验证通过才切换并删除旧快照；任何失败删除临时文件、保留旧 `reader`。不要改成先关旧句柄。
- **SQL 查询**：搜索/筛选/排序/分页必须下推到 SQLite；用 `?` 绑定，LIKE 做转义；多值字段用 `EXISTS` 子查询防行倍增；表结构用 `PRAGMA table_info` 探测，新库 `books.publisher` 与旧库 `publishers` 联表双路径都要保留；`limit` 上限 200。
- **凭据**：配置 JSON 与 DataStore 绝不存密码。OneDrive token 走 `AndroidOneDriveTokenStore`；其余来源密码走 `AndroidLibrarySecretStore`；删除来源时清 secret。任何异常不得静默吞成“空书库”，认证失效要显式抛 `OneDriveAuthRequiredException` / `SourceAuthRequiredException`，由 ViewModel 给出重新授权/检查密码提示。
- **HTTP**：生产统一 `OkHttpTransport`（禁自动重定向，支持 PROPFIND 等任意方法）。认证与重定向只在 `HttpAuthClient` 内手动处理；**跨源重定向剥离 Authorization**；OneDrive 预签名 `downloadUrl` 请求**不带 Authorization**。OneDrive 429 读 `Retry-After` 指数退避最多 3 次，并发用 `Semaphore(3)`。
- **OneDrive 默认配置**：公共 client ID、个人账号、`app-folder` 模式、`/consumers/` 端点、`approot` 根、scope `User.Read Files.ReadWrite.AppFolder offline_access`。工作/学校/租户账号必须由 `-P` 覆盖 client ID，代码中 `OneDriveDefaults` 会显式拒绝。`full-access` 才用 `/me/drive/root` 与 `Files.ReadWrite.All`。
- **OPDS 抓取**：根 feed 直接含书则跟随 `next` 翻页；导航 feed 优先找“全部图书”入口（Calibre 的 By Title/By Newest、Calibre-Web 的 Alphabetical/All books 等）；兜底最多合并 8 个导航 feed（每 feed 最多 3 页），可能不全集；上限 200 页 / 20000 条。刷新失败保留上次成功快照。
- **Content Server 入口**：用户填首页地址，自动补 `/opds`；已含 `/opds`（如 `--url-prefix`）则原样使用。
- **书架/阅读**：`CalibreBookLauncher` 缓存命中（存在且非空）直接导入；下载先写 `.part`，成功再改名；格式不支持、空文件、认证失败要抛明确异常。
- **降级/构建边界**：`BuildConfig.CALIBRE_DISABLE_UPDATES` 仅 debug 包为 `true`（正式包为 `false`，应用内更新走本仓库 Release + 更新清单）；不引入 Firebase/GMS；改动上游文件必须同步登记 `PATCHES.md`。
- **Compose 约定**：新页面用 Compose + UDF（`@Stable`/`immutable` UiState + Intent + Effect）；UI/ViewModel 不直连网络或 SQLite。`CalibreScreen` 的封面目前是占位图，未接缓存链。

## 6. 构建与验证

环境（本机事实，换机器以实际为准）：
- JDK：`/opt/jdk21`（`JAVA_HOME`）；Gradle 使用的 `jvmToolchain(20)` 来自 `/root/.sdkman/candidates/java/20.fx-zulu`
- Android SDK：`/root/android-sdk`（platform 36 / 37.0 / 37.2）
- Gradle 缓存：`GRADLE_USER_HOME=/root/.gradle-calibre`；Gradle 9.8.2 位于 `/root/.sdkman/candidates/gradle/current/bin/gradle`
- 构建参数必须带（否则 Kotlin daemon 易 OOM）：
  `-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs="-Xmx4500m -Xms512m -XX:MaxMetaspaceSize=1024m -XX:+UseG1GC" --max-workers=1`

**1）JVM 快速单测（优先，秒级，不依赖 Android）**

```bash
cd tools/jvm-verify
gradle -g "${JVM_VERIFY_GRADLE_HOME:-$HOME/.gradle-jvm-verify}" test --no-daemon
```

首次运行会联网下载依赖（Kotlin 2.4.21、coroutines、serialization、OkHttp 5、sqlite-jdbc、JUnit 4）。若 `PATH` 无 `gradle`，用 `/root/.sdkman/candidates/gradle/current/bin/gradle`。仓库路径默认取 `tools/jvm-verify/../..`，也可 `-PcalibreRepo=/abs/path` 覆盖。

**2）Android 编译 / 单测 / 打包**

```bash
cd /workspace/legado-with-MD3
export JAVA_HOME=/opt/jdk21 ANDROID_HOME=/root/android-sdk ANDROID_SDK_ROOT=/root/android-sdk GRADLE_USER_HOME=/root/.gradle-calibre
FLAGS='-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx4500m -Xms512m -XX:MaxMetaspaceSize=1024m -XX:+UseG1GC --max-workers=1'

./gradlew :app:compileAppCoreDebugKotlin $FLAGS
./gradlew :app:testAppCoreDebugUnitTest --tests "io.legado.app.data.*" $FLAGS
./gradlew :app:assembleAppCoreDebug $FLAGS
```

当前验证基线（2026-12-28，`1.1.1228` 版本号提交，JVM 全绿；CI 在该提交上编译 core/comic 并产出正式签名包，以当次运行为准）：
- `tools/jvm-verify`：**143 用例**（元数据内核、仓库/回滚、OneDrive、WebDAV、来源管理、来源工厂、OPDS 解析与端到端；2026-12-26 新增同步内核 21 例：`SyncPlannerTest` 16 + `SqlSyncStateStoreTest` 5）
- `:app:testAppCoreDebugUnitTest --tests "io.legado.app.data.*"`：**714 用例**（含 Calibre 相关 52）
- `:app:compileAppCoreDebugKotlin`、`:app:assembleAppCoreDebug` 通过
- APK：`app/build/outputs/apk/appCore/debug/app-app-core-universal-debug.apk`（同时拷到 `/workspace/CalibreMD3-appCore-universal-debug.apk`，未入库）

- 定制改动自检：`python3 tools/check-custom-files.py`（只读；校验 `PATCHES.md` 覆盖率、四语言字符串 key 一致、硬编码中文 0、死路由 0；同步上游与发版前各跑一次）

CI 现状（2026-12-29 实测，`main` `9515ebfe7` 及 PR #50）：`Verify` fast gate core 约 28 分钟（慢 runner 上出现过 41 分钟）、comic 约 17 分钟（单测按 `--tests '*Manga*'` 只跑 73 个类，保留全量编译）；`Auto Build` 约 22 分钟且日常 push/PR 只构建 `appCore`（`publish=true` 或手动 `workflow_dispatch` 才带 `appComic`）；comic 专属 R8 由 `verify.yml` 的 `comic-release-smoke` 每周一兜底。`verify.yml` job 超时 45 分钟（PR #51 拟提到 60，待合并）。

样例书库在 `app/src/test/resources/calibre/{sample-library,minimal-library}/`（8 本，含多作者/系列/标签/多格式/无封面/零字节/注入字符），JVM 测试直接以 sqlite-jdbc 只读打开。

## 7. 已知限制与下一步

**当前限制**
- 未在真机验证：无 GMS 设备冷启动、OneDrive 真机授权与 ≥20MB EPUB 下载稳定性、5000 本列表性能压测（无设备环境）
- 来源配置不能编辑（只能删后重加）；封面支持按需加载、缓存与失败重试，但无手动换图/本地封面设置；WebDAV/OPDS 支持 Basic 与 Digest（MD5/SHA-256）
- 下载无进度条、不可取消、无断点续传（Range 能力已在传输层/BlobStore 就绪，未接入 Launcher 与 UI）
- OPDS 目录无“全部图书”入口时兜底结果可能不全集；未连真实 Content Server / Komga / Kavita 实测（均用仿真服务器验证）
- 阅读进度/书架跨设备同步未接（Legado 自身同步链路未与此书库关联）
- 正式签名包由 CI `Auto Build` 产出（core/comic，签名密钥经仓库 secrets 注入）；本地自签 release 需自行提供 keystore 与 `-PRELEASE_STORE_*`

**建议下一步（按优先级）**
0. **后续优化项目书已执行完毕**：`docs/dev/calibre-md3/后续优化项目书.md`（依据 `代码审查报告-20261228.md`）的 12 项已复现缺陷、20 项高风险与 Phase 2/3 UI 问题均已修复并合并（`Phase0~3审查意见.md`）；**`1.1.1228` 已于 2026-12-29 发布**（tag `1.1.1228`，3 个 APK，`official.json` 已指向）。剩余：**合并 PR #51**（`verify` 超时 45→60 + `publish-release.sh` SIGPIPE 修复）；真机门禁（英文 locale 与 TalkBack 走查）按 `docs/dev/calibre-md3/发布与真机验收清单.md` 执行。
1. **M2 云盘**：Google Drive、Dropbox、Box。先读 `docs/dev/calibre-md3/全来源方案.md` 第 2–5 节；三家各做一个 OAuth 授权器 + `BlobStore`（列目录、`metadata.db` 下载、`downloadUrl`/Range、限流退避），密码/token 统一进 Keystore 加密存储，`CalibreSourceManager` 加 `addGoogleDrive/addDropbox/addBox`，点亮 UI。建议先把 `OneDriveBlobStore` 中可复用的重试/限流/目录分页抽象成通用 `HttpBlobStore` 骨架再扩展。
2. **M3 自建协议**：FTP / SFTP / SMB。注意新增依赖体积与 Android 兼容性；同样先做 `BlobStore`。
3. **M4**：Wi-Fi 接收（桌面 Calibre 推书）、标注笔记、分面补齐。
4. 顺手项：封面按需缓存并替换占位；来源编辑；下载进度/取消/续传；WebDAV Digest。

## 8. 协作与推送规则

- 提交风格：Angular 约定式提交，简洁英文 subject + 中文要点；按功能分批提交，不混无关改动。
- 提交身份不写入仓库配置，使用 `git -c user.name=... -c user.email=... commit`（沿用 `Qishan <150211097+qishangjh@users.noreply.github.com>`）。
- `origin` 指向上游仓库，**不要修改**；`git fetch origin` / 合并上游时逐条核对 `PATCHES.md`。
- 推送到私有仓库使用一次性 URL：`git push https://x-access-token:<PAT>@github.com/qishangjh/CalibreMD3.git HEAD:main`；PAT 不写进任何文件、remote 或 git 配置。若 PAT 失效或已轮换，向用户索取新的。
- 不要提交：keystore、PAT、APK、`/root/.codebuddy` 下的临时验证目录、`/workspace/*.bundle`。
- 交付 APK 时从 `app/build/outputs/apk/appCore/debug/` 拷贝到 `/workspace/CalibreMD3-appCore-universal-debug.apk` 供用户安装。

## 9. 同步引擎工作流（方案 A 定稿，2026-12-26）

- 决策：**方案 A 外挂书库域**；一本书多格式；OneDrive 必须；legado 的阅读进度/标注**不**写回 Calibre。
- 设计与移植对照：`docs/dev/calibre-md3/sync-engine-design.md`（源算法来自 `qishangjh/Calibre-Cloud-Format-Sync`）。
- 上游同步（手动版，每两周/发版前一次）：`docs/dev/calibre-md3/上游同步操作手册.md`——建 `sync/upstream-YYYYMMDD` 分支 → `merge --no-ff upstream/main` → PR 走现有 `Verify`+`Auto Build` 门禁 → 合并选 **Create a merge commit**；不要 squash、不要 `submodule update --remote`。
- 已完成 S1：`domain/model/CalibreSyncModels.kt`、`data/source/calibre/sync/{SyncSqlDb,SyncPlanner,SqlSyncStateStore}.kt`（JVM 可测）、
  `AndroidSyncSqlDb.kt`（平台实现），`tools/jvm-verify` 新增 21 例全绿。
- 下一步 S2：`SyncEngine.run` 执行器（快照 / 计划 / 上传下载 / 冲突入队 / 回收站 / 熔断 / 记基线 + 历史）与仿真远端单测；
  S3 再扩 OneDrive（delta / move / delete）与 WebDAV（etag / mtime / MOVE / DELETE）适配器。
- 本工作副本的 `origin` 指向私有仓库 `qishangjh/CalibreMD3`，另设 `upstream` 指向上游；推送用临时 header，不落 token。

### UI 切片：书库 Tab 聚合（2026-12-26）

- 「发现」Tab 改名为「书库」（`MainDestination.Explore` → `R.string.library`）。`MainPagerPageChrome` 新增可选 `onTitleClick`，可点时标题尾部显示 ▾。
- 新增 `feature/library/LibraryHomeRoute`（容器）：内置子库「发现」（`ExploreMainRoute`，仅新增 `onTitleClick` 透传）+ 每个 Calibre 来源（`CalibreRoute` 新增 `embedded/onTitleClick/requestedSourceId`，内嵌时改用主壳 chrome，副标题「Calibre · 来源 · 只读」+ 刷新按钮）。点顶栏标题弹出 `LibrarySwitcherSheet` 切换子库，选择存 `calibre_library_home` DataStore。
- 「我的 → Calibre 书库」旧入口已删；添加/管理来源暂时仍走原 `MainRouteCalibre` 页（切换弹层「＋ 添加 Calibre 书库」进入）。
- 已完成 Calibre 子库只读网格 + 格式弹层：3 列网格、作者/系列/标签/格式筛选、书籍弹层只读元数据 + 格式单选 + `下载并加入书架`（默认格式仅内存记住，不回写）；`CalibreBookLauncher.prepare(book, preferredFormat)` 支持指定格式，`tools/jvm-verify` 74 例全绿。
- 未完成：格式弹层的「已在书架/继续阅读」状态、添加来源改为弹层（当前仍跳旧 `MainRouteCalibre` 页）、同步引擎接线、Android 编译（本环境无 Android SDK，只做了 Kotlin 语法解析 + JVM 回归）。

### 添加书库流程（照 CaliMob，2026-12-26）

- 入口仍在书库 Tab 顶栏 `书库 ▾` → 切换弹层 → `＋ 添加书库`，改为全屏整页：
  来源选择（OneDrive / WebDAV / Content Server / OPDS；Google Drive、Dropbox、Box、FTP/SMB、SFTP、无线设备、Audiobookshelf 置灰“即将支持”）
  → OneDrive 走设备码登录后浏览 AppFolder 目录（`Listing folders…` → `Looking for the library…`，有 `metadata.db` 才可连接）
  → WebDAV 表单（测试 / 连接）后同目录选择；Content Server / OPDS 表单测试后直接添加。
- 未实现来源保持置灰；OneDrive 登录仍为设备码（未改为授权码）。
- 设置 → 主题里导航项与“显示发现”开关文案改为书库；应用名：默认与中文为“酷阅”，英文 locale 为 KUreader。
- 已编译 `:app:assembleAppCoreDebug` 并重签 v1+v2+v3；`tools/jvm-verify` 74 例通过。

### 2026-12-26 后续：书库细节收尾

- OneDrive 构建切到 `full-access`（`-PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access`，client id 仍用内置公开值）；全盘模式 token 用独立 key，首次会重新走设备码。
- 移除切换书库里的默认 OneDrive（旧 `onedrive-default` 在 init 时清理）。
- 书库顶栏标题跟随子书库：发现 / 各 Calibre 来源显示名（`LibraryHomeRoute` → `headerTitle` → chrome.title / 自绘顶栏）。
- 主题风格下拉只剩 Material Design（+ Coui 若可用）；旧 oxygen/miuix/mochi 配置回退 Material。
- 构建前若 KSP 增量缓存报 JsonDecodingException，删除 `app/build/kspCaches` 与 `app/build/generated/ksp` 后重跑。

### 2026-12-26 14:10：封面 + 详情页 + 列表视图

- 封面链路：`CalibreLibraryGateway.cover(bookId)`（仓库读 `cover.jpg`，OPDS 走 `client.open(coverHref)`）→ `CalibreCoverLoader`（内存 LRU 48 + 磁盘缓存，按 `sourceId/bookId` 隔离）→ 网格/列表/详情页 `produceState` 加载，失败回退书名首字。
- 书籍详情页 `CalibreBookDetail.kt` 替换旧格式弹层（全屏 Dialog）。
- 书库页面支持网格/列表切换（`CalibreUiState.listMode`，`ToggleViewMode`）。
- 列表底部 contentPadding 改为 `120.dp.coerceAtLeast(LocalBottomOverlayPadding + 24.dp)`，修复「加载更多」被底栏遮挡。
- `tools/jvm-verify` 77 例通过；`:app:assembleAppCoreDebug`（full-access）通过并重签 v1+v2+v3。

### 2026-12-26 14:30：排序 / 标签跳转 / 详情页改版

- 书库默认排序改为加入时间倒序（`LibSort.TIMESTAMP`, descending=true），并新增排序菜单（加入时间 / 书名 / 作者 / 系列 / 评分 / 文件大小）；筛选状态与排序统一搬到 `CalibreUiState`。
- 详情页标签改为 `AssistChip`，点击后按该标签筛选并关闭详情页。
- 详情页视觉重写：统一顶栏（AppScaffold + GlassSmallTopAppBar）、封面卡片、元数据卡、分区标题与圆角版本卡片，保持只读。

### 2026-12-26 15:26：统一详情页 + 书库接入搜索

- 书架/书源书籍统一走 `UnifiedBookInfoScreen`（原 `BookInfoScreen` 保留未用），顶栏右上沿用 legado 的编辑/分享/更多；详情页内包含已在书架、阅读记录、换源（仅 legado 书源）、格式、标签（展示）、简介；移除所有只读徽标与只读介绍。
- Calibre 远端书详情同构，新增加入书架 / 已在书架状态（按格式记录）、阅读记录卡、换源（搜 legado 书源候选）、格式弹层；`MainRouteCalibreBook` 供搜索结果直达。
- 书架映射改为 (sourceId, bookId, format) → bookUrl，读写封装在 `CalibreShelfRepository`。
- 搜索内置书源「书库」：遍历全部已添加书库，originName 标 `书库 · 来源名`；搜索界面点击书库结果进 Calibre 详情，书库结果不直接加书架。
- 编译备注：Compose 编译器需要更大堆（`-Dorg.gradle.jvmargs="-Xmx5500m ..."`），3500m 会 OOM。
- `tools/jvm-verify` 77 例通过；`:app:assembleAppCoreDebug` 通过，重签 v1+v2+v3。

### 2026-12-26 15:5x：速度与操作优化（未打 APK）

- 快照持久化：`metadata.db` + `metadata.hash` 稳定落盘，重启后 `restoreSnapshot()` 直接可用；`doRefresh` 先显示快照再后台刷新，未变化时不重查列表。
- 书库页：下拉刷新 + 触底自动加载；`PAGE_SIZE=80`。
- 封面：LRU 200、缺失缓存 512、远端拉取 Semaphore(5)。
- 搜索：书库并行搜索且优先快照；换源流式出候选 + 可取消。
- 验证：`tools/jvm-verify` 79 例全过；`:app:compileAppCoreDebugKotlin` 通过；按要求**未**执行 `assemble`，Release 上的 APK 仍是 15:26 版本。

### 2026-12-26 16:0x：更换应用图标，精简切换图标列表

- 图标来源：用户提供两张手绘线稿（图 1 苹果女孩 Read Book → 默认；图 2 动物书筒 → 第二套）。
- 自适应图标前景 432px（66dp 安全区）、背景 `#FAF5EA` / `#EDF4EC`、单色剪影；传统 webp 用图 1 重生成。
- 「外观 → 切换图标」只保留两项，默认第一项；旧值（launcher1..6 / launcherw）经 `LauncherIcons.canonical` 与启动 `LauncherIconHelp.sync` 归到第一项并修正组件状态。
- Manifest 只保留 LauncherW / Launcher0 两个别名；删除 Launcher1..6 与旧矢量资源。
- 验证：jvm-verify 79 例通过；`assembleAppCoreDebug` 通过并重签 v1+v2+v3。

### 2026-12-26 16:0x：Beta 发布与收尾

- 最新版以 GitHub Release **酷阅 KUreader Beta**（tag `kureader-beta-20261226`）发布，含 arm64 / universal APK。
- README 重写：功能、构建（5500m 堆）、验证（79 例）、目录速览、**扩展钩子表**（新来源 / 批量下载 / 同步接入 / 流式搜索 / FTS / 持久化 / 图标 / 发布）。
- 工作区清理：删除 `calimob-reference` 一次性分析产物与仓库构建缓存（`app/build`、`build`、`.gradle`、`.kotlin`、`tools/jvm-verify/build`），保留源码、文档与 APK。

### 2026-12-26 19:5x：1.0.1-beta 收尾（关于界面 / 搜索排序 / 元数据）

- 关于界面品牌化：链接与描述、贡献者、分享文案全部改为酷阅（qishangjh/CalibreMD3），移除 gedoor/HapeLee 上游痕迹。
- 图标背景统一白底 `#FFFFFF`（原米色 / 淡绿已替换）。
- 搜索：默认范围「书库」置顶（同桶内书库书籍优先，避免被多源网络书压后）；排序改为标题完全匹配 > 前缀 > 包含，同级按加入时间倒序。
- 版本号 `3.26.34` → `1.0.1`，`VERSION_SUFFIX=1` 拼 `-beta`（versionName `1.0.1-beta`）。
- 书库书籍加入书架后回写标签/作者/简介/来源名，修复元数据不完整、无标签；元数据行 value 显式 onSurface 修复夜间黑色。
- 验证：jvm-verify 79/79；`compileAppCoreDebugKotlin` + `assembleAppCoreDebug` 通过；APK v1+v2+v3 签名，versionName `1.0.1-beta_debug`。

### 2026-12-26 20:5x：修复书库书籍打不开 / 无标签 / 夜间黑字 / 图标 / 黑屏

- 根因：`applyMetadata` 曾把 `originName` 改成「书库·来源名」，破坏了本地书籍的 `isEpub`（依赖 `originName.endsWith(".epub")`）判断 → 类型识别失败 → 正文一直「加载数据中」。已改为不改 `originName`，标签/作者/简介回写保留。
- 书库正文导入前先 `saveBookFile` 落到「设置→高级→书籍保存位置」，未设置时回退缓存直导。
- 详情页快捷动作（已在书架/阅读记录/换源/格式）图标与文字显式 `onSurface`，修夜间黑字。
- 传统图标重制为白底；`MainActivity` 接上 `Theme.App.Starting`（Splash 白底）消除冷启动黑屏。
- 标签回写加日志 `书库元数据回写 tags=... series=... authors=...`，便于排查个别书库标签仍为空的情况。
- 验证：jvm-verify 79/79；`compileAppCoreDebugKotlin` + `assembleAppCoreDebug` 通过；APK v1+v2+v3，versionName `1.0.1-beta_debug`，图标 webp 四角纯白。

