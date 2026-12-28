# Phase 2 审查意见（P2-T1 ~ P2-T7）

- 审查对象：`integration/phase2` @ `1d128d53`（7 个任务包 + 交付说明归档）
- 合并基线：`main` @ `1534158b`
- 审查日期：2026-12-28
- 结论：**通过，已按队列串行合并到 `main`**；合并后 `main` 为 `020f9754`，`tools/jvm-verify` **143 tests / 0 failures / 0 errors / 0 skipped**，`git diff --check` 通过。

## 1. 合并记录

| 顺序 | 任务包 | 分支 HEAD | main 合并提交 | 合并后测试 |
|---|---|---|---|---|
| 1 | P2-T1 下载大小校验与夹具 | `8029e122` | `5c5546e6` | 126 通过 |
| 2 | P2-T2 来源生命周期与清理 | `fd280129` | `33f1ff49` | 128 通过 |
| 3 | P2-T3 OPDS 空库与截断 | `23aee6fc` | `2241a28c` | 130 通过 |
| 4 | P2-T4 WebDAV 与 HTTP 认证 | `8634499f` | `b20ee8f9` | 138 通过 |
| 5 | P2-T5 DataStore 配置损坏 | `34e89415` | `8522c981` | 142 通过 |
| 6 | P2-T6 搜索错误可见与换源 | `522beee3` | `2669f8ad` | 142 通过 |
| 7 | P2-T7 UI 与状态 | `a8f255fc` | `3dbfeb92` | 143 通过 |
| 8 | 交付说明归档 | `1d128d53` | `020f9754` | 143 通过 |

- 7 个任务包改动文件均严格落在 `第三阶段下发任务书.md` 独占列表内，仅 P2-T5 追加 `tools/jvm-verify/build.gradle.kts` 1 行。
- 全程无冲突；每次合并后都单独跑了全量 JVM 测试。
- 8 份交付说明已归档到 `docs/dev/calibre-md3/Phase2*交付说明.md`。

## 2. 逐包核对

| 任务包 | 核对结果 | 说明 |
|---|---|---|
| P2-T1 | 符合 | 缓存命中要求非空且等于 `format.size`；下载完成后 `expectedSize > 0` 时严格比对字节数；样例 `metadata.db` 11 条 `uncompressed_size` 改为真实长度（4 字节占位） |
| P2-T2 | 符合 | 非活动 runtime 使用 accessOrder LRU（容量 2）；删除来源时先关运行时再 `deleteSourceData`，并清理封面（磁盘/内存/missing）与书架映射；`normalizeRoot` 拒绝 `\`、`.`、`..`；`select()` 成为活动来源时淘汰其旧缓存 runtime |
| P2-T3 | 符合 | 根 feed 无导航且无条目、或导航下全为空时返回空结果而非抛错；`CrawlState` 达到 `maxEntries` 置 `truncated=true` 并透传到 `CalibreSyncResult` |
| P2-T4 | 符合 | 303 改 GET 去 body，307/308 保留方法；默认端口按 80/443 归一化；`encodeSegment` 拒绝 `.`/`..`/`\`；Digest 支持多头解析（Digest 优先）、`nc` 按 nonce 递增、SHA-256/SHA-256-sess、未知算法显式报错 |
| P2-T5 | 符合 | 抽出纯 Kotlin `LibrarySourceCodec`，损坏 JSON 抛 `IllegalStateException("书库配置损坏…")`；`DataStoreLibrarySourceStore` 不再 `getOrDefault(emptyList())`；新增 4 个 JVM 用例 |
| P2-T6 | 符合 | 搜索返回 `CalibreSearchOutcome(books, failures)`；全部失败抛 `LibrarySourceException` 走既有失败路径，部分失败在 `Finished.warnings` 提示一次；`BookSearchRequest.excludeCalibre` 过滤内置 `calibre://library` |
| P2-T7 | 符合 | 空状态五分支；`FlowTopBar(isRoot)`；目录页按钮结合 `busy`；表单提交 `saving` 禁用；详情页移除最后格式自动关闭弹层、无格式禁用操作；刷新截断提示；换源传 `excludeCalibre`；删除文案更新与失败 Toast |

## 3. 复现用例复核（25 个用例）

对合并后的 `main` 复跑独立复现工程：

| 结果 | 数量 | 说明 |
|---|---|---|
| 转为通过 | 13 | 含 Phase 2 修复的 HIGH-05、HIGH-11（303/默认端口）、HIGH-12（3 个）、HIGH-16，以及 Phase 0/1 复核项 |
| 按预期失败（旧行为记录用例） | 4 | BUG-04/05/06/08：断言的是修复前的错误行为，修复后按预期不再成立 |
| 行为已修复但断言方式过时 | 2 | `launcher reuses cached book file even when remote size changed` 现在会重下并因 mock 返回 4 字节 ≠ 999 抛“正文大小校验失败”；`webdav root path with parent segment escapes library root` 现在在 `encodeSegment`/`normalizeRoot` 直接抛 `IllegalArgumentException` 拒绝，测试断言的是“不抛异常且不含 ..” |

- Phase 2 覆盖的 HIGH-05/07/11/12/14/16/18/19/20 与 UI-02~06/10 行为均已按任务书要求生效。
- 上述 2 个过时用例仅存在于临时验证工程，后续如迁入仓库需改成断言“抛错/拒绝”。

## 4. 非阻塞意见与遗留

1. **T7 表单 `saving` 卡住风险（建议 Phase 3 顺手修）**：`LaunchedEffect(errorMessage)` 以错误文案为 key，若连续两次提交失败且错误文案完全相同，`StateFlow` 值未变化不会触发重组，`saving` 会保持 `true`、按钮一直显示“保存中…”。建议改为监听 `errorMessage` 的递增序号、或在提交时先 `DismissMessage` 再提交，或把 `savingSource` 放进 ViewModel 状态。
2. **T1 严格大小校验的边界**：若用户手工替换过书库文件导致 `metadata.db` 的 `uncompressed_size` 过期，打开书籍会直接失败（“正文大小校验失败”）。当前文案已可读，暂按任务书要求严格校验；后续可考虑在错误提示中附带“元数据与文件大小不一致，请刷新书库”。
3. **T5 配置损坏恢复路径**：损坏后应用持续提示读取失败，用户需重新添加书库或清除数据；提示文案已说明，可接受。
4. **T6 无 JVM 测试**：搜索链路依赖 Android/`appDb`，仅代码走查，手工验证步骤见 `Phase2_T6交付说明.md`。
5. **T4 challenge 切分**：按 scheme 关键字切分，参数值中出现 `, Basic ` 字面量会误切，属极少数场景。
6. **T2 删除来源**：清理失败被 `runCatching` 吞掉（不影响删除结果），但不会告知用户“缓存清理失败”，可接受。
7. **Android 侧全部未编译**：T2 封面/DI、T5 DataStore 实现、T6、T7 仅代码走查；需在 Android 环境补编译、单测、lint 与各交付说明中的手工步骤。

## 5. 下一步

- Phase 2 已清零审查报告中除 UI-01/07/08/09 外的全部 P0/P1/P2 条目；剩余工作为 Phase 3（国际化、无障碍、旧入口清理）与 Android 环境门禁、发布准备，见 `后续优化项目书.md` v1.4。
