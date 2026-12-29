# CalibreMD3 上游补丁登记

上游基线：`HapeLee/legado-with-MD3` @ `0fa3bcb`（`Merge pull request #2794 from 5151561/perf/runtime-hotspots-optimization`；上游 `version.properties` 为 `3.26.34`）。
跟随上游时按本表逐条核对；新增文件不在此表（与上游无冲突）。

## W0 · 出包可行性改造

| 文件 | 位置 | 改动 | 原因 |
|---|---|---|---|
| `app/build.gradle.kts` | plugins 块 | 移除 `alias(libs.plugins.google.services)` | 独立 `applicationId` 后 `google-services.json` 包名不匹配（R1），私有分发不需要 Firebase |
| `app/build.gradle.kts` | `defaultConfig.applicationId` | `io.legato.kazusa` → `io.legato.kazusa.calibre` | 与官方 Legado 共存安装（G2），`namespace` 保持 `io.legado.app` 不变 |
| `app/build.gradle.kts` | `defaultConfig`、`buildTypes.debug` | 新增 `buildConfigField("boolean", "CALIBRE_DISABLE_UPDATES", "false")`（debug 覆盖为 `true`） | 正式包开启应用内更新；更新源已指向本仓库 Release，R2（拉到上游签名 APK）已解除；debug 包带 `.debug` 包名与 `_debug` 版本后缀，保持关闭 |
| `app/build.gradle.kts` | `defaultConfig` | 新增 4 个 `buildConfigField("String", "CALIBRE_ONEDRIVE_*", ...)`：CLIENT_ID / ACCOUNT_TYPE / ACCESS_MODE / TENANT_ID | 由 `-P` 属性覆盖；默认 `personal` + `app-folder` 对齐 `Calibre-Cloud-Format-Sync` 已跑通配置，公开客户端 ID 集中在 `OneDriveDefaults`，不硬编码于构建脚本 |
| `app/build.gradle.kts` | dependencies | 移除 `firebase.bom` / `firebase.analytics` / `firebase.perf` | 同上，移除 GMS 依赖 |
| `app/build.gradle.kts` | `testImplementation` | 新增 `org.xerial:sqlite-jdbc:3.49.1.0` | 供 `CalibreMetadataReaderTest` 在 JVM 单测中只读打开样例 `metadata.db` |
| `app/src/main/java/io/legado/app/App.kt` | import 与 `onCreate()` | 移除 `FirebaseManager` import 与 `FirebaseManager.init(this)` | 对应移除 Firebase 依赖 |
| `app/src/main/java/io/legado/app/App.kt` | `startKoin { modules(...) }` | 追加 `calibreModule`（挂载点 1） | 注册 Calibre 书库 Gateway 与来源适配器 |
| `app/src/main/java/io/legado/app/ui/main/MainNavKey.kt` | `MainRoute` 定义 | 新增 `MainRouteCalibre` | 书库页导航键 |
| `app/src/main/java/io/legado/app/ui/main/MainNavGraph.kt` | `entry<MainRouteSettings>` 之前 | 新增 `entry<MainRouteCalibre>`，点击书籍跳转 `MainRouteReadBook(bookUrl)`（挂载点 2） | 接通书库页与上游阅读器 |
| `app/src/main/java/io/legado/app/ui/main/my/MyScreen.kt` | 入口列表与函数签名 | 新增「Calibre 书库」设置项及 `onNavigateToCalibre` 回调（挂载点 3） | 提供书库页入口 |
| `app/src/main/java/io/legado/app/ui/main/MainScreen.kt` | 签名与 `MainDestination.My` 分支 | 透传 `onNavigateToCalibre` | 同上 |
| `app/src/main/java/io/legado/app/ui/main/MainNavGraph.kt` | `MainRouteHome` 与 `SettingsSearchPage.My` | 两处传入 `onNavigateToRoute(MainRouteCalibre)` | 同上 |
| `app/src/main/java/io/legado/app/utils/FirebaseManager.kt` | 整文件 | 删除 | 对应移除 Firebase 依赖 |
| `app/src/main/java/io/legado/app/help/update/AppUpdateGitHub.kt` | import、`getReleaseByTag()`、`checkNow()` | 新增 `BuildConfig` import；两处按 `CALIBRE_DISABLE_UPDATES` 短路（前者返回 null，后者抛 `NoStackTraceException`） | 仅 debug 包短路更新检查；正式包不再触发，避免 R2 签名冲突的原始诉求由"更新源指向本仓库"满足 |

`app/google-services.json` 保留但不再参与构建（插件已移除）。`OtherSettings.firebaseEnable` 等设置项保留但无实际 Firebase 初始化，不影响运行。

## 签名与构建属性（不改上游文件）

Release 签名沿用上游已有的 `RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD` 属性注入，keystore 不入库。

## OneDrive 授权配置（不改上游文件）

默认复用 `Calibre-Cloud-Format-Sync` 已跑通的组合：个人账号 + `app-folder` + 公开客户端 ID `49ec1ec3-7237-4b7b-89e0-aeb6565fc70b`，端点 `/consumers/`，scope `User.Read Files.ReadWrite.AppFolder offline_access`，书库根目录为 `/me/drive/special/approot`（应用专用目录）。

需要访问 OneDrive 任意目录时，自行注册 Entra 应用并覆盖：

```bash
./gradlew assembleAppCoreDebug \
  -PCALIBRE_ONEDRIVE_CLIENT_ID=<你的应用ID> \
  -PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access
```

工作/学校账号用 `-PCALIBRE_ONEDRIVE_ACCOUNT_TYPE=work-school`，指定租户用 `tenant` 并加 `-PCALIBRE_ONEDRIVE_TENANT_ID=<租户ID>`；这两类账号必须提供自定义客户端 ID（`OneDriveDefaults.clientId` 会显式报错）。

## 新增文件（无上游冲突）

- `app/src/main/java/io/legado/app/domain/model/CalibreLibraryModels.kt`
- `app/src/main/java/io/legado/app/domain/gateway/{MetadataProvider,BlobStore,CalibreLibraryGateway}.kt`
- `app/src/main/java/io/legado/app/data/source/calibre/{CalibreQueryRunner,CalibreMetadataReader,AndroidCalibreQueryRunner,OneDriveDefaults,OneDriveHttp,OneDriveAuthClient,OneDriveBlobStore,CalibreBookLauncher,AndroidCalibreBookImporter}.kt`
- `app/src/main/java/io/legado/app/data/repository/CalibreLibraryRepository.kt`
- `app/src/main/java/io/legado/app/data/security/AndroidOneDriveTokenStore.kt`
- `app/src/main/java/io/legado/app/di/calibreModule.kt`
- `app/src/main/java/io/legado/app/feature/calibre/{CalibreContract,CalibreViewModel,CalibreScreen}.kt`
- `app/src/test/java/io/legado/app/data/...` 与 `app/src/test/resources/calibre/`
- M1 多书库与 WebDAV 适配：`app/src/main/java/io/legado/app/data/source/calibre/{HttpTransport,OkHttpTransport,PrefixedBlobStore,WebDavBlobStore,LibrarySourceStore,DataStoreLibrarySourceStore,OneDriveAuthorizer}.kt`、`app/src/main/java/io/legado/app/data/security/AndroidLibrarySecretStore.kt`、`app/src/main/java/io/legado/app/data/repository/{CalibreSourceRuntime,CalibreSourceManager}.kt`
- M1 测试：`app/src/test/java/io/legado/app/data/source/calibre/webdav/{WebDavTestServer,WebDavBlobStoreTest}.kt`、`app/src/test/java/io/legado/app/data/repository/{CalibreSourceManagerTest,CalibreSourceRuntimeFactoryTest}.kt`
- M1-B 协议来源：`app/src/main/java/io/legado/app/data/source/calibre/HttpAuth.kt`、`app/src/main/java/io/legado/app/data/source/calibre/opds/{OpdsFeed,OpdsClient,OpdsLibraryGateway}.kt`
- M1-B 测试：`app/src/test/java/io/legado/app/data/source/calibre/opds/{OpdsTestServer,OpdsFeedParserTest,OpdsLibraryGatewayTest}.kt`
- 交接资产：`HANDOFF.md`（进度/架构/验证/下一步）、`tools/jvm-verify/`（仓库内纯 JVM 验证工程）、`docs/dev/calibre-md3/`（原始需求文档归档）
- Phase 3 文案资源：`app/src/main/res/values{,-zh-rCN,-zh-rHK,-zh-rTW}/strings_calibre.xml`、`strings_library.xml`（4 个语言各 111 / 79 条）

## M1 变更说明（不改上游文件）

- HTTP 抽象收敛：`HttpTransport` / `HttpTransportResponse` / `JdkHttpTransport` 迁至 `HttpTransport.kt`；`OneDriveHttp.kt` 保留 `typealias` 兼容旧调用；生产统一使用 `OkHttpTransport`（支持 WebDAV `PROPFIND` 任意方法，关闭自动重定向避免凭据跨域泄漏）。
- 书库来源配置存独立 DataStore `calibre_library_sources`（不污染 settings DataStore）；WebDAV 密码用 Android Keystore AES-GCM 加密存 `calibre_library_secrets`，配置 JSON 不含密码。
- 每个来源使用独立缓存目录 `cache/sources/<id>/calibre/`，避免多库的 `metadata.db` 快照与正文缓存互相覆盖。
- M1 已点亮 OneDrive、WebDAV、Calibre Content Server、OPDS 四类来源；云盘 / FTP / SMB / Wi-Fi 接收仍置灰标注“即将支持”。

## M1-B 变更说明（Content Server / OPDS）

- `HttpAuthClient` 统一处理 Basic 与 Digest(MD5, qop=auth) 认证与手动重定向；仅对配置来源同源的请求携带 Authorization，跨源重定向会剥离凭据。
- `OpdsFeedParser` 解析 Atom/OPDS 1.x：兼容 Calibre Content Server 把 `RATING:/TAGS:/SERIES:/简介` 写在 `<content type="xhtml">` 的文本行，也兼容 calibre-web / Kavita / Komga 的 `dc:language`、`dc:publisher`、`meta calibre:series` 等常见字段；`sample` acquisition 链接会被忽略。
- `OpdsLibraryGateway` 刷新时先走根 feed：若直接含书籍就翻页抓全；若是导航 feed，优先抓“全部图书”入口（Calibre 的 `By Title`/`By Newest`、Calibre-Web 的 Alphabetical/All books 等），其次限制深度合并多个书籍 feed 并按条目 id 去重。搜索、分面、排序、分页在内存中完成；刷新失败保留上次成功快照。
- 抓取上限：单次刷新最多 200 页、20000 条目（避免异常 feed 无限翻页）；OPDS 目录若不提供“全部图书”入口，兜底合并最多 8 个导航 feed（每 feed 最多跟 3 页 next），可能不是全集，需用户配置指向书籍列表 feed 的地址。
- Content Server 的正文直接使用 OPDS acquisition 链接（calibre 的 `/get/<fmt>/<id>` 直链），由 `OpdsLinkBlobStore` 复用 `CalibreBookLauncher` 的按需下载与缓存（缓存目录仍为 `cache/sources/<id>/calibre/books/`）。
- Content Server 填首页地址即可，自动拼接 `/opds`；若地址已包含 `/opds` 或带 `--url-prefix` 前缀则原样保留。WebDAV 适配器目前仍只支持 Basic（未接 Digest）；Content Server / OPDS 已支持 Digest。

## M5 · 「书库」Tab 聚合（2026-12-26）

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/src/main/java/io/legado/app/ui/main/MainDestination.kt` | `Explore` 的 `labelId` 由 `R.string.discovery` 改为新增的 `R.string.library`（书库） | 原「发现」Tab 升级为「书库」，内部第一个子书库仍是「发现」 |
| `app/src/main/java/io/legado/app/ui/main/MainPagerTopBar.kt` | `MainPagerPageChrome` / `MainPagerPageChromeEffect` 新增可选 `onTitleClick`；标题可点时尾部显示 `▾` 并包成 clickable | 书库 Tab 点顶栏切换子书库 |
| `app/src/main/java/io/legado/app/ui/main/MainScreen.kt` | 新增参数 `onOpenCalibreBook`；`MainDestination.Explore` 分支由 `ExploreMainRoute` 改为 `LibraryHomeRoute` | 书库 Tab 容器 + 云端书籍打开阅读器 |
| `app/src/main/java/io/legado/app/ui/main/MainNavGraph.kt` | `MainScreen(...)` 传入 `onOpenCalibreBook`（`MainRouteReadBook`） | 同上 |
| `app/src/main/java/io/legado/app/ui/main/my/MyScreen.kt` | 移除「Calibre 书库」入口项（参数保留，避免调用点连锁改动） | 入口统一到「书库」Tab 顶栏弹层 |
| `app/src/main/java/io/legado/app/feature/explore/ExploreMainRoute.kt` | 新增可选 `onTitleClick` 并透传给两处 chrome 注册 | 内置子书库沿用现实现，仅补顶栏点击 |
| `app/src/main/java/io/legado/app/feature/calibre/CalibreScreen.kt` | `CalibreRoute` 新增 `embedded` / `onTitleClick` / `requestedSourceId` 参数：内嵌时改用 `MainPagerPageChromeEffect`（副标题 + 刷新 action，无自带顶栏），按 `requestedSourceId` 切换来源；非内嵌保留原 AppScaffold 形态 | 作为「书库」Tab 的 Calibre 子书库显示 |
| `app/src/main/java/io/legado/app/di/calibreModule.kt` | 绑定 `LibrarySelectionStore`（DataStore）与 `LibraryHomeViewModel` | 子书库选择持久化 |
| `app/src/main/res/values*/strings.xml` | 新增 `library*` 文案 | 同上 |

新增文件：`data/source/calibre/LibrarySelectionStore.kt`、`feature/library/LibraryHomeContract.kt`、`feature/library/LibraryHomeViewModel.kt`、`feature/library/LibraryHomeRoute.kt`。

## M5-B · Calibre 子库只读网格与格式弹层（2026-12-26）

仅新增文件与 `feature/calibre` 内部改动，不新增上游挂载点。

| 文件 | 改动 |
|---|---|
| `feature/calibre/CalibreContract.kt` | 新增 `CalibreFormatUi`；`CalibreBookUiItem` 增补 `intro` / `publisher` / `formatDetails`；`CalibreUiState` 增补 `sheetBookId` / `sheetFormat`；新增 intent：`OpenBookSheet` / `DismissBookSheet` / `SelectSheetFormat` / `DownloadAndRead`，`FilterChanged` 增加 `format`（默认 null） |
| `feature/calibre/CalibreViewModel.kt` | 打开格式弹层、记录本地默认格式（内存 map，不回写）、按所选格式走 `CalibreBookLauncher.prepare(book, format)`，成功后经 `CalibreEffect.OpenReader` 进阅读器 |
| `feature/calibre/CalibreScreen.kt` | 内容区改为 3 列只读网格 + 4 个筛选下拉 chip（作者/系列/标签/格式）+ 书籍弹层（只读元数据、格式单选、`下载并加入书架`）；删除旧 `FacetRow` / `BookRow` |
| `data/source/calibre/CalibreBookLauncher.kt` | `prepare(book, preferredFormat)` 支持指定格式，缺省仍按 EPUB > MOBI > AZW3 > PDF > TXT |
| `app/src/test/.../CalibreBookLauncherTest.kt` | 新增「指定 MOBI / PDF / 默认 EPUB」用例（jvm-verify 共 74 例） |

## M5-C · 默认顶栏（非横划）下的书库切换入口（2026-12-26）

默认 `usePagerTopBar=false` 时主壳不挂 `MainPagerTopBar`，子页走各自顶栏，之前的 `onTitleClick` 只在横划顶栏生效导致没有切换入口。这轮把标题点击能力补进各引擎顶栏：

| 文件 | 改动 |
|---|---|
| `ui/widget/components/topbar/GlassMediumFlexibleTopAppBar.kt` | 新增可选 `onTitleClick`：Material 分支给 `AdaptiveAnimatedText` 加 clickable，Oxygen 分支给 `AppText` 加 clickable，Coui/Mochi 透传，Miuix 分支追加一个 `ArrowDropDown` action 兜底 |
| `ui/widget/components/coui/AppCouiTopBar.kt` | 新增 `onTitleClick` 参数，标题文本加 clickable |
| `ui/widget/components/mochi/MochiTitleBar.kt` | 新增 `onTitleClick` 参数，标题层加 clickable |
| `ui/widget/components/topbar/DynamicTopAppBar.kt` | 新增 `onTitleClick` 透传给 `GlassMediumFlexibleTopAppBar`（选择态下禁用） |
| `feature/explore/ExploreMainRoute.kt` | 两处 fallback 顶栏标题改为「书库 ▾」并传 `onTitleClick` |
| `feature/calibre/CalibreScreen.kt` | `embedded` 且无主壳顶栏时自绘 `GlassMediumFlexibleTopAppBar`（书库 ▾ + 只读副标题 + 刷新）再放内容 |

## M5-D · 添加书库面板、OneDrive 登录入口与改名（2026-12-26）

| 文件 | 改动 |
|---|---|
| `feature/library/LibraryHomeRoute.kt` | 切换书库弹层「＋ 添加书库」不再跳旧页，改为打开应用内添加书库面板：来源选择（OneDrive / WebDAV / Content Server / OPDS）→ 表单 / OneDrive 设备码登录对话框；弹层内容加 `verticalScroll` 防按钮被 80% 高度裁掉；书库行内支持删除 |
| `feature/library/LibraryAddContract.kt`、`LibraryAddViewModel.kt`（新增） | 添加书库专用 ViewModel：OneDrive（未授权时自动设备码登录 → 添加）、WebDAV、Content Server、OPDS；与 CalibreViewModel 解耦，打开面板时不自动刷新默认书库 |
| `feature/library/LibraryHomeViewModel.kt` | `Select` 以管理器来源为准并同步 `sources.select(id)`；新增 `Remove` |
| `di/calibreModule.kt` | 注册 `LibraryAddViewModel` |
| `ui/main/MainScreen.kt` | 移除 `LibraryHomeRoute` 的 `onManageLibraries` 参数 |
| `res/values*/strings.xml`、`res/values-zh-rCN` 等 + `src/debug/res/*` | `app_name` 改为 `KUreader` / 简中「酷阅」/ 繁中「酷閱」；debug 覆盖资源同步（原来 debug 是 `legado·D` / `阅读·D`） |

## M5-E · 添加书库流程对齐 CaliMob、设置文案与应用名（2026-12-26）

| 文件 | 改动 |
|---|---|
| `feature/library/LibraryAddContract.kt` | 重写：`AddLibraryPage`（PICKER / ONEDRIVE / WEBDAV / CONTENT_SERVER / OPDS）+ 状态含 `busy/status/testOk/auth/browsing/path/folders/libraryFound`；新增目录浏览与测试连接 intents |
| `feature/library/LibraryAddViewModel.kt` | 重写：OneDrive 设备码 → 浏览 OneDrive 目录 → 探测 `metadata.db`；WebDAV 表单测试/连接后浏览目录；Content Server / OPDS 表单测试与连接；统一 30s 超时提示“连接太慢，请重试” |
| `feature/library/AddLibraryScreen.kt`（新增） | 整页流程（全屏 Dialog）：来源选择页（Calibre 书库来源 + 置灰“即将支持”项）→ OneDrive 设备码面板 / 表单 / 目录选择器（找到书库 / 非书库提示 / 上一级 / 连接） |
| `feature/library/LibraryHomeRoute.kt` | 旧 `LibraryAddSheet` 及表单整段删除，改调 `AddLibraryScreen` |
| `ui/config/themeConfig/NavIconManageSheet.kt` | 导航图标管理里 Explore 项文案 `R.string.discovery` → `R.string.library` |
| `res/values*/strings.xml` | `theme_manage_show_discovery` → 书库 / 顯示書庫 / Show Library；`app_name` 默认（非英文）改“酷阅 / 酷阅·A”，新增 `values-en` 覆盖 `KUreader / KUreader·A`；debug overlay 同步（`debug/res/values` 默认酷阅，新增 `debug/res/values-en`） |

## M5-F · 去掉默认 OneDrive、书库顶栏动态标题、精简主题风格（2026-12-26）

| 文件 | 改动 |
|---|---|
| `data/repository/CalibreSourceManager.kt` | 首次初始化不再种 `onedrive-default`，init 时清理旧数据里的该占位来源；`remove()` 不再兜底重建；无来源时 `activeId=null` |
| `feature/library/LibraryHomeRoute.kt` | 按当前子书库计算 `currentTitle`（发现 / 来源显示名）并传给两处子页 |
| `feature/explore/ExploreMainRoute.kt` | 新增 `headerTitle`，透传给顶栏 chrome 与两处自绘顶栏 |
| `feature/calibre/CalibreScreen.kt` | 新增 `headerTitle`，嵌入时顶栏标题显示来源名，副标题固定“Calibre 书库 · 只读” |
| `ui/main/MainPagerTopBar.kt` | `MainPagerPageChrome` 新增 `title`，横划顶栏优先用页面标题 |
| `res/values/arrays.xml`、`values-zh-rCN/arrays.xml`、`values/array_values.xml` | `composeEngine` / `composeEngine_value` 仅保留 Material Design |
| `ui/config/themeConfig/ThemeConfigScreen.kt` | 主题风格下拉去掉 Oxygen 附加项；历史非 Coui 值统一显示 material |
| `ui/theme/ThemeResolver.kt` | oxygen / miuix / mochi 已保存值统一回退 Material |
| `feature/library/LibraryAddViewModel.kt` | 移除 full-access 的 client id 拦截（同源插件确认内置 client id 支持全盘，且本次以 `-PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access` 构建） |
| `app/src/test/.../CalibreSourceManagerTest.kt` | 按“无默认来源”重写 4 个用例并补 1 个迁移用例（jvm-verify 75 例） |

## M5-G · 封面加载、只读书籍详情页、网格/列表切换（2026-12-26）

| 文件 | 改动 |
|---|---|
| `domain/gateway/CalibreLibraryGateway.kt` | 新增 `cover(bookId): ByteArray?`（默认返回 null） |
| `data/repository/CalibreLibraryRepository.kt` | 实现 `cover`：按 `coverPath` 读 `cover.jpg`（8MB 上限） |
| `data/source/calibre/opds/OpdsLibraryGateway.kt` | 实现 `cover`：经 `OpdsClient.open(coverPath)` 取 feed 封面链接 |
| `feature/calibre/CalibreCoverLoader.kt`（新增） | 内存 LRU + 磁盘缓存（`cacheDir/calibre-covers/<source>/<bookId>.img`），缺失结果内存记忆防重复请求；注册为 Koin single |
| `feature/calibre/CalibreContract.kt` / `CalibreViewModel.kt` | UI 项新增 `languages/year/tagList`，状态新增 `activeSourceId/listMode`；新增 `ToggleViewMode`；新增 `loadCover(bookId)` |
| `feature/calibre/CalibreBookDetail.kt`（新增） | 全屏只读元数据页（封面、标题、作者、评分、元数据行、标签、可展开简介、版本单选、底部下载按钮） |
| `feature/calibre/CalibreScreen.kt` | 网格卡片加载封面；新增列表视图 `CalibreListRow` 与切换按钮；底部 `contentPadding` 按 `LocalBottomOverlayPadding` 预留（120dp 兜底） |
| 测试 | `CalibreLibraryRepositoryTest`、`OpdsLibraryGatewayTest` 各补封面用例（jvm-verify 77 例） |

## M5-H · 排序、标签跳转与书籍详情页改版（2026-12-26）

| 文件 | 改动 |
|---|---|
| `feature/calibre/CalibreContract.kt` | `CalibreUiState` 新增 `selAuthor/selSeries/selTag/selFormat/sort/descending`（默认 `LibSort.TIMESTAMP` 倒序）；新增 `SortChanged` intent |
| `feature/calibre/CalibreViewModel.kt` | 默认 filter 改为 `defaultFilter()`（加入时间倒序）；`FilterChanged` 改为在原 filter 上 copy 并同步 sel* 状态（不再把排序重置为书名）；新增 `SortChanged`；切库/删库重置筛选与排序 |
| `feature/calibre/CalibreScreen.kt` | 筛选 chip 改读 ViewModel 状态；新增 `SortMenu`（加入时间 / 书名 / 作者 / 系列 / 评分 / 文件大小）；详情页回调 `onTagClick` 触发筛选并关闭详情 |
| `feature/calibre/CalibreBookDetail.kt` | 界面重写：`AppScaffold` + `GlassSmallTopAppBar`（统一顶栏）、封面卡片带阴影、元数据卡、`AssistChip` 标签（可点击）、分区标题、圆角版本卡片、底部按钮栏（含 `tonalElevation` 与只读说明） |

## M6 · 全应用统一书籍详情 UI、书库接入搜索（2026-12-26）

| 文件 | 改动 |
|---|---|
| `feature/book/info/UnifiedBookInfoScreen.kt`（新增） | 统一详情页：封面/标题/作者/来源 → 快捷动作（已在书架 / 阅读记录 / 换源 / 格式）→ 阅读记录卡 → 元数据卡 → 标签 → 简介 → 底部「阅读/继续阅读」；顶栏右上保持 legado 原动作（编辑/分享/更多），不再显示只读徽标；复用 `BookInfoViewModel` 的 intent 与 ChangeSourceSheet / ShelfDeleteSheet / ReadRecordSheet / 冲突与私密弹层 |
| `ui/book/info/BookInfoRouteScreen.kt` | 渲染从 `BookInfoScreen` 切到 `UnifiedBookInfoScreen`（书架书、书源书、搜索候选共用） |
| `feature/calibre/CalibreBookDetail.kt` | 改为同一套布局：快捷动作行（加入书架/已在书架、阅读记录、换源、格式）、阅读记录卡、去掉只读徽标与只读说明；主按钮按格式书架状态显示「继续阅读 / 下载并阅读」 |
| `feature/calibre/CalibreContract.kt`、`CalibreViewModel.kt` | 新增 `CalibreShelfFormatUi/CalibreReadingUi/CalibreSwitchCandidateUi`；详情状态（detailBook/shelfFormats/detailReading/sourceCandidates）；intent：OpenBookById / AddToShelf / OpenShelfBook / RemoveFromShelf / FindSource；换源仅搜 legado 书源并排除 `calibre://` 条目 |
| `data/source/calibre/CalibreShelfLinkStore.kt`、`data/repository/CalibreShelfRepository.kt`（新增） | 书架映射改为 `(来源, 书, 格式) → bookUrl`；仓库封装 Book 读取 / 移除，ViewModel 不直连 DAO（通过 `verifyConfigArchitecture` 护栏） |
| `data/source/calibre/CalibreSearchSource.kt`、`domain/gateway/CalibreBookSearchProvider.kt`、`data/repository/CalibreBookSearchProviderImpl.kt`（新增） | 内置书源「书库」（`calibre://library`），`App.onCreate` 播种；搜索遍历全部已添加书库，结果 `originName = 书库 · 来源名`，bookUrl 为 `calibre://<sourceId>/<bookId>` |
| `data/repository/CalibreSourceManager.kt` | 新增 `withRuntime(sourceId)`：活动来源复用运行时，其他来源临时创建用完即关 |
| `domain/usecase/SearchBooksUseCase.kt`、`ui/book/search/SearchViewModel.kt` | 拦截内置书源；书库结果走搜索提供方；对书库结果点「加入书架」改为跳转详情 |
| `ui/main/MainNavKey.kt`、`MainNavGraph.kt`、`MainScreen.kt`、`feature/library/LibraryHomeRoute.kt` | 新增 `MainRouteCalibreBook(sourceId, bookId)`；搜索结果点击书库条目进该路由（自动打开详情、关闭即返回）；换源候选跳 `MainRouteBookInfo` |
| 只读文案清理 | 移除详情页/书库副标题/切换弹层/添加书库页的只读徽标与说明，以及 `library_readonly*` 字符串资源 |
| `di/calibreModule.kt` | 绑定 `CalibreShelfRepository` |

## M6-B · 速度与操作优化（2026-12-26）

| 文件 | 改动 |
|---|---|
| `data/repository/CalibreLibraryRepository.kt` | 快照落盘为稳定文件 `cacheDir/calibre/metadata.db` + `metadata.hash`；新增 `restoreSnapshot()`（进程重启后不触网直接恢复可用，失败自动清理）；`refresh()` 先恢复快照、下载到临时文件校验后原子替换；旧版 UUID 临时快照自动清理 |
| `domain/gateway/CalibreLibraryGateway.kt`、`data/source/calibre/opds/OpdsLibraryGateway.kt` | 接口新增 `restoreSnapshot(): Boolean`（默认 `isReady()`；OPDS 判断内存快照） |
| `feature/calibre/CalibreViewModel.kt` | `doRefresh` 快照先行：有快照先出首屏（`loading=false`）再后台刷新；刷新未变化时不重查列表、不提示「已是最新」；`loadMore` 增加 `loading` 守卫；`PAGE_SIZE` 50 → 80；`findSource` 改为流式更新（每来一批候选就刷新 UI）、可取消（`sourceSearchJob`）、上限 30 条、失败写入错误信息 |
| `feature/calibre/CalibreScreen.kt` | 网格 / 列表外套 `AppPullToRefresh` 支持下拉刷新；`snapshotFlow` 监听最后可见项，提前 8~9 项触底自动 `LoadMore`（原「加载更多」按钮保留兜底） |
| `feature/calibre/CalibreCoverLoader.kt` | 内存 LRU 48 → 200、missing 缓存 256 → 512；远端拉取加 `Semaphore(5)` 并发限流；磁盘命中不占并发额度，进入限流后再检查一次磁盘避免重复拉取 |
| `data/repository/CalibreBookSearchProviderImpl.kt` | 多个书库并行搜索（`async/awaitAll`）；每个库优先用 `restoreSnapshot()` 的磁盘/内存快照，没有快照才刷新 |
| `app/src/test/.../CalibreLibraryRepositoryTest.kt` | 新增 2 例：重启后从磁盘恢复快照不触网；恢复后未变化的 `refresh` 不换快照、哈希一致（jvm-verify 79 例） |

## M7 · 应用图标更换 & 切换图标精简（2026-12-26）

| 文件 | 改动 |
|---|---|
| `res/drawable-xxxhdpi/ic_launcher_foreground*.png`（新增） | 两套图标的前景（108dp=432px，透明底，线稿居中于 66dp 安全区）与单色剪影（Android 13 主题图标）：`ic_launcher_foreground[_m]`（苹果女孩）、`ic_launcher_foreground_alt[_m]`（动物书筒） |
| `res/mipmap-anydpi-v26/{ic_launcher,ic_launcher_round,launcherw,launcher0}.xml` | 自适应图标改指向新前景/单色；`ic_launcher`/`launcherw` = 图标 1（默认），`launcher0` = 图标 2；删除 `launcher1..6.xml` |
| `res/mipmap-*/ic_launcher*.webp`、`res/drawable/ic_launcher.webp` | 用图标 1 重新生成各密度方形/圆形传统图标（供 <8.0 与通知/朗读封面用） |
| `res/drawable/ic_launcher{1..7}*.xml`、`ic_launcher_foreground*.xml` | 删除旧矢量图标 |
| `res/values/colors.xml` | `ic_launcher_background` = `#FAF5EA`，新增 `ic_launcher_background_alt` = `#EDF4EC`；删除 `ic_launcher_background_w` |
| `AndroidManifest.xml` | 只保留 `LauncherW`（图标 1）与 `Launcher0`（图标 2）两个图标别名，移除 `Launcher1..6` |
| `ui/main/MainActivity.kt` | 删除 `Launcher1..6` 类 |
| `ui/config/themeConfig/LauncherIconPickerSheet.kt` | 切换图标列表只保留两项，第一项（`ic_launcher`）默认；`LauncherIcons.canonical()` 把旧值统一归到第一项 |
| `help/LauncherIconHelp.kt` | `changeIcon` 只处理两个别名，其余值回退第一项；新增 `sync()` 启动校正（旧值迁移，避免升级后桌面入口消失） |
| `App.kt` | 启动时 `LauncherIconHelp.sync(get<AppShellSettingsGateway>().currentSettings.launcherIcon)` |
| `res/values*/arrays.xml`、`res/values/array_values.xml` | `icon_names` / `icons` 数组缩减为两项 |

## M8 · 关于界面品牌化 + 搜索排序 + 版本 1.0.1-beta + 元数据修复（2026-12-26）

| 文件 | 改动 |
|---|---|
| `ui/about/AboutScreen.kt`、`ui/about/MiuixAboutScreen.kt` | 项目主页 / GitHub / 贡献者链接由 `HapeLee/legado-with-MD3` 改为 `qishangjh/CalibreMD3` |
| `help/update/AppUpdateGitHub.kt` | 检查更新仓库 `repoPath` 改为 `qishangjh/CalibreMD3` |
| `res/values*/strings.xml`（values / zh-rCN / zh-rTW / zh-rHK） | `about_description`、`app_share_description`、`contributors_summary` 改为酷阅品牌文案 |
| `res/values/colors.xml` | `ic_launcher_background` / `ic_launcher_background_alt` 改为 `#FFFFFF` 白底 |
| `app/version.properties`、`app/build.gradle.kts` | 版本 `3.26.34` → `1.0.1`；`VERSION_SUFFIX=1` 时 versionName 追加 `-beta` |
| `domain/usecase/SearchBooksUseCase.kt` | `SearchResultMerger` 排序重构：桶优先级「标题完全匹配 > 前缀 > 包含 > 其他」；桶内「书库（`calibre://`）置顶，再按加入时间倒序」，替换原「按来源数降序」 |
| `data/repository/CalibreBookSearchProviderImpl.kt` | 书库搜索结果 `time` 用 Calibre `timestamp` 解析（ISO / 空格 / 纯日期回退当前时间），让「加入时间倒序」生效 |
| `data/repository/CalibreShelfRepository.kt` | 新增 `applyMetadata`：加入书架后回写标签（tags→kind）、作者、简介、来源名（书库 · 来源名） |
| `feature/calibre/CalibreViewModel.kt` | `prepareBook` 导入成功后调用 `applyMetadata` 回写元数据 |
| `ui/book/info/UnifiedBookInfoScreen.kt`、`feature/calibre/CalibreBookDetail.kt` | 元数据行 value 文字显式 `onSurface` 颜色，修复夜间模式字体黑色 |

## M9 · 修复书库书籍打不开/无标签/夜间黑字/图标白底/启动黑屏（2026-12-26）

| 文件 | 改动 |
|---|---|
| `data/repository/CalibreShelfRepository.kt` | `applyMetadata` 不再改写 `originName`（本地书籍靠 `originName.endsWith(".epub")` 判断 `isEpub`，改写会导致类型识别失败、正文加载不出）；标签回写 tags + series 到 `kind`，加日志 |
| `feature/calibre/CalibreViewModel.kt` | 同步 `applyMetadata` 新签名 |
| `data/source/calibre/AndroidCalibreBookImporter.kt` | 导入前用 `LocalBook.saveBookFile` 保存到「书籍保存位置」，未设置时回退直接导入缓存文件 |
| `ui/book/info/UnifiedBookInfoScreen.kt` | `QuickAction` 图标与文字显式 `onSurface` 颜色，修复夜间模式「已在书架/阅读记录/换源/格式」一排显示黑色 |
| `res/mipmap-*/ic_launcher*.webp`、`res/drawable/ic_launcher.webp` | 传统图标背景由米黄 `#FAF5EA` 重制为纯白 `#FFFFFF` |
| `res/values/themes.xml` | `Theme.App.Starting` 的 `windowSplashScreenBackground` 改为白色 |
| `AndroidManifest.xml` | `MainActivity` 接上 `Theme.App.Starting`（此前定义了 Splash 主题但未启用），消除冷启动黑屏 |


## M10 · applicationId 改为自有域名 + 签名/发布切到仓库所有者（2026-12-26）

| 文件 | 位置 | 改动 | 原因 |
|---|---|---|---|
| `app/build.gradle.kts` | `defaultConfig.applicationId` | `io.legato.kazusa.calibre` → `io.github.qishangjh.kureader` | 使用仓库所有者自有包名，`namespace` 保持 `io.legado.app` 不变 |
| `.github/workflows/auto-release.yml`、`release.yml` | 签名/发布门槛 | `github.actor == 'HapeLee'` → `github.repository_owner == 'qishangjh'` | 签名与发布只对仓库所有者生效，fork PR 不提供 secrets |
| `.github/workflows/build-apk-for-user.yml` | 构建步骤 | 改构建并分发 Release 变体（正式签名、R8），产物名统一为 `KUreader-*` | 用户构建包与正式发布一致 |
| `baselineProfile/src/main/java/io/legado/baselineprofile/*.kt` | 默认包名兜底 | 同步为新 applicationId | 手动跑 Macrobenchmark 时包名兜底值保持正确 |

## 上游文件改动补充登记（2026-12-28 审计补齐）

2026-12-28 同步机制审计发现：相对上游基线 `0fa3bcb` 改/删了 113 个上游文件，本表此前只登记 49 个，另有 **65 个**（改 29、删 36，含本次删除的 `autoupdatefork.yml`）漏登。以下按文件补齐，后续同步按此逐条核对。

### 构建 / CI / 仓库配置（改）

| 文件 | 改动 | 原因 |
|---|---|---|
| `.github/workflows/verify.yml` | 门禁分层：PR 与 main push 只跑快门禁（编译 + 架构护栏 + 全量 JVM 单测）；新增 `schedule` 每周一 03:00 UTC 慢巡检与 `workflow_dispatch.full_gate` 输入（lint + androidTest 编译）；移除 `assembleApp*Debug` / `assembleAppCoreRelease` | 把门禁耗时压到 ~1 分钟；发布包由 `Auto Build` 负责，避免重复构建 |
| `.gitignore` | 追加 `*.jks`、`*.keystore` | 签名密钥绝不入库 |
| `README.md` | 重写为「酷阅 KUreader」品牌 README（徽章、下载、功能、路线图、`README_EN.md` 链接） | 项目品牌化 |
| `scripts/run-gradle-with-retry.sh` | 注释同步门禁分层与耗时说明 | 与 `verify.yml` 保持一致 |
| `baselineProfile/src/main/java/io/legado/baselineprofile/BaselineProfileGenerator.kt`、`baselineProfile/src/main/java/io/legado/baselineprofile/StartupBenchmarks.kt` | 默认包名兜底 `io.legato.kazusa` → `io.github.qishangjh.kureader` | 与 `applicationId` 保持一致 |

### 业务源码（改）

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/src/main/java/io/legado/app/help/coil/CoverFetcher.kt` | 抽出 `fallbackCachedCover()`；防盗链 HTML/JSON 等非图片 200 响应不写持久缓存，进 5 分钟冷却并回退本书上次成功封面 | 坏封面文件被永久命中，书源恢复后仍显示灰图 |
| `app/src/main/java/io/legado/app/help/coil/CoverFileCache.kt` | 新增 `cacheLock` 串行化缓存读写；别名文件校验禁止目录穿越；清理空/失效别名与坏文件；校验大小上限 | 并发写坏缓存、缓存目录路径安全 |
| `app/src/main/java/io/legado/app/help/http/HttpHelper.kt` | 封面请求仅在响应成功且确认为图片（`image/` 前缀或魔数嗅探）时注入 30 天强缓存，否则 `no-store` | 防止错误页被强缓存 30 天 |
| `app/src/main/java/io/legado/app/ui/main/MainNavigator.kt` | 补 `MainRouteCalibre` / `MainRouteCalibreBook` 的返回栈分支 | 修复书库入口点击被静默忽略（`MainRouteCalibre` 分支将在 P3-T1 删除） |

### 图标资源（改）

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`、`app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml`、`app/src/main/res/mipmap-anydpi-v26/launcher0.xml`、`app/src/main/res/mipmap-anydpi-v26/launcherw.xml` | 前景/单色改指新 `ic_launcher_foreground*` / `ic_launcher_foreground_alt*`；`launcher0` = 图标 2；`launcherw` 背景改用 `ic_launcher_background` | M7 图标更换 |
| `app/src/main/res/mipmap-mdpi/ic_launcher_round.webp`、`app/src/main/res/mipmap-hdpi/ic_launcher_round.webp`、`app/src/main/res/mipmap-xhdpi/ic_launcher_round.webp`、`app/src/main/res/mipmap-xxhdpi/ic_launcher_round.webp`、`app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp` | 用图标 1 重新生成圆形传统图标 | 同上 |

### 删除的上游文件（删）

| 文件 | 原因 |
|---|---|
| `.github/workflows/legado.jks` | 上游内置签名 keystore，删除避免私钥入库 |
| `.github/workflows/autoupdatefork.yml` | 指向 `gedoor/legado` 的 `master`（本仓库无该分支），运行均为 skipped；2026-12-28 决策改为手动同步，删除以免休眠任务突然执行 |
| `app/src/main/res/drawable/ic_launcher1.xml`、`ic_launcher1_b.xml`、`ic_launcher2.xml`、`ic_launcher3.xml`、`ic_launcher4.xml`、`ic_launcher4_b.xml`、`ic_launcher5.xml`、`ic_launcher5_b.xml`、`ic_launcher6.xml`、`ic_launcher7.xml`、`ic_launcher7_b.xml`、`ic_launcher_foreground.xml`、`ic_launcher_foreground_m.xml`（均位于 `app/src/main/res/drawable/`） | 旧矢量图标，M7 换成两套新前景/单色后删除 |
| `app/src/main/res/mipmap-anydpi-v26/launcher1.xml`、`launcher2.xml`、`launcher3.xml`、`launcher4.xml`、`launcher5.xml`、`launcher6.xml` | 旧图标别名，图标精简为 `LauncherW` / `Launcher0` 两项后删除 |
| 测试（15 个，均位于 `app/src/test/java/io/legado/app/`）：`ui/theme/OxygenEngineTest.kt`、`ui/theme/OxygenTypographyTest.kt`、`ui/widget/components/AppTextFieldMiuixStateTest.kt`、`ui/widget/components/MochiControlsTest.kt`、`ui/widget/components/MochiOverlaysAndBarsTest.kt`、`ui/widget/components/OxygenPullToRefreshTest.kt`、`ui/widget/components/icon/AppIconsOxygenTest.kt`、`ui/widget/components/menu/AppChoiceCompactContractTest.kt`、`ui/widget/components/menu/AppMenuDividerContractTest.kt`、`ui/widget/components/menu/AppMiuixMenuContractTest.kt`、`ui/widget/components/menu/MenuChildrenCallbackContractTest.kt`、`ui/widget/components/menu/OxygenDropdownMenuTest.kt`、`ui/widget/components/tabRow/AppTabRowTest.kt`、`ui/widget/components/tabRow/CardTabRowTest.kt`、`ui/widget/components/topbar/OxygenTopBarActionsTest.kt` | M5-F 起 Oxygen / Miuix / Mochi 引擎不可选，清理其过时用例（提交 `1660fe2f4`） |

### 适配 Material-only 的测试改动（改）

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/src/test/java/io/legado/app/feature/settings/search/ExtendedSettingsSearchTest.kt` | 删除 Mochi 专属设置搜索用例 | 引擎已移除 |
| `app/src/test/java/io/legado/app/ui/main/MainNavRouteRegistryTest.kt` | 收集路由时跳过 `MainRouteConst`，按声明区间切片 | 常量容器不算目的地 |
| `app/src/test/java/io/legado/app/ui/main/bookshelf/BookshelfSelectionBarTest.kt` | 引擎改 `material`，不再断言 Oxygen 的 20dp 留白，改为校验对齐不抖动 | 同上 |
| `app/src/test/java/io/legado/app/ui/theme/AppThemeEngineTest.kt` | 删除 Miuix / Mochi 主题用例 | 同上 |
| `app/src/test/java/io/legado/app/ui/theme/ComposeEngineTest.kt` | 去掉 Miuix 大小写用例，仅保留 material 回退断言 | 同上 |
| `app/src/test/java/io/legado/app/ui/widget/components/CouiFloatingAndMenusTest.kt` | 引擎列表收敛为 `material` / `coui`，去掉 Miuix squircle 分支 | 同上 |
| `app/src/test/java/io/legado/app/ui/widget/components/OptionSheetAndDialogContractTest.kt` | 删除 Miuix 弹层相关断言 | 同上 |
| `app/src/test/java/io/legado/app/ui/widget/components/SearchBarEngineTest.kt` | 删除 Oxygen 搜索栏用例 | 同上 |
| `app/src/test/java/io/legado/app/ui/widget/components/TopBarActionButtonInteractionTest.kt` | `miuix` 校验改为 `material`，删原生尺寸断言 | 同上 |
| `app/src/test/java/io/legado/app/ui/widget/components/menu/SelectionItemCardMenuContractTest.kt` | 注释去掉 Mochi 引用 | 文档同步 |

## 上游同步记录

### 2026-12-28：`d0975f3` → `0fa3bcb`

- 上游范围：`3.26.34` 之后 4 个提交（`8592aca1` 导航图标日/夜间配置、`a11d0b0a` TOC 搜索路径剪枝、`80045b82` 启动/滚动/阅读性能优化、`68ddc061` FastScroller/Sheet/类预加载修复）。
- 合并提交：`e4b529f9`。
- 冲突文件：`ui/config/themeConfig/NavIconManageSheet.kt`。处理方式：采用上游的日/夜间图标能力与 `rss`/`my` 目的地，同时保留本分支把 `explore` 标签改为 `R.string.library`（「书库」）的改动。
- 验证：`tools/jvm-verify` 测试通过；Android 编译/lint/真机未执行（当前环境缺 Android SDK 与子模块）。
- 关联文档：审查报告归档为 `docs/dev/calibre-md3/代码审查报告-20261228.md`，后续计划见 `docs/dev/calibre-md3/后续优化项目书.md`。

## 缺陷修复记录（Phase 0 / Phase 1 / Phase 2）

| 阶段 | 合并内容 | 合并提交 | 验证 |
|---|---|---|---|
| Phase 0 | reader 租约与来源切换并发安全（BUG-04/HIGH-04）、认证异常透传（BUG-05/BUG-10）、OneDrive 401 重试单位（BUG-06）、format 校验与缓存路径安全（BUG-08）、分页复位与添加书库取消（HIGH-02/03）、全局搜索先切来源（HIGH-01） | `050bc461` | `tools/jvm-verify` 108 通过 |
| Phase 1 | SQL 系列排序/精确筛选/多词搜索/语言大小写（BUG-01/02/03/12）、OPDS 评分尺度与格式白名单（BUG-09/HIGH-13）、缓存大小校验与 OneDrive 错误路径（BUG-11/HIGH-10）、导入唯一文件名与封面并发（HIGH-06/10.3）、初始化重试与状态恢复（BUG-07/HIGH-15/17/09）、OneDrive 令牌保留（HIGH-08） | `6abf90bf`、`0e36f55c`、`cea076ff`、`e475050c`、`65a37f8b`、`6caaa71f`、`55eb8954` | `tools/jvm-verify` 125 通过 |
| Phase 2 | 下载严格大小校验与夹具对齐（P2-T1）、非活动 runtime 缓存与删除来源清理（HIGH-05/07/19/11 输入校验，P2-T2）、OPDS 空库与截断标记（HIGH-16，P2-T3）、WebDAV 重定向与 Digest nc/多 challenge/SHA-256（HIGH-11/12，P2-T4）、DataStore 配置损坏显式报错（HIGH-14，P2-T5）、搜索错误可见与换源排除内置书库（HIGH-18/20，P2-T6）、空状态/表单保存反馈/删除文案与失败提示（UI-02~06/10，P2-T7） | `5c5546e6`、`33f1ff49`、`2241a28c`、`b20ee8f9`、`8522c981`、`2669f8ad`、`3dbfeb92`、`020f9754` | `tools/jvm-verify` 143 通过 |
| Phase 3 | 旧入口清理：删 `MainRouteCalibre`/`onNavigateToCalibre` 与 `CalibreScreen` 旧来源管理弹层，空状态改走 `AddLibraryScreen`/书库切换弹层（UI-09，P3-T1）；书库页国际化 `strings_calibre.xml`（4 套 ×104 条）+ 封面失败三态与详情页重试（UI-01/08，P3-T2）；添加书库/书库主页国际化 `strings_library.xml`（4 套 ×75 条）（UI-01，P3-T3）；无障碍语义/选中态/禁用原因/48dp 触控目标，追加 `*_a11y_*` 文案（UI-07，P3-T4） | `6ea7dea5`、`9fe3e5f3`、`535edca5`、`23baa8d1` | `tools/jvm-verify` 143 通过 |

- 详细审查与遗留：`docs/dev/calibre-md3/Phase0审查意见.md`、`Phase1审查意见.md`、`Phase2审查意见.md`、`Phase3审查意见.md`。
- 当前环境缺 Android SDK 与子模块，Phase 0/1/2 的 Android 侧改动尚未编译/真机验证，需在 Android 环境补跑门禁。
