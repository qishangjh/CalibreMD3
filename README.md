# 酷阅 · KUreader

**把云盘里的 Calibre 书库接进手机：浏览书目、按需下载、加入书架、直接阅读。**

酷阅（KUreader）是基于 [legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) 改造的 Android 阅读客户端。它保留 Legado 的阅读器、TTS、漫画、有声书、书源、RSS、AI 等全部能力，同时以「书库」为主线，重做了一套 **Calibre 云书库接入** 流程：直接在手机上浏览云盘里的 Calibre 书库，选格式下载并加入书架，**`metadata.db` 永不写回**；书库同时作为内置书源接入全局搜索。

- 应用名：酷阅（英文 locale 下为 KUreader）
- 包名：`io.legato.kazusa.calibre`（debug 变体附带 `.debug` 后缀，可与官方 Legado 共存）
- 系统要求：Android 8.0+（minSdk 26），targetSdk 37

---

## 核心定位

| 维度 | 约定 |
|---|---|
| **不写回** | 云书库不改动云端 `metadata.db` 与格式文件，只做浏览、下载到本地书架 |
| **单向** | 数据流只有「云端 → 本地 → 书架」：选目录、选格式、下载、导入、打开阅读 |
| **一本书多格式** | 同一本书可列出 EPUB / MOBI / AZW3 / PDF / TXT 等多种格式，按需单选；格式选择只记在本机，缓存按格式分别落地 |
| **不写回** | 阅读进度、标注、笔记留在 Legado 本地，不回写 Calibre |
| **书库为主线** | 底部「发现」Tab 升级为「书库」：内置「发现」子书库 + 用户添加的 Calibre 书库，顶栏标题随所选子书库切换，点击 `▾` 切换或添加书库 |

---

## 已实现功能（2026-12-26）

### 书库 Tab 与子书库

- 底部导航：`首页 / 书架 / 书库 / RSS / 我的`；原发现页完整保留为书库 Tab 的内置子书库「发现」
- 顶栏标题跟随当前子书库变化（`发现`、各 Calibre 来源名），点击标题弹出切换书库弹层
- 子书库选择会持久化；来源被删除后自动回到「发现」
- 切换弹层里可删除书库（只删本地配置与缓存，不动云端）

### 添加书库（对齐 CaliMob 的 Add your books 流程）

入口：书库 Tab 顶栏 `▾` → 切换书库弹层 → `＋ 添加 Calibre 书库`

1. **选择添加方式**（整页）
   - 连接 Calibre 书库：OneDrive、WebDAV / Nextcloud、Calibre 服务器、OPDS
   - Google Drive、Dropbox、Box、FTP / SMB、SFTP、无线设备、Audiobookshelf 置灰「即将支持」
2. **OneDrive**：设备码授权（`Files.ReadWrite.All` 全盘访问）→ `连接中…` → `正在列出文件夹…` → `正在寻找书库…`（探测 `metadata.db`）→ 目录里存在 `metadata.db` 才可点「连接」
3. **WebDAV / Nextcloud**：地址 + 账号密码 → `测试` / `连接` → 同样的目录选择与 `metadata.db` 探测
4. **Calibre 服务器**：地址 + 可选账号（自动走 `/opds` 与 `/get`，支持 Basic / Digest）→ `测试` / `连接`
5. **OPDS**：完整 feed 地址 + 可选账号 → `测试` / `连接`
6. 任一步可取消 / 返回；30 秒超时提示「连接太慢，请重试」

### 书库：网格 / 列表与封面

- 3 列网格与列表视图可切换（状态保存在 ViewModel）
- 排序菜单：**默认按加入时间倒序**，可切书名 / 作者 / 系列 / 评分 / 文件大小
- 封面：Calibre 文件夹读 `cover.jpg`，OPDS / Content Server 读 feed 的封面链接；内存 LRU + 磁盘缓存（`cacheDir/calibre-covers/<sourceId>/<bookId>.img`），取不到时退回书名首字占位
- 搜索 + 作者 / 系列 / 标签 / 格式筛选下拉；空态 / 加载中 / 加载更多 / 错误提示；列表底部按 `LocalBottomOverlayPadding` 预留导航栏高度，不再被底部菜单遮挡

### 统一书籍详情页（书架 / 书源 / 书库共用）

- 顶部栏沿用应用统一的 `AppScaffold` + `GlassSmallTopAppBar`；封面大图 + 标题 / 作者 / 星级评分
- 元数据卡：系列（含卷序）、出版社、语言、年份、格式
- 标签为可点击 chip：点标签直接回到书库并按该标签筛选；简介默认折叠 5 行，可展开 / 收起
- 「选择版本」：格式单选（格式 + 大小），底部固定 `下载并加入书架` 主按钮（下载中显示进度）
- 下载后经 Legado 导入链路入书架并直接打开阅读器；重复打开命中缓存

### 保留的 Legado 能力

- 多格式本地阅读（TXT / EPUB / 漫画等）、高度自定义排版、净化替换、多种翻页模式
- 阅读记录、书签批注、分组与智能分类
- 书源、RSS、主题、TTS、有声书、AI 相关模块（沿用上游）
- 主题风格精简为 **Material Design**（Android 14+ 可用时保留 COUI），已移除 Miuix / Mochi / Oxygen 选项并自动回退 Material

### 尚未完成 / 已知限制

- 详情页底部统一显示「下载并加入书架」，暂未区分「已在书架 / 继续阅读」
- 详情页暂不含自定义列 / 标识符 / 「更多作者作品、同系列」等 CaliMob 扩展区块
- 只做逐本按需下载，未做整库批量下载 / 后台同步
- 「即将支持」的来源尚未实现；CaliWeb 账号体系不提供
- 同步内核（三方基线、冲突、回收站）已移植并单测，但按最终产品口径 **单向拉取**，未接入 UI

---

## 从源码构建

首次检出后初始化子模块：

```shell
git submodule update --init modules/miuix modules/coui modules/mochi
```

环境：JDK 21、Python 3.11+、Android SDK（platforms `android-36`、`android-37.0`、`android-37.2`，build-tools `37.0.0`；在 `local.properties` 配 `sdk.dir` 或设置 `ANDROID_HOME`）。先构建 UI fork：

```shell
python scripts/prepare-ui-forks.py
# 或指定路径：python scripts/prepare-ui-forks.py --java-home '<JDK>' --gradle-user-home '<Gradle>'
```

然后构建 APK（注意 OneDrive 访问模式）：

```shell
./gradlew :app:assembleAppCoreDebug -PCALIBRE_ONEDRIVE_ACCESS_MODE=full-access
```

- `CALIBRE_ONEDRIVE_ACCESS_MODE`：`full-access`（推荐，可浏览整个 OneDrive 选择 Calibre 文件夹）或 `app-folder`（仅 App 专用目录）
- `CALIBRE_ONEDRIVE_CLIENT_ID`：可选自定义 Entra 应用 ID；不填时个人账号使用内置公开客户端（设备码登录，无需回调地址）；工作 / 学校账号必须填写自己的客户端 ID，并配 `CALIBRE_ONEDRIVE_ACCOUNT_TYPE=work-school`
- 产物在 `app/build/outputs/apk/appCore/debug/`（`arm64-v8a`、`armeabi-v7a`、`universal`）
- debug 包使用调试证书，若之前装过其他证书签名的同包名包，需先卸载

JVM 验证工程（不依赖 Android SDK）：

```shell
cd tools/jvm-verify && gradle test
```

当前 77 个用例全部通过（元数据内核、来源管理、OneDrive / WebDAV / OPDS 解析、同步内核等）。

> 构建若遇 KSP 增量缓存报 `JsonDecodingException`，删除 `app/build/kspCaches` 与 `app/build/generated/ksp` 后重跑即可。

---

## 目录速览（本仓库新增 / 改造部分）

| 路径 | 说明 |
|---|---|
| `app/src/main/java/io/legado/app/feature/library/` | 书库 Tab 容器（子书库切换）、添加书库整页流程 `AddLibraryScreen` / `LibraryAddViewModel` |
| `app/src/main/java/io/legado/app/feature/calibre/` | 书库网格、筛选、统一详情页、`CalibreViewModel` / `CalibreScreen` |
| `app/src/main/java/io/legado/app/data/source/calibre/` | `metadata.db` 读取内核、OneDrive / WebDAV / OPDS 适配器、目录列举、书库下载器、内置搜索书源、同步内核 `sync/` |
| `app/src/main/java/io/legado/app/data/repository/` | `CalibreSourceManager`（多来源、无默认来源）、`CalibreLibraryRepository`、来源运行时工厂 |
| `app/src/main/java/io/legado/app/di/calibreModule.kt` | 书库相关 Koin 绑定 |
| `docs/dev/calibre-md3/` | 项目书、全来源方案、同步引擎设计 |
| `PATCHES.md` | 对上游代码的改动登记（含文件与原因） |
| `HANDOFF.md` | 当前进度与交接说明 |
| `tools/jvm-verify/` | 纯 JVM 单测工程 |

---

## 致谢与来源

- 上游：[HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)，基于 [gedoor/legado](https://github.com/gedoor/legado) 的 Material Design 3 重构分支
- Calibre 同步内核参考：[qishangjh/Calibre-Cloud-Format-Sync](https://github.com/qishangjh/Calibre-Cloud-Format-Sync)（Python Calibre 插件，三方同步算法来源）
- 交互流程参考：CaliMob（仅做静态分析与交互对齐，未使用其代码、字体、图标或截图素材）
- UI 组件与工具：COUI-Kit、Miuix、Mochi、AndroidLiquidGlass、MaterialKolor、Reorderable 等（见上游致谢）
- 其它上游致谢（Luoyacheng/legado、rimvoid/legado、komikku、Gramophone 等）保持原样

## 免责声明与许可

- 本仓库是 legado-with-MD3 的修改版，按 **GNU General Public License v3.0** 发布，完整条款见 [LICENSE](LICENSE)
- 本软件不预置、不提供任何第三方网站内容或书源规则；书源、OPDS 地址、云盘书库等均由用户自行配置，使用时应遵守所在地法律法规与相关服务条款
- 云书库功能仅读取用户自有书库并下载格式文件，不修改、不回写 `metadata.db`；`Files.ReadWrite.All` 权限由 Microsoft Graph 授予，应用实际只执行读取与下载
- OneDrive 凭证由 Android Keystore 加密保存在本机，不随仓库或构建产物分发
