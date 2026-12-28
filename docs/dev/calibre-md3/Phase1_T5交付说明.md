# Phase 1 P1-T5 交付说明

- 分支：fix/phase1-t5-state
- 提交：30209cd48（HEAD，共 1 个提交）
- 基线：main @ b5f9c4cec（任务书标注 050bc461，实际领取时最新 origin/main 为 b5f9c4cec）
- 改动文件（均在 P1-T5 独占列表内）：
  - `app/src/main/java/io/legado/app/data/repository/CalibreSourceManager.kt`
  - `app/src/test/java/io/legado/app/data/repository/CalibreSourceManagerTest.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreViewModel.kt`
  - 走查确认无需改动：`CalibreScreen.kt`、`LibraryHomeViewModel.kt`、`LibraryHomeRoute.kt`（结论见 HIGH-09 项）

## 完成项
- BUG-07：`CalibreSourceManager.initLocked()` 不再开头置 `initialized = true`；等 `loadAll()`、迁移保存、`loadActiveId()`、`saveActiveId()` 全部成功后才发布 `_sources/_activeId` 并置位，失败保持未初始化且向上抛，下一次 `init()` 可重试。
- HIGH-15：`CalibreViewModel.selectSource()` / `removeSource()` 将 `sources.select/remove` 包在 try/catch（透传 CancellationException），异常时提示“切换书库失败：…”/“删除书库失败：…”，不崩溃、不清空当前列表与筛选；`select` 返回 false 时提示书库不存在并中止刷新。
- HIGH-17：`doRefresh()` 中 `result.error != null` 时按 `result.usedCachedSnapshot` 区分：“使用上次同步的书库：…”（有旧快照）或“同步失败：…”（首次同步失败）；成功路径文案不变。
- HIGH-09 回归结论：Phase 0 T6 已让 `CalibreScreen` 在 `active == null` 时也发送 `SelectSource`，首添链路可切换；残留问题是 `CalibreViewModel` 的 `state.sources` 只在 init/select/remove 时刷新，若来源列表在页面存活期间变化（如书库 Tab 新增来源后进入内嵌页）可能拿不到目标来源。已在 `init` 中收集 `sources.sources` 并只刷新列表投影（`updateSourceList`），**有意不同步 `activeSourceId`**，避免抢在 `SelectSource` 之前把活动来源标成目标而跳过刷新。`LibraryHomeViewModel.select` 已基于 manager 当前来源列表校验并立即更新 selectedId，`LibraryHomeRoute` 的 onAdded → Select(id) 链路无需修改。

## 新增/修改测试
- `CalibreSourceManagerTest`：`init retries after loadAll failure instead of staying uninitialized forever`（首次 loadAll 抛异常后 sources/activeId 为空；再次 init 重试成功，loadAll 调用 2 次，来源与 activeId 正确恢复）

## 验证结果
- tools/jvm-verify（本分支）：109 tests，0 failures，0 errors，0 skipped（基线 108 + 新增 1）
- 合并集成分支 `integration/phase1` 全量：125 tests，0 failures，0 errors，0 skipped
- 命令：`cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：**未执行**（环境无 Android SDK）；手工验证步骤见下

## 手工验证步骤（未执行）
1. 首次添加书库（Content Server/OPDS/WebDAV/OneDrive）后直接进入书库页，列表正常加载，无需手动切换或刷新。
2. 模拟存储异常（如临时让来源配置读取失败）后切换/删除来源，界面提示“切换书库失败：…”/“删除书库失败：…”，不崩溃，当前列表不被破坏。
3. 首次同步失败（断网/错误地址）时提示“同步失败：…”；已有快照时刷新失败提示“使用上次同步的书库：…”。

## 风险/遗留
- 本环境无 Android SDK，`CalibreViewModel` 改动仅代码走查，未编译/真机验证；需后续在 Android 环境补编译与上述手工步骤。
