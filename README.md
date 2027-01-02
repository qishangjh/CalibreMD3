# 酷阅 KUreader

<p align="center">
  <strong>把 Calibre 书库带到 Android：浏览、检索、按需下载，然后用熟悉的阅读器打开。</strong>
</p>

<p align="center">
  <a href="https://github.com/qishangjh/CalibreMD3/releases"><img src="https://img.shields.io/github/v/release/qishangjh/CalibreMD3?include_prereleases&label=最新版本" alt="Latest release"></a>
  <a href="https://github.com/qishangjh/CalibreMD3/releases"><img src="https://img.shields.io/github/downloads/qishangjh/CalibreMD3/total" alt="Downloads"></a>
  <a href="https://github.com/qishangjh/CalibreMD3/blob/main/LICENSE"><img src="https://img.shields.io/github/license/qishangjh/CalibreMD3" alt="License"></a>
  <img src="https://img.shields.io/badge/平台-Android%208.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/状态-1.1.1228-green" alt="1.1.1228">
</p>

<p align="center">
  <a href="https://github.com/qishangjh/CalibreMD3/releases/latest">下载最新版</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#功能一览">功能一览</a> ·
  <a href="#常见问题">常见问题</a> ·
  <a href="#路线图">路线图</a> ·
  <a href="README_EN.md">English</a>
</p>

---

## 项目介绍

**酷阅（KUreader）** 是一个面向个人数字图书馆的 Android 阅读客户端。它基于 [Legado with MD3](https://github.com/HapeLee/legado-with-MD3) 开发，在保留上游阅读能力的基础上，重点加入了 **Calibre 书库接入**。

如果你使用 Calibre 管理电子书，书籍通常分散在电脑、NAS 或云盘中。酷阅希望把这套书库直接带到手机和平板上：你可以在移动设备上查看 Calibre 的书名、作者、系列、标签、简介、封面和格式，找到想读的书后再下载对应文件，并交给应用内阅读器继续阅读。

它不是 Calibre 的移动端管理后台，也不是把整个书库复制进手机的同步工具。当前设计坚持 **云端书库只读、本地按需获取、阅读数据由客户端管理**：

- **只读访问**：浏览书库不会修改远端的 metadata.db 或原始书籍文件。
- **按需下载**：先浏览元数据，选中书籍和格式后再下载，不必把整库搬到手机。
- **多格式选择**：同一本书存在多个格式时，可以按需选择，并分别记录本地书架关系。
- **本地阅读**：下载后沿用 Legado 的本地书籍与阅读流程；阅读进度、书签等数据保存在客户端，不回写 Calibre。
- **多来源入口**：将不同的 Calibre 书库来源集中在「书库」页面中管理。

> **项目状态：1.1.1228 正式版。** 核心书库浏览、来源连接、按格式下载和阅读闭环已稳定可用；仍有未完成能力，请查看[已知限制](#当前状态与已知限制)和 [GitHub Releases](https://github.com/qishangjh/CalibreMD3/releases) 中每个版本的说明。

## 功能一览

### 1. Calibre 书库

| 功能 | 说明 |
|---|---|
| 多来源书库入口 | 在「书库」Tab 中切换内置发现页和已添加的 Calibre 来源 |
| 书目浏览 | 展示封面、书名、作者、系列、评分、格式、文件大小等可用元数据 |
| 网格 / 列表 | 支持网格与列表视图切换 |
| 搜索与筛选 | 支持书名搜索，以及作者、系列、标签、格式等筛选 |
| 排序 | 支持按书名、作者、系列、评分、文件大小等字段排序 |
| 分页加载 | 下拉刷新、触底自动加载，减少一次性读取大量书目的开销 |
| 快照缓存 | 本地保存书库元数据快照；再次启动时优先展示已有数据，再进行后台刷新 |
| 封面缓存 | 封面按需加载，配合内存与磁盘缓存及并发限制 |

### 2. 书库来源

当前已接入：

| 来源 | 状态 | 说明 |
|---|---|---|
| OneDrive | **已支持** | 设备码登录；根据构建时配置的访问模式浏览 OneDrive 并选择书库目录 |
| WebDAV / Nextcloud | **已支持** | 通过 WebDAV 地址和账号信息连接 |
| Calibre Content Server | **已支持** | 连接 Calibre 内容服务器浏览和获取书籍 |
| OPDS | **已支持** | 通过 OPDS 目录读取书目与下载链接 |
| Google Drive / Dropbox / Box | 规划中 | 当前添加入口尚未实现 |
| FTP / SFTP / SMB | 规划中 | 当前尚未实现 |
| Calibre 无线设备连接 | 远期评估 | 需要进一步验证桌面端协议与移动端接收流程 |

### 3. 下载与阅读

- **一本书多个格式**：同一本书可以存在 EPUB、MOBI、AZW3、PDF、TXT 等多个文件；详情页可选择实际存在的格式。
- **按需下载**：只在用户选择书籍和格式后获取正文文件。
- **加入书架**：下载后走本地书籍导入流程，进入常规书架和阅读页面。
- **格式独立记录**：不同格式分别建立本地书架映射，避免格式切换时混淆记录。
- **继续阅读**：详情页可查看已有阅读记录并继续阅读。
- **本地数据优先**：阅读进度和客户端标注不写入 Calibre 数据库，避免移动端与桌面端书库发生写冲突。

### 4. 统一书籍详情

书架、书源和 Calibre 书库书籍使用统一的详情页体验。根据书籍来源显示封面、标题、作者、简介、元数据和可用操作，例如：

- 查看是否已加入书架；
- 查看阅读记录并继续阅读；
- 查看书籍可用格式；
- 对书源书籍执行换源；
- 查看书库书籍的标签，并按标签筛选书目。

### 5. Legado 阅读能力

酷阅以 Legado with MD3 为阅读器底座，保留并整合上游已有能力。具体能力以当前构建变体和实际版本为准，主要包括：

- 本地文本与电子书阅读（如 TXT、EPUB、MOBI、PDF 等上游支持的格式）；
- 网络书源、内容发现与 RSS；
- TTS 朗读及相关音频能力；
- 漫画阅读；
- 阅读主题、字体、字号、间距、翻页方式等个性化设置；
- 阅读记录、书架分组、内容净化与替换等上游功能。

酷阅的主要新增方向是 Calibre 书库体验，而不是重新实现一套阅读器。

## 快速开始

### 1. 下载与安装

前往 [Releases](https://github.com/qishangjh/CalibreMD3/releases) 下载最新正式版：

| 安装包 | 适用场景 |
|---|---|
| kureader-1.1.1228-core-arm64-v8a.apk | 推荐：绝大多数现代 Android 手机和平板（64 位精简，约 22 MB） |
| kureader-1.1.1228-core-universal.apk | 通用架构，含 64/32 位，不确定设备 ABI 时使用（约 28 MB） |
| kureader-1.1.1228-comic-arm64-v8a.apk | 漫画增强版 64 位，内置本地 OCR / 擦字 / 气泡检测（约 70 MB） |

安装包为 **正式签名构建**（Release 变体 + R8，签名证书 SHA-256 前缀 `3fe61ddc`），不是 Google Play 正式发行包。core 为基础包，不含本地推理运行时；云端 OCR、AI 识图/翻译可用。core 与 comic 共用包名 `io.github.qishangjh.kureader`，**两者互斥覆盖安装，只能保留一个变体**；从其中一个切换到另一个会覆盖原应用，同包名下的书架与阅读数据可沿用。**从早期 debug 签名 Beta 升级的用户**：旧 Beta 包名为 `io.legato.kazusa.calibre.debug`，与新版 `io.github.qishangjh.kureader` 不同，两者可以并存安装、不强制卸载；但旧版里的书架、阅读进度与设置不会自动带过去，可在旧版「设置 → 备份」导出后在新版恢复，或重新添加书库来源。

- 最低系统：Android 8.0（API 26）。
- 应用包名：io.github.qishangjh.kureader（Debug 构建为 io.github.qishangjh.kureader.debug，可与旧 Beta 包并存）。
- 推荐优先选择 ARM64 安装包。

### 2. 添加 Calibre 书库

安装并打开酷阅后：

1. 进入底部导航栏的 **「书库」**。
2. 点击页面顶部的书库名称或下拉箭头，打开书库切换面板。
3. 选择 **「添加 Calibre 书库」**。
4. 选择来源类型：OneDrive、WebDAV / Nextcloud、Calibre Content Server 或 OPDS。
5. 按提示完成登录或填写服务器地址、账号等连接信息。
6. 点击测试 / 连接；文件型来源继续浏览目录，选择包含 Calibre metadata.db 的书库目录。
7. 连接成功后返回书库页面，等待书目加载。

**连接信息提示**

- **OneDrive**：按照设备上显示的设备码提示完成 Microsoft 登录。可访问范围取决于当前 APK 的 OneDrive 权限模式；如果看不到目标目录，先确认构建使用的访问模式和账号权限。
- **WebDAV / Nextcloud**：填写服务商提供的 WebDAV 根地址、用户名和密码，并选择实际存放 Calibre 书库的目录。不要把普通网页分享链接当作 WebDAV 地址。
- **Calibre Content Server**：先在运行 Calibre 的电脑或服务器上开启 Content Server，确保手机能够访问服务器地址和端口；如果启用了认证，也需要填写对应凭据。
- **OPDS**：填写服务端提供的 OPDS 根地址及必要的认证信息。不同服务端的 OPDS 实现可能存在差异。

### 3. 找书并开始阅读

1. 在书库页面搜索书名，或按作者、系列、标签、格式筛选。
2. 点击目标书籍进入详情页。
3. 如果存在多种格式，打开「格式」选择希望下载的版本。
4. 选择加入书架 / 下载，等待文件获取和本地导入完成。
5. 返回书架或在详情页选择继续阅读，即可打开书籍。

> 首次连接或刷新书库需要网络。已经下载并成功导入本地的书籍可以按本地阅读流程离线打开；未下载的云端书籍仍需要访问对应来源。

## 数据与隐私设计

酷阅目前采用明确的读写边界：

| 数据 | 当前处理方式 |
|---|---|
| Calibre metadata.db | 下载或读取到应用私有缓存，用于解析书目；不向远端写回 |
| 云端书籍正文 | 用户选择后按需下载 |
| 云端封面 | 按需获取并缓存 |
| 阅读进度 / 阅读记录 | 保存在客户端本地；不写回 Calibre |
| 书签 / 客户端阅读数据 | 由阅读器自身管理，不修改 Calibre 元数据 |
| 来源认证信息 | 由应用的来源连接流程管理；请勿在公开 Issue 或日志中粘贴令牌、密码 |

**重要：**「书库只读」指酷阅不会修改远端 Calibre 数据库和原始书籍文件，不代表网络传输天然安全。请为 WebDAV、Content Server 等服务配置合适的访问控制；在公网环境中优先使用 HTTPS、强密码和可信网络。

## 当前状态与已知限制

目前已完成的主线是：**连接来源 → 读取书目 → 浏览 / 搜索 → 选择格式 → 下载 → 导入书架 → 阅读**。

已知限制：

- 本地书籍详情页的「格式」目前只展示当前文件格式；本地书籍标签的交互能力与书库书籍不完全一致。
- 全局搜索中的书库结果封面可能先显示占位图，进入详情页后再加载封面。
- 当前以逐本按需下载为主，尚未提供整库、按系列批量下载和完整离线包管理。
- 同步内核的规划器与状态存储已有实现和 JVM 测试，但**完整同步执行器及其 UI 尚未接入日常使用流程**；不要将其理解为已经可用的双向同步功能。
- Google Drive、Dropbox、Box、FTP、SFTP、SMB 和 Wi-Fi 无线推书尚未实现。
- 阅读进度、书签等客户端数据不会自动同步回 Calibre；跨设备阅读数据同步需依赖单独的客户端同步能力，不能等同于 Calibre 书库同步。
- 复杂 EPUB 的显示效果取决于当前阅读器对具体 EPUB 内容和样式的支持；建议对重要书籍保留原文件并进行实际验证。

使用中仍可能遇到连接、格式解析、缓存或导入问题。反馈问题时请附上应用版本、Android 版本、来源类型、复现步骤和脱敏日志；不要提交账号密码、OAuth Token、私有书库地址或个人书籍文件。

## 待优化事项（下次一起处理）

以下是代码走查中已确认、但**本轮未修改**的缺陷与改进点，统一记在这里，下一轮一起处理。行号以当前版本为准，动手时请以实际源码复核。路径均相对于 `app/src/main/java/io/legado/app/`。

### 1. 主题管理里的「翻页动画」开关是死开关

- **问题**：主题管理里的「翻页动画」开关只写配置，阅读器渲染翻页时完全不读这个字段，拨动后没有任何效果。
- **位置**：`ui/config/themeManage/EditThemeSheet.kt`（约 214-218 行）写入主题包字段 `ThemeExportData.swipeAnimation`（应用主题后落到 `AppShellSettings.swipeAnimation`）；除配置读写与持久化链路外，只有 `ui/config/themeConfig/ThemeConfig.kt`（约 45 行）的 getter 和 `domain/model/settings/AppUiConfiguration.kt`（约 34 行，电纸书模式下强制置 `false`）会读写它；`model/ReadBook.kt` 的 `pageAnim()`（约 2040-2048 行）等阅读渲染链路均未消费该字段。
- **优化方案**：二选一，需产品决策。① 在 `ReadBook.pageAnim()` 接入「`swipeAnimation == false` → `PageAnim.noAnim`」；注意老用户主题包与备份里可能已存有 `swipeAnimation=false`，升级后会突然没有翻页动画，建议配合迁移或默认值处理。② 直接从主题管理 UI 移除该开关，避免误导。

### 2. 电纸书主题下「翻页动画」的显示值与写入值不是同一个字段

- **问题**：下拉框读的字段和电纸书模式下实际生效、实际写入的字段不一致，导致选中项与真实生效的动画对不上。
- **位置**：`help/config/ReadBookConfig.kt` 约 1105 行 `getPageAnim()` 读 `styleConfig.pageAnim`；而 `curPageAnim()`（约 1093 行）在 `isEInkMode` 时读 `pageAnimEInk`，`withCurPageAnim`（约 1090-1091 行）在电纸书下也写 `pageAnimEInk`。
- **优化方案**：把 `getPageAnim()` 改为返回 `curPageAnim()`（`styleConfig.pageAnim` 目前只被 `ui/book/read/sheet/GlobalThemePage.kt` 第 100 行用作展示，改动风险低），并补一条单元测试覆盖电纸书主题下的读写一致。

### 3. 「本书翻页动画」弹窗的「默认」选项永远高亮不了

- **问题**：弹窗把「已解析的生效值」当作当前选中值，导致 `-1`（默认 / 跟随全局）这个选项永远无法被选中显示。
- **位置**：`ui/book/read/sheet/PageAnimConfigSheet.kt` 第 40 行、`ui/book/read/sheet/ReaderMoreActionsSheet.kt` 第 319 行，均以 `getPageAnim()`（`data/entities/Book.kt` 约 286-292 行已把 `null` 和 `< 0` 解析成全局生效值）作为 `selectedValue`。
- **优化方案**：改为读取原始值 `book?.config?.pageAnim ?: -1`（`ReadConfig.pageAnim` 为可空字段，见 `Book.kt` 约 489 行），并核对选择「默认」后的写回逻辑。

### 4. 导出 TXT / EPUB 没有进度条

- **问题**：导出通知卡片只有一行文本，没有进度条；正文导出过程中也看不到章节级进度，用户只能干等。
- **位置**：`service/ExportBookService.kt` 的 `upExportNotification()`（约 190-213 行）只调用 `setContentText(notificationContentText)`，未调用 `setProgress()`；文本导出时 `exportMsg` 仅在开始与结束更新（约 154、283 行），章节进度虽已写入 `exportProgress`（约 416、726 行）但未反映到通知上；目前只有漫画导出有 `feature_manga_export_progress` 这类进度文案。
- **优化方案**：通知栏增加 `setProgress(total, completed, false)`；`exportTxt` / `exportEpub` 的章节回调同步更新 `exportProgress` 与 `exportMsg`（如「已导出 X/Y 章」），与 `service/CacheBookService.kt`（约 595 行 `setProgress(total, progress, false)`）的进度展示方式保持一致。

## 路线图

以下是后续可评估的方向，不代表已经承诺的发布日期。优先级会根据实际使用反馈、实现成本和稳定性调整。

### P0：把现有核心流程做稳

- [ ] 完善连接失败、鉴权过期、网络超时、限流和目录不存在等错误提示。
- [ ] 加强大书库分页、快照恢复、封面缓存和刷新失败回滚。
- [ ] 完善下载任务状态：进度、取消、重试、失败恢复和缓存清理。
- [ ] 扩充真实 Calibre 数据库与多格式书籍的兼容性测试。
- [ ] 补齐书库页面、书籍详情和阅读导入流程的自动化回归测试。

### P1：下载与书库管理

- [ ] 整库、按系列或按筛选条件批量下载。
- [ ] 后台下载队列、断点续传和下载任务中心。
- [ ] 更丰富的 Calibre 自定义列、出版社、语言、评分等元数据展示与筛选。
- [ ] 离线书库索引与更快的全文 / 元数据检索（评估 FTS5）。
- [ ] 记住每个书库独立的视图、排序、筛选和浏览位置。

### P2：同步与跨设备体验

- [ ] 将现有同步内核接入实际 UI 和任务执行流程。
- [ ] 明确并实现安全的同步方向、冲突处理、删除保护与回收站。
- [ ] 完善本地镜像与远端文件的增量检测，避免不必要的重复下载。
- [ ] 评估阅读进度、书签和个人标注的独立备份 / 跨设备同步方案。
- [ ] 坚持 Calibre 元数据只读；任何可能写入远端书库的操作都必须有明确授权和保护机制。

### P3：扩展来源与阅读体验

- [ ] 评估 Google Drive、Dropbox、Box 等云盘适配器。
- [ ] 评估 FTP、SFTP、SMB 等网络文件协议。
- [ ] 评估 Calibre 无线设备连接与局域网推书。
- [ ] 优化平板横屏、双页阅读和大屏布局。
- [ ] 持续改进 EPUB 样式兼容、字体、图片、脚注和复杂排版。
- [ ] 完善无障碍、键盘 / 手柄操作及更多阅读交互。

## 从源码构建

### 环境要求

- JDK 21
- Python 3.11+
- Android SDK：项目当前构建配置需要 Android 36 / 37 系列平台及对应 Build Tools；以 Gradle 的 SDK 元数据检查结果为准
- 已配置 ANDROID_HOME 或在 local.properties 中设置 sdk.dir

### 获取源码与准备依赖

~~~bash
git clone https://github.com/qishangjh/CalibreMD3.git
cd CalibreMD3

git submodule update --init modules/miuix modules/coui modules/mochi
python scripts/prepare-ui-forks.py
~~~

### 构建 Debug APK

基础阅读版本（不包含漫画本地推理运行时）：

~~~bash
./gradlew :app:assembleAppCoreDebug \
  -PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access \
  -Pkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs="-Xmx5500m -Xms1g -XX:MaxMetaspaceSize=1024m"
~~~

Windows PowerShell 可使用 gradlew.bat，并将相同参数传入：

~~~powershell
.\gradlew.bat :app:assembleAppCoreDebug -PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access -Pkotlin.compiler.execution.strategy=in-process
~~~

可选构建变体：

| 变体 | 用途 |
|---|---|
| appCoreDebug | 基础版本，适合日常安装和调试 |
| appComicDebug | 漫画增强版本，包含本地漫画翻译相关运行时，APK 体积更大 |

常用构建参数：

| 参数 | 说明 |
|---|---|
| CALIBRE_ONEDRIVE_ACCESS_MODE | full-access 或 app-folder；决定 OneDrive 可访问范围 |
| CALIBRE_ONEDRIVE_CLIENT_ID | 可选，自定义 Microsoft Entra 应用 Client ID |
| CALIBRE_ONEDRIVE_ACCOUNT_TYPE | 可选，账号类型配置 |
| CALIBRE_ONEDRIVE_TENANT_ID | 可选，租户 ID |

构建产物位于：

~~~text
app/build/outputs/apk/appCore/debug/
~~~

默认 ABI 分包会生成 ARM64、ARMv7 和 Universal 等产物；正式发布的产物清单以 Releases 页面为准。

> Compose / Kotlin 编译可能需要较多内存。若构建过程中出现 OOM，可适当提高 Gradle JVM heap；仓库当前建议使用约 5.5 GB heap。不要在内存不足的机器上盲目增加并行 worker。

### 运行 JVM 验证

纯 JVM 验证工程不依赖 Android SDK：

~~~bash
cd tools/jvm-verify
gradle test
~~~

该工程用于验证可脱离 Android 平台运行的书库元数据、来源、缓存、下载和同步内核逻辑。测试数量会随代码变化，请以当前分支实际测试结果为准。

## 项目结构

| 路径 | 职责 |
|---|---|
| feature/library/ | 书库 Tab、书库来源切换与添加流程 |
| feature/calibre/ | 书目网格 / 列表、筛选排序、详情、封面加载 |
| data/source/calibre/ | Calibre 元数据读取、来源适配器、下载器、搜索和同步内核 |
| data/repository/ | 书库来源管理、书库查询、书架映射和搜索编排 |
| domain/gateway/ | 书库数据访问抽象 |
| di/calibreModule.kt | Calibre 相关依赖注入 |
| tools/jvm-verify/ | 纯 JVM 测试工程 |
| docs/dev/calibre-md3/ | 项目设计、来源适配方案和同步引擎设计 |
| PATCHES.md | 相对上游的改动登记 |
| HANDOFF.md | 当前开发进度与交接记录 |

## 常见问题

### 找不到 OneDrive 中的书库目录？

检查当前 APK 使用的 OneDrive 访问模式、登录账号以及目标目录是否对该账号可见。若使用 app-folder 模式，应用通常只能访问其应用专属目录；需要浏览已有普通目录时，应使用具备相应权限的构建配置。

### WebDAV 可以登录，但书库列表为空？

确认填写的是 WebDAV 服务地址，而不是网盘网页地址或分享页面；再确认所选目录下存在 Calibre 书库的 metadata.db。如果服务端启用了特殊路径前缀或反向代理，也要确认 PROPFIND / GET 请求能够正常通过。

### Calibre Content Server 在电脑上能打开，手机却连不上？

先确认手机和服务器处于可互通的网络环境。局域网地址通常不能直接从蜂窝网络或其他异地网络访问；异地访问需要正确配置安全的公网入口或 VPN。还要检查服务器监听地址、防火墙、端口和认证配置。

### 为什么连接书库不等于把所有书下载到手机？

酷阅采用元数据优先、正文按需下载的方式。连接后可以浏览书目，但只有用户选择并下载的书籍才会进入本地书架。这样能减少流量、存储占用，也避免整库同步造成的冲突。

### 阅读进度会同步回 Calibre 吗？

不会。当前设计将 Calibre 作为只读书库来源，阅读进度和客户端数据留在酷阅 / Legado 本地。后续如需跨设备同步，会作为独立能力设计，不通过修改 Calibre 的 metadata.db 实现。

### 遇到问题应该提交什么？

请在 [Issues](https://github.com/qishangjh/CalibreMD3/issues) 提交问题，并尽量包含：

- 酷阅版本号与安装包变体；
- Android 版本和设备型号；
- 书库来源类型（不要公开私有地址）；
- 复现步骤、预期结果和实际结果；
- 脱敏后的错误日志或截图。

请勿上传密码、OAuth Token、Cookie、私人书籍文件或包含个人信息的完整网络请求。

## 参与改进

欢迎通过以下方式参与：

- **Bug 反馈 / 功能建议**：[GitHub Issues](https://github.com/qishangjh/CalibreMD3/issues)
- **代码贡献**：Fork 仓库后提交 Pull Request；涉及较大改动时，建议先开 Issue 讨论方案。
- **上游项目**：[Legado with MD3](https://github.com/HapeLee/legado-with-MD3) · [Legado](https://github.com/gedoor/legado)

提交代码前，请尽量运行相关 JVM 测试，并检查 git diff --check。涉及来源协议、认证或同步逻辑的改动，应补充失败场景和边界条件测试。

## 技术路线与扩展钩子

项目将书目元数据与书籍文件访问分开抽象，便于后续增加不同来源，而不让每个来源都重复实现列表、下载和缓存逻辑。

| 扩展方向 | 现有入口 | 后续工作 |
|---|---|---|
| 新增云盘 / 文件来源 | BlobStore、CalibreSourceRuntimeFactory、LibrarySourceType | 实现目录枚举、文件读取、可选 Range 和能力声明 |
| 新增书目协议 | MetadataProvider、OPDS / Content Server 适配器 | 统一分页、筛选、元数据字段和下载链接模型 |
| 批量下载 | CalibreBookLauncher、CalibreShelfRepository | 任务队列、并发控制、进度通知、取消和重试 |
| 离线搜索 | CalibreMetadataReader、CalibreBookSearchProviderImpl | 评估 FTS5 与本地索引更新策略 |
| 同步中心 | data/source/calibre/sync/ | 完成执行器、冲突处理、回收站和 UI 接入 |
| 详情页增强 | CalibreBookUiItem、CalibreBookDetail.kt | 扩展自定义列、同作者 / 同系列和更多元数据区块 |
| 阅读体验 | Legado 阅读器模块 | 强化平板布局、EPUB 样式兼容和阅读回归测试 |

更详细的内部设计见：

- [项目设计文档](docs/dev/calibre-md3/项目书.md)
- [全来源接入方案](docs/dev/calibre-md3/全来源方案.md)
- [同步引擎设计](docs/dev/calibre-md3/sync-engine-design.md)
- [上游改动登记](PATCHES.md)

## 参考与致谢

酷阅建立在优秀的开源项目之上，感谢相关项目及贡献者：

- [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)：主要阅读器与 UI 基础。
- [gedoor/legado](https://github.com/gedoor/legado)：原始 Legado 项目。
- [qishangjh/Calibre-Cloud-Format-Sync](https://github.com/qishangjh/Calibre-Cloud-Format-Sync)：同步内核算法参考。
- CaliMob：书库交互流程参考；本项目未使用其代码、字体、图标或截图素材。

## 许可证

本项目采用 **GPL-3.0**，详见 [LICENSE](LICENSE)。项目基于上游开源代码修改，使用、分发和再发布时请遵守 GPL-3.0 及相关第三方依赖的许可证要求。
