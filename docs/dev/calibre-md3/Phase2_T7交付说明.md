# Phase 2 P2-T7 交付说明

- 分支：fix/phase2-t7-ui
- 提交：a8f255fce（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreScreen.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreBookDetail.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreViewModel.kt`
  - `app/src/main/java/io/legado/app/feature/library/AddLibraryScreen.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryHomeViewModel.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryHomeRoute.kt`
  - （`LibraryAddViewModel.kt` 走查后无需改动）

## 完成项
- **UI-02**：`AddLibraryScreen.FlowTopBar` 新增显式 `isRoot: Boolean` 参数，调用处传 `state.page == AddLibraryPage.PICKER`，按钮文案由 `title == "添加书库"` 判断改为 `if (isRoot) "关闭" else "返回"`。
- **UI-03**：目录选择页“连接”按钮 `enabled = state.libraryFound && !state.busy`，busy 时按钮文案为“连接中…”（busy 分支同时展示 `BusyRow` 进行中反馈）。
- **UI-04**：`CalibreRoute` 新增 `LaunchedEffect(sheetPage) { viewModel.onIntent(CalibreIntent.DismissMessage) }`，切换添加表单页（LIST/CHOOSE/WebDAV/OneDrive/CONTENT_SERVER/OPDS）时统一清空 `errorMessage` 与 `syncMessage`，上一页错误不再残留。
- **UI-05**：`WebDavFormPage`、`CatalogFormPage`、`OneDriveFormPage` 各自增加 `saving` 状态：提交时置 true 并禁用按钮、文案显示“保存中…”；`LaunchedEffect(errorMessage)` 在出现错误文案时恢复可点；成功由 `SourceAdded` 关闭弹层自动销毁。
- **UI-06**：`CalibreBookDetailScreen` 增加 `LaunchedEffect(shelfFormats.isEmpty())`，移除最后一个“已在书架”格式后自动关闭书架弹层；`QuickAction` 新增 `enabled` 参数，“加入书架”在 `selectedFormat == null && !anyInShelf` 时禁用；底部主按钮在 `selectedFormat == null` 时禁用并显示“无可用格式”，同时上方显示“无可用格式”提示文案。
- **UI-10**：`CalibreEmptyContent` 改为接收 `state/onRefresh/onSwitchSource`，按四种原因区分：无任何来源（引导“添加书库”）、有来源但无活动来源（“尚未选择书库” + 切换/添加）、加载失败（显示 `errorMessage` + “重试”）、加载成功无结果（区分有筛选“没有符合条件的书籍”与空书库“这个书库还没有书籍”）。
- **HIGH-18 调用点**：`CalibreViewModel.findSource` 的 `BookSearchRequest` 传 `excludeCalibre = true`（依赖 P2-T6 已合并字段）。
- **HIGH-16 截断提示**：`doRefresh` 成功且 `result.truncated` 为 true 时 `syncMessage` 为“已同步 N 本书（目录超过上限，结果可能不完整）”；错误/旧快照文案优先级不变。
- **删除文案与失败反馈**：`LibraryHomeRoute` 与 `CalibreScreen` 的删除确认弹窗文案统一为“将从列表移除「X」，并清理该来源的本地缓存与书架关联；已导入本地书架的书籍会保留。不会删除云端文件。”；`LibraryHomeViewModel` 新增 `messages: SharedFlow<String>` 一次性提示，`remove()` 捕获异常后发送“删除书库失败：…”，`LibraryHomeRoute` 用 `Toast` 展示。
- 未改动 Phase 0/1 已修复的跨来源打开、loadingMore 复位逻辑。

## 新增/修改测试
- 本包全部为 Android/Compose，当前环境无法编译，未新增 JVM 测试；以代码走查 + 手工验证步骤验收。

## 验证结果
- tools/jvm-verify（本分支）：125 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 0）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：未执行（环境无 Android SDK）；7 个文件仅代码走查

## 手工验证步骤（未执行）
1. 添加书库流程：首页标题栏为“关闭”、子页为“返回”；目录页未发现书库时“连接”禁用、扫描中显示“连接中…”；切换表单页无残留错误；旧表单提交时按钮禁用并显示“保存中…”，不可重复点。
2. 详情页：移除最后一个“已在书架”格式后弹层自动关闭；无格式书“加入书架/下载并阅读”禁用并显示“无可用格式”。
3. 空状态：无书库 / 有来源无活动来源 / 加载失败可重试 / 搜索无结果 / 空书库 五种展示正确。
4. 换源搜索不再出现“书库”内置来源。
5. 超大 OPDS 库（>2 万本）同步后出现“已同步 N 本书（目录超过上限，结果可能不完整）”。
6. 删除来源确认文案与新行为一致，删除失败时有 Toast 提示。

## 风险/遗留
- 本环境无 Android SDK，全部改动仅代码走查，未编译/未跑 Compose 预览；需在 Android 环境补编译与上述手工步骤。
- 表单 `saving` 为页面本地状态：若保存成功但弹层因异常未关闭，按钮会保持禁用直到错误出现或离开页面（正常路径由 `SourceAdded` 关闭弹层）。
- `CalibreScreen` 删除弹窗与 `LibraryHomeRoute` 删除弹窗共用同一文案，后续如要抽 `strings.xml` 属 Phase 3 UI-01 范围。
