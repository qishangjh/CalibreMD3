# Phase 0 交付审查意见

| 项 | 内容 |
|---|---|
| 审查对象 | `fix/phase0-p0-hardening` @ `9172f3d3`（基线 `main` @ `c9d3de59`，6 个提交） |
| 审查日期 | 2026-12-28 |
| 审查结论 | **通过，已合并** |
| 合并提交 | `050bc461`（`main` 已推送到 `origin`） |
| 验证环境 | 独立工作树 + 仓库 `tools/jvm-verify`（JDK 20）；无 Android SDK/设备 |

---

## 一、逐项核对

| 任务包 | 提交 | 实现要点 | 审查结论 |
|---|---|---|---|
| T1 BUG-04 / HIGH-04 | `ed60e901` | `CalibreLibraryRepository` 引入 `ReaderSlot` 引用计数：查询 `withReader` 持租约，`commitSnapshot/close` 退役旧槽，引用归零后在锁外关闭；`LibrarySourceRuntime` 增加幂等租约（`tryAcquire/release/close`）；`CalibreSourceManager.withRuntime` 在互斥锁内解析目标运行时并持租约 | 通过。SQL 不持状态锁，关闭延迟逻辑正确；所有 `++loadGeneration` 入口均调用 `cancelLoadMore` |
| T2 BUG-05 / BUG-10 | `d7aa3022` | 仓库与 OPDS 网关在通用 `catch (Throwable)` 前透传 `OneDriveAuthRequiredException` / `SourceAuthRequiredException`，临时文件照常清理；普通错误仍转 `CalibreSyncResult.error` 并保留旧快照 | 通过。异常层级与 catch 顺序正确 |
| T3 BUG-06 | `c00ab85b` | 预签名下载 401/403 改为 `retries++` 后仅当 `retries <= 1` 时 `sleep(1)`（秒），最后一次失败不再等待 | 通过。`sleep` 参数由 `[500, 500]` 变为 `[1]` |
| T4 BUG-08 | `9652a026` | `CalibreMetadataReader` 增加 `isValidFormatToken`（`^[A-Za-z0-9_]{1,16}$`），解析/facets/筛选同步过滤；`CalibreBookLauncher.prepare` 二次校验并用 `canonicalFile` 确认目标位于 `calibre/books/<bookId>/` 内 | 通过。兼容 `ORIGINAL_EPUB`；恶意 format 在解析阶段丢弃、启动器阶段抛 `IllegalArgumentException` 且不触发下载 |
| T5 HIGH-02 / HIGH-03 | `b53c96ba` | `CalibreViewModel` 新增 `loadMoreJob` 与 `cancelLoadMore()`，所有作废分页入口统一取消并复位 `loadingMore`；`LibraryAddViewModel` 新增 `actionJob`/`actionGeneration`，测试/连接/保存动作可取消且旧协程不再写状态或保存来源 | 通过（代码走查，未编译/未真机） |
| T6 HIGH-01 | `9172f3d3` | `CalibreScreen` 去掉 `SelectSource` 的 `embedded` 限制，按 `state.sources`/`activeSourceId` 判断；自动打开详情等待目标来源就绪后只触发一次 | 通过（代码走查，未编译/未真机） |

## 二、验证记录

1. **分支自带测试**（工作树内执行 `tools/jvm-verify`）：
   - `108 tests, 0 failures, 0 errors, 0 skipped`（12 个测试类）。
   - 合并到 `main` 后再次执行：`BUILD SUCCESSFUL`。
2. **审查复现用例回归**（临时工程 `repro.CalibreBugReproTest` + `repro.HighBugReproTest`，对分支代码运行）：
   - 已确认修复（行为按期望翻转）：
     - BUG-04：并发查询 + 快照切换不再抛 `SQLiteDatabase closed`（原复现用例的 `assertNotNull(error)` 失败，说明无异常）。
     - BUG-05：`refresh()` 直接抛出 `OneDriveAuthRequiredException`，不再返回 `error` 结果。
     - BUG-06：`sleep` 参数为 `[1]`（原为 `[500, 500]`）。
     - BUG-08：`/../../../escape` 被拒绝，`escapedFileExists=false`。
     - BUG-10：OPDS 网关刷新认证失败抛出 `SourceAuthRequiredException`（用例转为通过）。
     - HIGH-04：`withRuntime` 的 block 执行期间 `select()` 不再提前关闭 runtime（用例转为通过）。
   - 仍失败（属于后续阶段范围，符合预期）：BUG-01/02/03/07/09/11/12、HIGH-05/08/10/11/12/13/16。

## 三、非阻塞意见与后续注意事项

1. **`withRuntime` 持锁创建临时运行时**：`factory.create` 现在在 `mutex` 内执行，当前实现无网络请求，影响可忽略；后续若工厂初始化变重，应改为锁内取配置快照、锁外创建。
2. **重建分支忽略 `tryAcquire()` 返回值**：`CalibreSourceManager.kt:59-61` 重建后未检查结果，当前新对象必然成功；建议后续加注释或断言，避免未来误改。
3. **`activeRuntime()` 不带租约**：`CalibreViewModel.doRefresh`/`prepareBook` 仍直接用 `activeRuntime()`，切换来源时可能让在途刷新/下载返回 `closedResult` 或失败（reader 租约保证不崩溃）。建议在 Phase 1 T5 中评估给 `activeRuntime()` 加租约或取消在途任务。
4. **Android 文件未编译**：`CalibreScreen.kt`、`CalibreViewModel.kt`、`LibraryAddViewModel.kt` 未被 `tools/jvm-verify` 编译，需在 Android 环境补 `:app:compileAppCoreDebugKotlin` 与交付说明中的手工步骤。
5. **测试小瑕疵**：`CalibreLibraryRepositoryTest.kt:615-616` 有两个多余 `!!` 的编译警告，不影响功能。
6. **`loadMore` 约定**：`finally` 仅在 `gen == loadGeneration` 时释放抢占标记，依赖“所有递增 `loadGeneration` 的入口都先调用 `cancelLoadMore()`”。当前 5 处入口均已遵守，后续新增入口需保持该约定。

## 四、遗留风险（转入 Phase 1/2）

- **HIGH-09**：Phase 0 T6 已让 `CalibreScreen` 在 `active == null` 时也发送 `SelectSource`，预计覆盖首次添加书库场景；仍需 Android 真机验证，Phase 1 T5 负责回归确认并补兜底。
- **HIGH-20**：全局搜索来源级错误仍被吞，调整到 Phase 2 的 UI 批次处理（需改搜索页错误展示，无 Android 环境无法验证）。
- **HIGH-05/07/08/10/11/12/13/14/16**、BUG-01/02/03/07/09/11/12：按第二阶段任务书执行。
- **HIGH-06**：Phase 1 T4 处理，涉及导入文件名与保存目录回退，需产品确认“未设置保存目录时直接报错”的交互（任务书已按此要求编写）。
