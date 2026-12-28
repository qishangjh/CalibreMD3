# Phase 3 P3-T2 交付说明

> 原专家失联，本说明由集成人依据分支 diff 与 CI 记录代补（2026-12-28）。

- 分支：fix/phase3-t2-i18n-calibre（基于 T1 分支叠加，含 T1 提交）
- 提交：`4dca21aca`（`feat(i18n): add calibre string resources for en and zh locales`）、`12fef543d`（`feat(calibre): localize library UI and add cover failure retry`）
- 基线：main @ `6b22f2f7b`（合并时已含 T1）
- 合并：main 合并提交 `9fe3e5f32`
- 改动文件（7 个，均在独占列表内）：
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreScreen.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreBookDetail.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreViewModel.kt`
  - `app/src/main/res/values/strings_calibre.xml`（新增，104 条）
  - `app/src/main/res/values-zh-rCN/strings_calibre.xml`（新增，104 条）
  - `app/src/main/res/values-zh-rHK/strings_calibre.xml`（新增，104 条）
  - `app/src/main/res/values-zh-rTW/strings_calibre.xml`（新增，104 条）

## 完成项

- **UI-01 书库页国际化**：`CalibreScreen`、`CalibreBookDetail`、`CalibreViewModel` 的硬编码中文全部抽到新建的 `strings_calibre.xml`；默认 `values/` 为英文，`values-zh-rCN` / `values-zh-rHK` / `values-zh-rTW` 为中文；未改动既有 4 套 4000 行的 `strings.xml`。
- **ViewModel 取字符串**：`CalibreViewModel` 改继承 `BaseViewModel(app)`，错误/提示消息经 `context.getString` 取资源，不再硬编码中文。
- **UI-08 封面失败占位与重试**：新增 `CalibreCoverUiState` 三态（加载中 / 成功 / 失败）与 `rememberCoverState`；网格与列表卡片失败时显示占位并暴露重试动作，详情页点击封面可重新加载（`coverReloadKey` 触发重载）；配套无障碍文案在 P3-T4 补齐。
- 书库页空状态、筛选 chip、排序菜单、格式弹层、详情页分区标题等全部改为资源引用。

## 验证结果

- `tools/jvm-verify`（合并后）：143 tests，0 failures，0 errors，0 skipped
- CI（PR #46，`Verify (core)` / `Verify (comic)` / `Auto Build`）：全部 success
- 集成人复核：`feature/calibre/` 下 3 个 Kotlin 文件硬编码中文残留 **0**；`strings_calibre.xml` 4 个语言 key 集合完全一致

## 手工验证步骤（未执行）

1. 系统语言切英文：书库页、筛选、排序、详情页、格式弹层、错误提示均为英文，无中文残留。
2. 系统语言简中/繁中：文案与之前一致，无英文串入。
3. 断开网络或指向坏封面：网格卡片显示占位，点击/重试可重新拉取；恢复网络后封面正常显示。

## 风险 / 遗留

- 英文文案为开发直译（如 `Load more (%1$d/%2$d)`），建议发版前人工润色一遍。
- 封面占位与重试只在代码层与编译门禁验证，未在真机弱网下点过。
