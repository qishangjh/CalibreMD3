# Phase 3 P3-T3 交付说明

> 原专家失联，本说明由集成人依据分支 diff 与 CI 记录代补（2026-12-28）。

- 分支：fix/phase3-t3-i18n-library（基于 T2 分支叠加，含 T1/T2 提交）
- 提交：`9940c9db1`（`feat(i18n): add library flow string resources for en and zh locales`）、`ac84c6d39`（`feat(library): localize add-library flow and library home`）
- 基线：main @ `6b22f2f7b`（合并时已含 T1/T2）
- 合并：main 合并提交 `535edca51`
- 改动文件（8 个，均在独占列表内）：
  - `app/src/main/java/io/legado/app/feature/library/AddLibraryScreen.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryAddViewModel.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryHomeRoute.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryHomeViewModel.kt`
  - `app/src/main/res/values/strings_library.xml`（新增，75 条）
  - `app/src/main/res/values-zh-rCN/strings_library.xml`（新增，75 条）
  - `app/src/main/res/values-zh-rHK/strings_library.xml`（新增，75 条）
  - `app/src/main/res/values-zh-rTW/strings_library.xml`（新增，75 条）

## 完成项

- **UI-01 添加书库与书库主页国际化**：`AddLibraryScreen` 的来源选择页、目录选择器、WebDAV / Content Server / OPDS / OneDrive 表单、状态提示、错误文案全部抽到新建的 `strings_library.xml`；`LibraryHomeRoute` 的切换弹层、删除确认、空状态文案同步抽离。
- **ViewModel 取字符串**：`LibraryAddViewModel`、`LibraryHomeViewModel` 改继承 `BaseViewModel(app)`，超时/校验/失败提示改为字符串资源，不再在 ViewModel 内拼中文。
- 未改动既有 4 套 `strings.xml` 大文件。

## 验证结果

- `tools/jvm-verify`（合并后）：143 tests，0 failures，0 errors，0 skipped
- CI（PR #47，`Verify (core)` / `Verify (comic)` / `Auto Build`）：全部 success
- 集成人复核：`feature/library/` 下 4 个 Kotlin 文件硬编码中文残留 **0**；`strings_library.xml` 4 个语言 key 集合完全一致

## 手工验证步骤（未执行）

1. 英文系统：添加书库全流程（来源选择 → 表单 / 目录浏览 → 连接 / 失败提示）与书库切换、删除弹窗均为英文。
2. 简中/繁中：与之前一致。
3. 添加 WebDAV / OPDS 失败、OneDrive 超时（30s）时提示为本地化文案而非中文硬编码。

## 风险 / 遗留

- 英文文案为开发直译，建议发版前人工润色。
- 未在真机执行添加书库全流程（需真实 OneDrive / WebDAV / OPDS 服务）。
