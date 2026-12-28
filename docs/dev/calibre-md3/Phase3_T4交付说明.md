# Phase 3 P3-T4 交付说明

> 原专家失联，本说明由集成人依据分支 diff 与 CI 记录代补（2026-12-28）。

- 分支：fix/phase3-t4-a11y（基于 T3 分支叠加，含 T1/T2/T3 提交）
- 提交：`ec5ab20f9`（`feat(a11y): add accessibility string resources for calibre and library`）、`ae8b58554`（`feat(a11y): add semantics, disabled states and 48dp touch targets`）
- 基线：main @ `6b22f2f7b`（合并时已含 T1/T2/T3）
- 合并：main 合并提交 `23baa8d15`
- 改动文件（12 个，均在独占列表内）：
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreScreen.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreBookDetail.kt`
  - `app/src/main/java/io/legado/app/feature/library/AddLibraryScreen.kt`
  - `app/src/main/java/io/legado/app/feature/library/LibraryHomeRoute.kt`
  - `app/src/main/res/values*/strings_calibre.xml`（4 个语言各 +7 条 `calibre_a11y_*`）
  - `app/src/main/res/values*/strings_library.xml`（4 个语言各 +4 条 `library_a11y_*`）

## 完成项

- **UI-07 无障碍语义**：
  - 书库页视图切换按钮、筛选 chip、排序菜单暴露角色与选中态（`stateDescription` / `selected`），并给出当前排序/筛选的朗读文案（`calibre_a11y_filter_selected` / `calibre_a11y_sort_current` 等）；
  - 封面图给出可读描述，加载失败时暴露「重试加载封面」动作（`calibre_a11y_cover_retry_action`）；
  - 详情页禁用项（无可用格式）补充禁用原因说明（`calibre_a11y_disabled_no_format`）；
  - 添加书库页：目录扫描中 / 未发现书库时的连接按钮禁用原因、不可用来源「即将支持」、删除来源的带名称朗读（`library_a11y_delete_source`）；
  - 书库切换弹层行与图标按钮补 `contentDescription` 与 48dp 最小触控目标。
- 只追加 `*_a11y_*` 文案 key，未改动既有文案与行为。

## 验证结果

- `tools/jvm-verify`（合并后）：143 tests，0 failures，0 errors，0 skipped
- CI（PR #48，`Verify (core)` / `Verify (comic)` / `Auto Build`）：全部 success
- 集成人复核：4 个 UI 文件 `contentDescription` / `semantics` 调用数分别为 CalibreScreen 9/15、CalibreBookDetail 2/12、AddLibraryScreen 0/10、LibraryHomeRoute 2/6；`strings_calibre.xml` 111 条、`strings_library.xml` 79 条，4 个语言 key 集合一致

## 手工验证步骤（未执行）

1. 打开 TalkBack：书库网格卡片可读出书名/作者，失败占位可读出「重试加载封面」并可双击重试。
2. 筛选 chip 与排序菜单朗读包含当前选中值；切换后朗读更新。
3. 添加书库目录页扫描中，连接按钮朗读出「正在扫描文件夹」而不是仅「不可用」。
4. 书库切换弹层的删除按钮朗读包含来源名；图标按钮均有描述。

## 风险 / 遗留

- 无障碍只在代码层与编译门禁验证，**未做 TalkBack 真机走查**；发版前建议按上述 4 步实测。
- 48dp 触控目标可能让个别图标按钮视觉略大，需真机确认布局不挤压。
