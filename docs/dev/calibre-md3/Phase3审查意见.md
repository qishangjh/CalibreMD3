# Phase 3 审查意见（P3-T1 ~ P3-T4）

- 审查对象：`fix/phase3-t1-cleanup` @ `a27406f9c`、`fix/phase3-t2-i18n-calibre` @ `12fef543d`、`fix/phase3-t3-i18n-library` @ `ac84c6d39`、`fix/phase3-t4-a11y` @ `ae8b58554`（四个包串行叠加）
- 合并基线：`main` @ `84f809d11`
- 审查日期：2026-12-28
- 审查人：集成人（原专家失联，交付说明由集成人依据 diff 代补）
- 结论：**通过，已按 T1 → T4 串行 `--no-ff` 合并到 `main`**；合并后 `main` 为 `23baa8d15`，`tools/jvm-verify` **143 tests / 0 failures / 0 errors / 0 skipped**，`git diff --check` 通过。

## 1. 合并记录

| 顺序 | 任务包 | 分支 HEAD | main 合并提交 | 合并后测试 | PR |
|---|---|---|---|---|---|
| 1 | P3-T1 旧入口清理（UI-09） | `a27406f9` | `6ea7dea5` | 143 通过 | #45 |
| 2 | P3-T2 书库页国际化 + 封面重试（UI-01/08） | `12fef543` | `9fe3e5f3` | 143 通过 | #46 |
| 3 | P3-T3 添加书库/书库主页国际化（UI-01） | `ac84c6d3` | `535edca5` | 143 通过 | #47 |
| 4 | P3-T4 无障碍语义与触控目标（UI-07） | `ae8b5855` | `23baa8d1` | 143 通过 | #48 |

- 四个包改动文件均落在 `第四阶段下发任务书.md` 独占列表内；T2/T3/T4 分支是叠加在上一包之上交付的，合并时以 `--no-ff` 保留各包提交与合并点，diff 仅含本包改动。
- 全程无冲突（`main` 上的文档提交与四个包改动的文件无交集）。
- 四个 PR 合并前均为 draft，但 `Verify (core)`、`Verify (comic)`、`Auto Build` 已全部 success；合并后由 `main` 的 CI 做最终编译与出包确认。

## 2. 逐包核对

| 任务包 | 核对结果 | 说明 |
|---|---|---|
| P3-T1 | 符合 | `MainRouteCalibre` / `onNavigateToCalibre` 已全链路删除（`MainNavKey`、`MainNavGraph`、`MainNavigator`、`MainScreen`、`MyScreen`），`MainRouteCalibreBook` 保留；`CalibreContract` 删除 6 个旧来源 intent、`SourceAdded` 与 `oneDriveAuthorized`；`CalibreViewModel` 删除对应分支；`CalibreScreen` 删除旧来源管理弹层约 500 行；空状态通过 `onRequestAddSource` / `onRequestSwitchSource` 复用 `AddLibraryScreen` 与切换弹层，为 null 时隐藏按钮 |
| P3-T2 | 符合 | `strings_calibre.xml` 4 套各 104 条，默认 `values/` 为英文、zh-rCN/HK/TW 为中文，未改 4 个 4000 行大文件；`CalibreViewModel` 继承 `BaseViewModel(app)`；封面三态 + 详情页重试（`rememberCoverState` / `coverReloadKey`） |
| P3-T3 | 符合 | `strings_library.xml` 4 套各 75 条；`AddLibraryScreen` / `LibraryHomeRoute` 全量抽离；`LibraryAddViewModel` / `LibraryHomeViewModel` 改 `BaseViewModel(app)`，错误提示走资源 |
| P3-T4 | 符合 | 4 个 UI 文件补语义角色、选中态、禁用原因、48dp 触控目标；只追加 `calibre_a11y_*`（+7）与 `library_a11y_*`（+4）文案 key，未改既有行为 |

## 3. 独立复核结果

| 检查项 | 方法 | 结果 |
|---|---|---|
| 硬编码中文残留 | 扫描 `feature/calibre/`、`feature/library/` 全部 `.kt` 中带中文的字符串字面量 | **0** |
| 字符串多语言一致 | 比对 4 个 locale 的 key 集合 | `strings_calibre.xml` 111/111、`strings_library.xml` 79/79，完全一致 |
| 死路由残留 | `grep "MainRouteCalibre\b"`（排除 `MainRouteCalibreBook`） | 0 处 |
| 大文件未动 | 检查 diff 是否触及 `values*/strings.xml` | 未触及 |
| 测试 | 每合一个包跑一次 `gradle cleanTest test --no-daemon` | 4 次均 143/0/0/0 |
| 编译/出包 | 四个 PR 的 CI + 合并后 `main` CI | PR 全绿；`main` 结果见下节 |

## 4. 非阻塞意见与遗留

1. **交付说明为代补**：原专家失联，`Phase3_T1~T4交付说明.md` 由集成人依据 diff 与 CI 记录撰写，无专家自述的「保留项」；如后续能联系上，可补充确认。
2. **英文文案待润色**：默认 `values/` 为开发直译（如 `Load more (%1$d/%2$d)`、`All %1$s`），建议发版前统一过一遍。
3. **真机未验证**：本次仍只有 JVM 测试 + CI 编译/出包 + 代码走查，缺少真机安装、英文 locale 检查、TalkBack 走查（步骤见各交付说明）。
4. **版本号与发布说明未做**：`app/version.properties` 仍为 `1.1.1227 / LETTER=a`；下一步按项目书 §6.4 执行版本 bump、发布说明与真机门禁。
5. **`Deploy Docs` 仍失败**：仓库未开启 GitHub Pages（Settings → Pages → Source 选 GitHub Actions 即可），与代码无关。
6. **封面占位在弱网下的实际表现**：三态逻辑已编译通过，但真实防盗链/断网场景未测；发版前建议按 P3-T2 手工步骤 3 验证一次。

## 5. 下一步

1. 版本号 bump 到 `1.1.1228`（`app/version.properties`），同步 README / README_EN 版本徽章。
2. 写发布说明（Phase 0–3 修复项 + 已知限制）。
3. 真机门禁：安装 core / comic 包，按 P3-T1~T4 手工步骤 + 原有书库浏览/下载/阅读主链路走查。
4. 可选：英文文案润色、开启 GitHub Pages。
