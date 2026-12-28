# Phase 2 P2-T6 交付说明

- 分支：fix/phase2-t6-search
- 提交：522beee33（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/domain/gateway/CalibreBookSearchProvider.kt`
  - `app/src/main/java/io/legado/app/data/repository/CalibreBookSearchProviderImpl.kt`
  - `app/src/main/java/io/legado/app/data/source/calibre/CalibreSearchSource.kt`
  - `app/src/main/java/io/legado/app/domain/usecase/SearchBooksUseCase.kt`
  - `app/src/main/java/io/legado/app/ui/book/search/SearchViewModel.kt`

## 完成项
- **HIGH-20 结果携带错误**：`CalibreBookSearchProvider` 改为返回 `CalibreSearchOutcome(books, failures)`，新增 `CalibreSearchFailure(sourceName, message)`。
- **Provider 错误分类与收集**：逐来源 `try/catch`（透传 `CancellationException`），`refresh()` 返回 `error != null && !usedCachedSnapshot` 时记一条失败而不是静默返回空；异常文案：`OneDriveAuthRequiredException`/`SourceAuthRequiredException` → “认证失效，请重新授权”，`OneDriveRemoteException`/`WebDavRemoteException`/`OpdsRemoteException`/`LibrarySourceException` → 使用 `message`（为空时“网络或解析失败”），其他 → “网络或解析失败”。成功来源结果照常返回并 `distinctBy(bookUrl)`。
- **UseCase 透传**：Calibre 分支拿 outcome：`books` 非空时返回 `Found(books)` 并把失败汇总为 `"部分书库搜索失败：" + "来源：原因"（`；` 分隔）`，经 `SourceSearchResult.Found.warnings` 汇入 `SearchRunEvent.Finished.warnings`（新增字段带默认值 `emptyList()`，不破坏既有构造/`when`）；`books` 为空且 failures 非空时抛 `LibrarySourceException("书库搜索失败：…")`，走既有 `Failed` 路径，全部失败时用户看到错误而不是“无结果”；都为空则正常返回空。
- **SearchViewModel**：`Finished` 时对 `warnings` 逐条 `SearchEffect.ShowMessage` 提示一次（不在 `Progress` 重复 toast）。
- **HIGH-18 数据层**：`BookSearchRequest` 末尾新增 `val excludeCalibre: Boolean = false`；`SearchBooksUseCase` 构建可搜索来源时 `excludeCalibre = true` 过滤 `CalibreSearchSource.URL`；`CalibreSearchSource` 注释与内置书源说明改为“搜索所有已添加的 Calibre 书库”。
- `CalibreViewModel.findSource` 传 `excludeCalibre = true` 由 P2-T7 完成（本包只提供开关，未改 `CalibreViewModel`）。

## 新增/修改测试
- 本包文件依赖 Android/`appDb`，`tools/jvm-verify` 不编译搜索用例，未新增 JVM 测试；以代码走查 + 手工验证步骤验收。

## 验证结果
- tools/jvm-verify（本分支）：125 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 0）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：未执行（环境无 Android SDK）；5 个文件仅代码走查

## 手工验证步骤（未执行）
1. 正常网络下全局搜索返回书库结果，无多余 toast。
2. 停用/断网使一个书库失败、另一个正常：结果正常显示，并 toast 提示“部分书库搜索失败：<来源>：<原因>”。
3. 全部书库失败（如 OneDrive 撤销授权）：搜索页显示“书库搜索失败：…”，不是“无结果”。
4. 换源搜索不出现“书库”内置来源候选（依赖 P2-T7 的 `excludeCalibre = true`）。

## 风险/遗留
- `SearchViewModel` 在 `Finished` 用 `tryEmit` 发送 toast，极短时间内连续两次搜索时第二条提示可能被丢弃（`extraBufferCapacity = 16`，实际影响很小）。
- `CalibreBookSearchProviderImpl` 的 `failureMessage` 为 private，未单独抽成可测函数；若后续需要 JVM 覆盖可抽出为 internal。
