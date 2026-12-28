# Phase 3 P3-T1 交付说明

> 原专家失联，本说明由集成人依据分支 diff 与 CI 记录代补（2026-12-28）。

- 分支：fix/phase3-t1-cleanup
- 提交：`a27406f9c`（`refactor(library): remove dead calibre route and legacy source sheet`，共 1 个提交）
- 基线：main @ `6b22f2f7b`
- 合并：main 合并提交 `6ea7dea51`
- 改动文件（9 个，均在独占列表内）：
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreContract.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreScreen.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreViewModel.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryHomeRoute.kt`
  - `app/src/main/java/io/legado/app/ui/main/MainNavGraph.kt`
  - `app/src/main/java/io/legado/app/ui/main/MainNavKey.kt`
  - `app/src/main/java/io/legado/app/ui/main/MainNavigator.kt`
  - `app/src/main/java/io/legado/app/ui/main/MainScreen.kt`
  - `app/src/main/java/io/legado/app/ui/main/my/MyScreen.kt`

## 完成项

- **UI-09 死路由清理**：删除 `MainRouteCalibre`（`MainNavKey.kt`）、`MainNavGraph` 的 `entry<MainRouteCalibre>` 与 `onNavigateToRoute(MainRouteCalibre)`、`MainNavigator` 的对应分支、`MainScreen` / `MyRouteScreen` / `MyScreen` 的 `onNavigateToCalibre` 参数链；`MainRouteCalibreBook`（全局搜索命中书库书籍进详情）保留不动。
- **旧来源管理弹层删除**：`CalibreScreen` 删除旧的来源管理弹层、旧添加表单与相关状态（约 −500 行）；`CalibreContract` 同步删除 `oneDriveAuthorized`、`AddWebDavSource` / `AddOneDriveSource` / `AddContentServerSource` / `AddOpdsSource` / `RemoveSource` / `StartOneDriveAuth` 六个 intent 与 `SourceAdded` effect；`CalibreViewModel` 删除对应处理分支（约 −138 行）。
- **空状态接入统一添加流程**：`CalibreRoute` 新增可选回调 `onRequestAddSource` / `onRequestSwitchSource`（为 null 时隐藏按钮）；空状态按原因分别给出「添加书库」「切换或添加书库」按钮；宿主 `LibraryHomeRoute` 传入 `{ showAddSheet = true }` / `{ showSwitcher = true }`，复用既有 `AddLibraryScreen` 与书库切换弹层。
- 顺带消除旧表单 `saving` 状态卡住的隐患（旧实现整体移除）。

## 验证结果

- `tools/jvm-verify`（合并后）：143 tests，0 failures，0 errors，0 skipped（与基线持平）
- CI（PR #45，`Verify (core)` / `Verify (comic)` / `Auto Build`）：全部 success
- `git diff --check` 通过；无 build/、APK、token 等提交

## 手工验证步骤（未执行）

1. 书库 Tab 无任何书库时，空状态出现「添加书库」按钮，点击打开 `AddLibraryScreen`（来源选择页）。
2. 有来源但未选中时，出现「切换或添加书库」按钮，点击打开书库切换弹层，弹层内仍可添加/删除书库。
3. 「我的」页面不再出现「Calibre 书库」入口；主壳无 `MainRouteCalibre` 相关崩溃。
4. 全局搜索命中书库书籍仍能进入 `MainRouteCalibreBook` 详情页并正常返回。

## 风险 / 遗留

- 本环境无 Android SDK，仅靠 PR 的 CI 编译门禁与代码走查验证，未在真机点击验证。
- T1 的空状态按钮文案当时仍是硬编码中文，已在 P3-T2 抽到 `strings_calibre.xml`。
