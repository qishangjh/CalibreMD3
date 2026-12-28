# Phase 0 交付说明

- 分支：`fix/phase0-p0-hardening`（已推送到 `origin`）
- 提交：`9172f3d39`（HEAD，共 6 个按任务包拆分的提交）
- 基线：`main` @ `c9d3de590`（任务书基线 `d89f6fc1` 之后仅多出「新增第一阶段下发任务书」文档提交，代码无差异）

### 提交列表

| 提交          | 任务                                                  |
| ----------- | --------------------------------------------------- |
| `ed60e901f` | T1 BUG-04 / HIGH-04：reader 租约与 withRuntime 来源切换并发安全 |
| `d7aa30229` | T2 BUG-05 / BUG-10：仓库与 OPDS 网关透传认证异常                |
| `c00ab85b2` | T3 BUG-06：OneDrive 预签名 401 重试改为秒级等待                 |
| `9652a026b` | T4 BUG-08：format 校验与缓存路径安全                          |
| `b53c96bab` | T5 HIGH-02 / HIGH-03：分页状态复位与添加书库动作取消                |
| `9172f3d39` | T6 HIGH-01：全局搜索先切来源再打开详情                            |

## 完成项

- **T1 BUG-04 / HIGH-04**：`CalibreLibraryRepository` 引入 reader 租约槽，`books()/facets()/findBook()/cover()/currentBookCount()` 查询前获取租约、结束后释放；`commitSnapshot()` 与 `close()` 将旧 reader 标记退役，仅当引用归零时在锁外关闭，SQL 全程不持状态锁。`LibrarySourceRuntime` 增加幂等租约（`tryAcquire/release/close`），`CalibreSourceManager.withRuntime()` 在互斥锁内一次性解析与 `sourceId` 对应的运行时并持有租约，非活动来源临时运行时仍在 `finally` 关闭；`select()` 切换时旧运行时等租约释放后再关闭。
  - 测试：`CalibreLibraryRepositoryTest` 新增 `concurrent query survives snapshot swap without closed database`（20 轮并发查询+快照切换）、`close waits for in-flight query before closing reader`、`old reader is closed after snapshot swap when idle`；`CalibreSourceManagerTest` 新增 `withRuntime keeps active runtime leased across select and closes after block`、`withRuntime on non-active source creates temporary runtime and closes it`。
- **T2 BUG-05 / BUG-10**：`CalibreLibraryRepository.refreshLocked()` 与 `OpdsLibraryGateway.refresh()` 在通用 `catch (t: Throwable)` 之前先透传 `OneDriveAuthRequiredException` / `SourceAuthRequiredException`（并清理临时文件），普通网络/解析/HTTP 5xx 仍转换为 `CalibreSyncResult(error = ...)` 且保留旧快照。
  - 测试：`CalibreLibraryRepositoryTest` 新增 `refresh propagates OneDrive auth exception instead of returning error result`、`refresh propagates source auth exception instead of returning error result`、`refresh still converts ordinary failures into sync error result`；`OpdsLibraryGatewayTest` 新增 `refresh propagates auth failures but keeps server errors as sync error`，并更新原 digest 错误密码用例改为断言抛出 `SourceAuthRequiredException`。
- **T3 BUG-06**：`OneDriveBlobStore.open()` 预签名下载 401/403 分支改为 `retries++` 后仅在还会继续重试时 `sleep(1)`（秒级），最后一次失败不再休眠；429 退避逻辑未改。
  - 测试：`OneDriveBlobStoreTest` 新增 `presigned 401 retries once with second-based delay and throws auth error`（断言 `sleeps == listOf(1L)` 且不出现 500）、`presigned 401 then success sleeps once and returns content`。
- **T4 BUG-08**：`CalibreMetadataReader` 增加 `isValidFormatToken`（`^[A-Za-z0-9_]{1,16}$`），解析 `data.format` 时丢弃非法格式，facets 与 `filter.format` 同步过滤，兼容 `ORIGINAL_EPUB` 等带下划线格式；`CalibreBookLauncher.prepare()` 二次校验格式 token，并用 `canonicalFile` 确认目标路径位于 `cacheDir/calibre/books/<bookId>/` 内，非法时抛 `IllegalArgumentException("非法格式: ...")`，不触发下载。
  - 测试：`CalibreMetadataReaderTest` 新增 `invalid format token is dropped while valid underscore format is kept`；`CalibreBookLauncherTest` 新增 `rejects unsafe format token without creating files outside book cache`、`downloads and imports valid format token`。
- **T5 HIGH-02 / HIGH-03**：`CalibreViewModel` 新增 `loadMoreJob` 与 `cancelLoadMore()`，`selectSource/removeSource/refresh/doRefresh/scheduleQueryLoad/loadFirstPage/launchFirstPage` 统一取消在途分页并复位 `loadingMore=false`；`loadMore()` 的 `finally` 在同代次内释放 `loadingMoreClaim` 并复位状态，避免覆盖新分页。`LibraryAddViewModel` 新增 `actionJob` 与 `actionGeneration`，`runWebDav`（测试分支）、`runCatalog`（测试/连接）、`confirmFolder` 全部保存为可取消 Job；`resetAll/cancelAuth/backToPicker/openSource` 统一取消并递增代次；保存来源前与写 `_uiState` 前检查 `ensureActive()` 与代次/页面，取消后不再添加来源、不写 `addedId`/`errorMessage`。
  - 手工验证步骤（本环境无 Android SDK/设备，**未实际执行**，供验收时按步骤验证）：
    1. 准备 >80 本书的书库，滚动到底部触发加载更多；
    2. 加载圈出现时立即切换来源 / 下拉刷新 / 删除当前来源；
    3. 新列表加载完成后确认底部无残留加载圈，可再次触底加载下一页；
    4. 反复 5 次无卡死、无重复书籍；
    5. 在 WebDAV / Content Server / OPDS 表单点“测试连接”或“连接”后立即返回/关闭，等待超过 30 秒确认来源列表未新增；
    6. 重新打开添加书库页确认无自动跳转、无上次错误/`addedId` 残留；正常流程仍可成功添加。
- **T6 HIGH-01**：`CalibreScreen.kt` 去掉 `SelectSource` 的 `embedded` 限制，`requestedSourceId` 存在且目标来源在 `state.sources` 中、与当前 active 不一致（含 active 为 null）时发送 `SelectSource`；目标来源不存在时不重复切换；自动打开详情的 `LaunchedEffect` 等待来源就绪且 `state.activeSourceId == requestedSourceId` 后仅触发一次 `OpenBookById`；embedded 模式子书库切换行为保持。
  - 手工验证步骤（本环境无 Android SDK/设备，**未实际执行**，供验收时按步骤验证）：
    1. 添加 A、B 两个书库并停留在 A；
    2. 全局搜索只存在于 B 的书名/作者并点击结果，应自动切到 B 并打开详情，关闭详情返回正常；
    3. 当前已在 B 时点击 B 的书直接打开详情，不重复切换；
    4. 书库 Tab 顶栏切换 A/B 子书库仍正常；
    5. 目标来源被删除后从旧搜索结果进入不循环、不卡死。

### 验证结果

- `tools/jvm-verify`：**108 tests，0 failures，0 errors，0 skipped**（基线 94 + 新增 14，12 个测试类）
  - 新增分布：`CalibreLibraryRepositoryTest` +6、`CalibreSourceManagerTest` +2、`OneDriveBlobStoreTest` +2、`OpdsLibraryGatewayTest` +1、`CalibreMetadataReaderTest` +1、`CalibreBookLauncherTest` +2
- 命令：`cd tools/jvm-verify && gradle -g "$HOME/.gradle-jvm-verify" test --rerun-tasks --no-daemon`
- `git diff --check` 通过；无 `build/`、`.gradle/`、APK、token 等提交
- Android 编译/真机：本环境无 Android SDK，未执行（符合本阶段约定）；T5/T6 仅做代码走查

### 风险/遗留

- T5/T6 改动位于 Android/Compose 模块，`tools/jvm-verify` 不编译这两个文件，尚未经过 Kotlin/Android 编译器与真机验证；需在具备 Android SDK 的环境补一次编译与手工步骤验证。
- 认证异常透传后，原 `OpdsLibraryGatewayTest` 中“错误密码返回 `CalibreSyncResult.error`”的旧断言已按新语义改为断言抛出 `SourceAuthRequiredException`（行为变更符合 T2 要求）。
- 未修改 `CalibreViewModel.doRefresh()` 的提示文案与 Phase 1 范围外问题。
