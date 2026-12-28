# Phase 2 P2-T2 交付说明

- 分支：fix/phase2-t2-lifecycle
- 提交：fd2801293（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/data/repository/CalibreSourceManager.kt`
  - `app/src/main/java/io/legado/app/data/repository/CalibreSourceRuntime.kt`
  - `app/src/main/java/io/legado/app/data/repository/CalibreShelfRepository.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreCoverCache.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreCoverLoader.kt`
  - `app/src/main/java/io/legado/app/di/calibreModule.kt`
  - `app/src/test/java/io/legado/app/data/repository/CalibreSourceManagerTest.kt`

## 完成项
- **HIGH-05 非活动 runtime LRU 缓存**：`CalibreSourceManager` 增加 `inactiveRuntimes`（`LinkedHashMap(4, 0.75f, accessOrder = true)`，容量 `INACTIVE_RUNTIME_CAPACITY = 2`，由 `mutex` 保护）。`withRuntime` 非活动分支优先复用缓存并 `tryAcquire()` 持租约；未命中/已关闭才 `factory.create` 后入缓存并 `trimInactiveLocked()` 淘汰最久未使用项；block 结束只 `release()`，不立即 `close()`。缓存项不写入 `runtime`/`runtimeSourceId`，`activeRuntime()` 行为不变。
- 淘汰/`select()` 切换到该来源/`remove(id)`/`close()` 时关闭对应缓存运行时（`closeInactiveLocked`/`closeAllInactiveLocked`），在途租约由 `LibrarySourceRuntime` 延迟关闭语义保护。
- **HIGH-07 删除清理**：`SourceRuntimeFactory` 增加 `suspend fun deleteSourceData(id: String) {}` 默认空实现，`CalibreSourceRuntimeFactory` 覆盖为递归删除 `cache/sources/<safeSegment(id)>`；`CalibreSourceManager` 增加 `onSourceRemoved: suspend (String) -> Unit = {}` 构造参数（末尾默认值，兼容现有调用），`remove()` 在保存新配置并关闭运行时后依次 `runCatching { factory.deleteSourceData(id) }`、`runCatching { onSourceRemoved(id) }`，失败不阻断删除。
- `CalibreShelfRepository.clearSource(sourceId)` 委托 `links.clearSource`；`di/calibreModule.kt` 注入 lambda 调用 `CalibreCoverLoader.clearSource(id)` 与 `CalibreShelfRepository.clearSource(id)`（已导入本地书架的书籍保留）。
- **HIGH-19 封面缓存清理**：`CoverDiskCache.clearSource(sourceKey)` 删除该来源目录并把 `knownBytes` 置为未知（下次 trim 重扫）；`SizedLruCache.removeIf(predicate)` 按前缀清理并同步字节统计；`CalibreCoverLoader.clearSource(sourceKey)` 同时清理 `memory`/`missing` 前缀条目与磁盘目录。
- **HIGH-11 输入校验**：`normalizeRoot()` 拒绝反斜杠及 `.`/`..` 路径段，抛 `IllegalArgumentException("根目录不能包含 . 或 .. 路径段")` / `"根目录不能包含反斜杠"`；`addWebDav`/`addOneDrive` 在保存前调用，非法输入不写入来源列表与 secret。
- 原 `withRuntime on non-active source creates temporary runtime and closes it` 按新语义改为 `withRuntime on non-active source caches runtime until removed`。

## 新增/修改测试
- `CalibreSourceManagerTest`：`withRuntime on non-active source caches runtime until removed`（连续两次只 create 一次、block 后不关闭、`close()` 后关闭）
- `CalibreSourceManagerTest`：`inactive runtime cache survives select and is cleaned up on remove`（切来源后仍复用；`remove` 后缓存运行时关闭、`deleteSourceData` 与 `onSourceRemoved` 被调用、再访问返回 null）
- `CalibreSourceManagerTest`：`inactive runtime cache evicts least recently used beyond capacity`（容量 2，访问 B 后加入 D 淘汰 C，B 仍复用）
- `CalibreSourceManagerTest`：`root paths containing dot segments or backslash are rejected`（WebDAV/OneDrive 均拒绝 `../secret`、`a/./b`、`a/../b`、`books\secret`，来源列表与存储不变）
- 既有 Phase 0 租约测试、Phase 1 init 重试测试全部保持通过

## 验证结果
- tools/jvm-verify（本分支）：128 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 3）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：未执行（环境无 Android SDK）；`CalibreCoverLoader`/`CalibreCoverCache`/`calibreModule` 仅代码走查

## 手工验证步骤（未执行）
1. 两个 OPDS/Content Server 来源，全局搜索两次，第二次不再出现长时间抓取（非活动来源运行时命中缓存）。
2. 删除一个来源后检查应用缓存目录 `sources/<id>`、`calibre-covers/<id>` 已清空，本地书架已导入的书仍可打开，但详情页不再显示“已在书架”。
3. 添加 WebDAV/OneDrive 来源时填 `../secret` 被拒绝并提示“根目录不能包含 . 或 .. 路径段”。

## 风险/遗留
- `CalibreCoverLoader` 依赖 Android `BitmapFactory`/Compose，本环境未编译；`removeIf` 与 `clearSource` 为纯 Kotlin 逻辑，已走查。
- 删除来源时封面清理走 `CalibreCoverLoader.clearSource`，其 `disk.clearSource` 会把 `knownBytes` 置为未知，下一次写入会触发一次全目录扫描（符合设计）。
