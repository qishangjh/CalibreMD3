# Phase 2 P2-T5 交付说明

- 分支：fix/phase2-t5-datastore
- 提交：34e894153（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/data/source/calibre/LibrarySourceStore.kt`
  - `app/src/main/java/io/legado/app/data/source/calibre/DataStoreLibrarySourceStore.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/LibrarySourceStoreTest.kt`（新建）
  - `tools/jvm-verify/build.gradle.kts`（测试 include 列表末尾仅追加 1 行）

## 完成项
- **HIGH-14 配置损坏保护**：`LibrarySourceStore.kt` 新增纯 Kotlin `internal object LibrarySourceCodec`，使用 `Json { ignoreUnknownKeys = true; encodeDefaults = true }` 与 `ListSerializer(LibrarySourceConfig.serializer())`：
  - `encode(sources)`；
  - `decode(raw)`：`null`/空串/空白返回 `emptyList()`；解析失败抛 `IllegalStateException("书库配置损坏，请重新添加书库或清除应用数据")`（保留原始异常为 cause）。
- `DataStoreLibrarySourceStore.loadAll()/saveAll()` 改用 codec；`loadAll()` 不再 `getOrDefault(emptyList())`，损坏时向上抛，不调用 `saveAll(emptyList())` 覆盖原值。配合 Phase 1 `CalibreSourceManager.initLocked()` 的失败回滚，`CalibreViewModel.init` 会显示“读取书库配置失败：…”，来源列表保持空且原始 JSON 保留。
- `tools/jvm-verify/build.gradle.kts` 仅追加 `"io/legado/app/data/source/calibre/LibrarySourceStoreTest.kt",`。

## 新增/修改测试
- `LibrarySourceStoreTest`：`codec round trips all persisted fields`（WebDAV/OneDrive/OPDS 三条配置含 baseUrl/rootPath/username/sharedFolderId 往返一致）
- `LibrarySourceStoreTest`：`null and blank raw values decode to empty list`（null/空串/空白 → 空列表；空列表 encode 为 `[]`）
- `LibrarySourceStoreTest`：`corrupted json fails explicitly instead of returning empty list`（`{not-json`、非数组对象等抛异常且消息含“配置损坏”）
- `LibrarySourceStoreTest`：`unknown fields are ignored for forward compatibility`（未知字段被忽略）

## 验证结果
- tools/jvm-verify（本分支）：129 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 4）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：未执行（环境无 Android SDK）；`DataStoreLibrarySourceStore` 仅代码走查，确认不再 `getOrDefault(emptyList())`

## 风险/遗留
- `DataStoreLibrarySourceStore` 依赖 AndroidX DataStore，本环境未编译；codec 为纯 Kotlin 已在 jvm-verify 覆盖。
- 配置损坏时应用会持续提示读取失败，需用户手动清除数据或重新添加；这是任务书要求的“显式失败”行为。
