# 酷阅 · KUreader

**把云盘里的 Calibre 书库接进手机：浏览书目、按需下载、加入书架、直接阅读。**

酷阅（KUreader）是基于 [legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) 改造的 Android 阅读客户端，当前发布节奏为 **Beta**。它保留 Legado 的阅读器、TTS、漫画、有声书、书源、RSS、AI 等全部能力，并以「书库」为主线重做了一套 **Calibre 云书库接入**：在手机上浏览云盘里的 Calibre 书库，选格式下载并加入书架，书库同时作为内置书源接入全局搜索。

- 应用名：酷阅（英文 locale 下为 KUreader）
- 包名：`io.legato.kazusa.calibre`（debug 变体带 `.debug` 后缀，可与官方 Legado 共存）
- 系统要求：Android 8.0+（minSdk 26），targetSdk 37
- 最新发布：GitHub Releases 中的 **酷阅 KUreader Beta**（`kureader-beta-*`，含 arm64 / universal APK）

---

## 核心定位

| 维度 | 约定 |
|---|---|
| **不写回** | 云书库不改动云端 `metadata.db` 与格式文件，只做浏览、下载到本地书架 |
| **单向** | 数据流只有「云端 → 本地 → 书架」：选目录、选格式、下载、导入、打开阅读 |
| **一本书多格式** | 同一本书可列出 EPUB / MOBI / AZW3 / PDF / TXT 等格式，按需单选；格式选择只记本机，缓存按格式落地 |
| **阅读数据留在本地** | 阅读进度、标注、笔记留在 Legado 本地，不回写 Calibre |
| **书库为主线** | 底部「发现」升级为「书库」：内置「发现」子书库 + 用户添加的 Calibre 书库；书库同时是全局搜索的内置书源 |

---

## 功能概览

### 书库 Tab
- 底部导航：`首页 / 书架 / 书库 / RSS / 我的`；原发现页保留为内置子书库「发现」
- 顶栏标题随当前子书库切换（发现 / 各来源显示名），点击标题弹出切换书库弹层；选择持久化，来源被删除后回到「发现」
- 3 列网格 / 列表视图切换、排序（默认加入时间倒序：书名 / 作者 / 系列 / 评分 / 文件大小）、搜索与作者 / 系列 / 标签 / 格式筛选
- **下拉刷新** + **触底自动加载**（`PAGE_SIZE=80`）
- **快照先行**：`metadata.db` 快照落盘在 `cacheDir/.../calibre/metadata.db`（含 `metadata.hash`），重启后不触网即出首屏，后台刷新；内容未变不重查列表
- **封面**：`cover.jpg`（文件型书库）/ OPDS 封面链接；内存 LRU 200 + 磁盘缓存，远端拉取并发限流 5，无封面回退书名首字

### 添加书库
入口：书库 Tab 顶栏 `▾` → 切换书库弹层 → `＋ 添加 Calibre 书库`

- 已支持：**OneDrive**（设备码登录，`full-access` 可浏览整个 OneDrive 选目录）、**WebDAV / Nextcloud**、**Calibre Content Server**、**OPDS**；表单 → 测试 / 连接 → 目录浏览 → 探测 `metadata.db` 才可连接
- 置灰待接入：Google Drive、Dropbox、Box、FTP / SMB、SFTP、无线设备、Audiobookshelf

### 全局搜索接入
- 内置书源「书库」（`calibre://library`），启动时自动播种；不可单独禁用其行为，出现在搜索书源范围中
- 默认**并行搜索所有已添加书库**，结果标 `书库 · 来源名`；优先使用本地快照，没有快照才刷新
- 搜索结果里的书库条目点击直达详情（`MainRouteCalibreBook`），「加入书架」也跳详情页走下载流程

### 统一书籍详情页
书架书籍、书源书籍、书库书籍**共用一套详情布局**：

- 封面 + 标题 / 作者 / 来源，快捷动作：**已在书架 / 阅读记录 / 换源 / 格式**
- 阅读记录卡（进度条、章节、继续阅读）；元数据卡；标签（书库书籍可点标签筛回书库）；可展开简介
- **换源只走 legado 书源**：书架 / 书源书籍用原生换源弹层；书库书籍按书名实时流式搜索已启用书源候选，点击进入对应书源详情
- 书库书籍按格式记录书架映射 `(来源 id, 书 id, 格式) → bookUrl`，支持加入书架 / 继续阅读 / 移除本地记录；每格式独立一条书架记录
- 顶栏右上沿用 Legado 原有动作（编辑 / 分享 / 更多）

### 应用图标
- 两套手绘图标：**苹果女孩 Read Book（默认）**、**动物书筒**
- 自适应图标前景（432px，66dp 安全区）+ 单色主题图标 + 5 档密度传统 WebP
- 设置 → 外观 → 切换图标只保留这两项；旧版本图标值（`launcher1..6` 等）启动时自动归到第一项

### 保留的 Legado 能力
- 多格式阅读（TXT / EPUB / 漫画等）、排版、净化替换、翻页模式、书签批注、阅读记录、分组
- 书源、RSS、TTS、有声书、AI 模块（沿用上游）
- 主题风格精简为 Material Design（Android 14+ 可用时保留 COUI）

---

## 尚未完成 / 已知限制

- 本地书籍详情「格式」只展示当前文件格式；标签只展示不可点（书库书籍标签可点筛选）
- 搜索结果中书库条目封面为占位，进详情后才加载
- 只做逐本按需下载，未做整库 / 按系列批量下载与离线包
- 同步内核（`data/source/calibre/sync/`：三方基线、冲突、回收站）已移植并有单测，未接入 UI
- 字体 / 图标 / 截图不搬运第三方素材；Google Drive 等其余来源未实现；CaliWeb 账号体系不提供

---

## 从源码构建

```shell
git submodule update --init modules/miuix modules/coui modules/mochi
python scripts/prepare-ui-forks.py                        # 构建 UI fork 到本地 Maven
./gradlew :app:assembleAppCoreDebug \
  -PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access \
  -Pkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs="-Xmx5500m -Xms1g -XX:MaxMetaspaceSize=1024m"
```

- 环境：JDK 21、Python 3.11+、Android SDK（platforms `android-36` / `android-37.0` / `android-37.2`，build-tools `37.0.0`，`local.properties` 配 `sdk.dir` 或 `ANDROID_HOME`）
- ⚠️ Compose 编译吃内存：`-Xmx3500m` 会 OOM，请用 `5500m`
- `CALIBRE_ONEDRIVE_ACCESS_MODE`：`full-access`（推荐）或 `app-folder`
- `CALIBRE_ONEDRIVE_CLIENT_ID` / `CALIBRE_ONEDRIVE_ACCOUNT_TYPE`：可选自定义 Entra 应用（工作 / 学校账号必须填写）
- 产物：`app/build/outputs/apk/appCore/debug/`（`arm64-v8a`、`armeabi-v7a`、`universal`）
- 打包发布需重新签名（v1+v2+v3）：
  `apksigner sign --ks ~/.android/debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --min-sdk-version 21 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --out <out.apk> <aligned.apk>`

JVM 验证工程（不依赖 Android SDK）：

```shell
cd tools/jvm-verify && gradle test
```

当前 **79 个用例**全过（元数据内核、来源管理、OneDrive / WebDAV / OPDS、快照恢复、书库下载器、同步内核等）。

> KSP 增量缓存损坏（`JsonDecodingException`）时删除 `app/build/kspCaches` 与 `app/build/generated/ksp` 重跑。

---

## 目录速览

| 路径 | 说明 |
|---|---|
| `feature/library/` | 书库 Tab 容器、子书库切换、添加书库整页流程（`AddLibraryScreen` / `LibraryAddViewModel`） |
| `feature/calibre/` | 书库网格 / 列表、筛选排序、统一详情页、封面加载器、`CalibreViewModel` / `CalibreScreen` |
| `ui/book/info/UnifiedBookInfoScreen.kt` | 书架 / 书源书籍的统一详情页（复用 `BookInfoViewModel`） |
| `data/source/calibre/` | `metadata.db` 读取内核、OneDrive / WebDAV / OPDS 适配器、下载器、`CalibreSearchSource`、同步内核 `sync/` |
| `data/repository/` | `CalibreSourceManager`、`CalibreLibraryRepository`、`CalibreShelfRepository`、`CalibreBookSearchProviderImpl` |
| `di/calibreModule.kt` | 书库相关 Koin 绑定 |
| `docs/dev/calibre-md3/` | 项目书、全来源方案、同步引擎设计 |
| `PATCHES.md` / `HANDOFF.md` | 上游改动登记 / 进度与交接 |
| `tools/jvm-verify/` | 纯 JVM 单测工程 |

---

## 扩展钩子（下一步可直接接）

| 想做什么 | 现有入口 / 文件 | 接法 |
|---|---|---|
| **新增云盘来源**（Google Drive / Dropbox / S3 …） | `domain/gateway/BlobStore.kt`、`CalibreSourceRuntimeFactory.create()`、`LibrarySourceType`、`AddLibraryScreen` | 实现 `BlobStore`（`list` / `open` / `putBytes`），在工厂 `when` 里加分支，`LibrarySourceType` 加枚举并放开添加面板对应项 |
| **整库 / 按系列批量下载** | `CalibreBookLauncher.prepare(book, format)`、`CalibreShelfRepository.saveLink` | 复用下载 + 导入链路串行队列，进度挂到 `CalibreUiState.loadingBookId` 或现有 Jobs 通知 |
| **单书离线同步 / 后台拉取** | `data/source/calibre/sync/`（`SyncPlanner` / `SqlSyncStateStore` / `SqlSyncDb` 已有 21 例单测） | UI 只用 PULL 分支；在 `CalibreViewModel` 补执行器入口，基线存独立 SQLite |
| **搜索边搜边显（书库）** | `domain/gateway/CalibreBookSearchProvider.kt`、`SearchBooksUseCase` | 把返回类型改为 `Flow<SearchBook>`（或回调），每库查完即推一条 |
| **FTS5 / 离线搜索索引** | `CalibreMetadataReader`、`CalibreBookSearchProviderImpl` | 优先查 `metadata.db` 内置 FTS 表；本地索引可在 `CalibreLibraryRepository` 刷新后写入 Room |
| **快照 / 筛选状态持久化** | `LibrarySelectionStore` 模式、`CalibreUiState` | 仿照 `DataStoreLibrarySelectionStore` 按 `sourceId` 存排序 / 视图 / 筛选与滚动位置 |
| **详情页扩展区块**（自定义列 / 同作者 / 同系列） | `CalibreBookUiItem`、`CalibreBookDetail.kt`、`UnifiedBookInfoScreen.kt` | 在 `CalibreMetadataReader` 查对应表，扩 UI 字段后在详情页加 section |
| **换源增加来源** | `CalibreViewModel.findSource`（已过滤 `calibre://`）、`BookInfoIntent.ChangeSourceClick` | 书库书继续只搜 legado 书源；若要多书库匹配，复用 `CalibreSourceManager.withRuntime` |
| **换应用图标 / 主题图标** | `res/drawable-xxxhdpi/ic_launcher_foreground*.png`、`res/mipmap-anydpi-v26/*.xml`、`LauncherIcons.list` | 替换对应前景 PNG 与背景色即可；新增选项只需加别名 + 列表项 |
| **发布新版** | GitHub Release `kureader-beta-*`；资产名 `KUreader-appCore-{arm64,universal}-debug-signed.apk` | 打 tag 后上传两个已签名 APK，正文注明本版功能与已知限制 |

---

## 参考与致谢

- 上游：[HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)（基于 [gedoor/legado](https://github.com/gedoor/legado)）
- 同步内核算法参考：[qishangjh/Calibre-Cloud-Format-Sync](https://github.com/qishangjh/Calibre-Cloud-Format-Sync)
- 交互流程参考 CaliMob（仅静态分析对齐交互，未使用其代码、字体、图标或截图素材）
- GPL-3.0 许可，详见 [LICENSE](LICENSE)
