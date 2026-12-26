# CalibreMD3 上游补丁登记

上游基线：`HapeLee/legado-with-MD3` @ `d0975f3`（`Merge pull request #2776 from KianaMei/fix/restore-statusbar-after-reader`）。
跟随上游时按本表逐条核对；新增文件不在此表（与上游无冲突）。

## W0 · 出包可行性改造

| 文件 | 位置 | 改动 | 原因 |
|---|---|---|---|
| `app/build.gradle.kts` | plugins 块 | 移除 `alias(libs.plugins.google.services)` | 独立 `applicationId` 后 `google-services.json` 包名不匹配（R1），私有分发不需要 Firebase |
| `app/build.gradle.kts` | `defaultConfig.applicationId` | `io.legato.kazusa` → `io.legato.kazusa.calibre` | 与官方 Legado 共存安装（G2），`namespace` 保持 `io.legado.app` 不变 |
| `app/build.gradle.kts` | `defaultConfig` | 新增 `buildConfigField("boolean", "CALIBRE_DISABLE_UPDATES", "true")` | 统一关闭应用内更新，防止拉到上游签名 APK（R2） |
| `app/build.gradle.kts` | `defaultConfig` | 新增 `buildConfigField("String", "CALIBRE_ONEDRIVE_CLIENT_ID", ...)` | 从 `-PCALIBRE_ONEDRIVE_CLIENT_ID` 注入 Azure 公开客户端 ID，不硬编码 |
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
| `app/src/main/java/io/legado/app/help/update/AppUpdateGitHub.kt` | import、`getReleaseByTag()`、`checkNow()` | 新增 `BuildConfig` import；两处按 `CALIBRE_DISABLE_UPDATES` 短路（前者返回 null，后者抛 `NoStackTraceException`） | 关闭自动检查、手动检查与版本日志拉取，避免签名冲突弹窗（R2） |

`app/google-services.json` 保留但不再参与构建（插件已移除）。`OtherSettings.firebaseEnable` 等设置项保留但无实际 Firebase 初始化，不影响运行。

## 签名与构建属性（不改上游文件）

Release 签名沿用上游已有的 `RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD` 属性注入，keystore 不入库。

## 新增文件（无上游冲突）

- `app/src/main/java/io/legado/app/domain/model/CalibreLibraryModels.kt`
- `app/src/main/java/io/legado/app/domain/gateway/{MetadataProvider,BlobStore,CalibreLibraryGateway}.kt`
- `app/src/main/java/io/legado/app/data/source/calibre/{CalibreQueryRunner,CalibreMetadataReader,AndroidCalibreQueryRunner,OneDriveHttp,OneDriveAuthClient,OneDriveBlobStore,CalibreBookLauncher,AndroidCalibreBookImporter}.kt`
- `app/src/main/java/io/legado/app/data/repository/CalibreLibraryRepository.kt`
- `app/src/main/java/io/legado/app/data/security/AndroidOneDriveTokenStore.kt`
- `app/src/main/java/io/legado/app/di/calibreModule.kt`
- `app/src/main/java/io/legado/app/feature/calibre/{CalibreContract,CalibreViewModel,CalibreScreen}.kt`
- `app/src/test/java/io/legado/app/data/...` 与 `app/src/test/resources/calibre/`
