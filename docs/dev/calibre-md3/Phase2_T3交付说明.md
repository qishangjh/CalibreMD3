# Phase 2 P2-T3 交付说明

- 分支：fix/phase2-t3-opds
- 提交：23aee6fcd（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/data/source/calibre/opds/OpdsLibraryGateway.kt`
  - `app/src/main/java/io/legado/app/domain/model/CalibreLibraryModels.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/opds/OpdsLibraryGatewayTest.kt`

## 完成项
- **HIGH-16 空书库**：`loadAllEntries()` 返回 `CrawlResult(entries, truncated)`；根 feed 获取/解析成功后，没有任何条目或没有任何导航链接、或导航下的书籍 feed 全部为空时，返回空列表而不是抛 `LibrarySourceException`。`refresh()` 成功返回 `error = null`、`bookCount = 0`、快照为空且 `isReady() = true`；只有根 feed 获取失败（404/500/非 Atom）或认证失败仍返回错误/抛出认证异常。
- **截断标记**：`CrawlState.truncated` 在 `addAll` 达到 `maxEntries` 且仍有待加入条目时置位；`CalibreSyncResult` 末尾新增 `val truncated: Boolean = false`（带默认值，兼容文件型来源与既有构造调用）；`OpdsLibraryGateway.refresh()` 返回该值；`maxPages`/`maxEntries` 构造参数保持可注入。

## 新增/修改测试
- `OpdsLibraryGatewayTest`：`empty opds library refreshes successfully with zero books`（导航存在但书籍 feed 为空：无 error、bookCount=0、updated=true、isReady=true、books 空页、重复刷新 updated=false）
- `OpdsLibraryGatewayTest`：`crawl marks truncated when entries exceed max entries`（3 条书 + `maxEntries=2` → truncated=true、bookCount=2；默认上限 → truncated=false、bookCount=3）
- 既有 OPDS 测试全部通过（含 500 仍报 sync error、认证异常透传）

## 验证结果
- tools/jvm-verify（本分支）：127 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 2）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- 空书库不再报“OPDS 目录中未找到可下载的书籍”，该错误文案不再出现；界面空状态文案由 P2-T7 的 `CalibreEmptyContent` 区分。
- 截断提示文案由 P2-T7 在 `doRefresh` 使用 `result.truncated` 实现，本包只提供字段与网关返回值。
