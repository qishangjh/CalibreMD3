# Phase 2（第三阶段）交付说明 · Git 交付总览

- 仓库：`https://github.com/qishangjh/CalibreMD3.git`（远端 `origin`）
- 基线：`origin/main @ 1534158bc`（`docs: 归档 Phase 1 审查意见并下发第三阶段任务书`；任务书标注 `55eb8954`，实际领取时 `origin/main` 已前进到 `1534158bc`，仅多一条文档提交）
- 工作区状态：`git status --short` 为空；以下 8 个分支与 `origin` 完全一致

## 1. 分支与提交清单

| 任务包 | 分支 | 提交（HEAD） | 本分支测试 | 提交信息 |
| --- | --- | --- | --- | --- |
| P2-T1 | `fix/phase2-t1-launcher` | `8029e1226` | 126（125+1） | `fix(calibre): enforce downloaded book size and align sample fixture sizes` |
| P2-T2 | `fix/phase2-t2-lifecycle` | `fd2801293` | 128（125+3） | `fix(library): cache inactive source runtimes and clean up removed sources` |
| P2-T3 | `fix/phase2-t3-opds` | `23aee6fcd` | 127（125+2） | `fix(calibre): treat empty OPDS library as valid sync and report truncation` |
| P2-T4 | `fix/phase2-t4-webdav-auth` | `8634499ff` | 133（125+8） | `fix(calibre): harden webdav redirects and HTTP digest authentication` |
| P2-T5 | `fix/phase2-t5-datastore` | `34e894153` | 129（125+4） | `fix(library): surface corrupted datastore config instead of dropping sources` |
| P2-T6 | `fix/phase2-t6-search` | `522beee33` | 125（125+0） | `fix(search): surface calibre library search failures and allow excluding calibre source` |
| P2-T7 | `fix/phase2-t7-ui` | `a8f255fce` | 125（125+0） | `fix(calibre): refine add/empty states, save feedback and removal copy` |
| 集成 | `integration/phase2` | `15ff9f60b` | **143**（125+18） | 7 次 `merge --no-ff` 依次合入 |

各任务包均为 1 个提交，文件严格落在任务书「文件所有权矩阵」独占列表内，互不重叠；仅 P2-T5 额外改 `tools/jvm-verify/build.gradle.kts` 1 行（测试 include）。

## 2. 集成分支 `integration/phase2`

- 相对 `origin/main`：**+14 提交 / 32 个文件（+1104 / -129）**，0 落后
- 合并顺序（`git merge --no-ff`）：

| 顺序 | 合并提交 | 合入分支 |
| --- | --- | --- |
| 1 | `119c88ed0` | `fix/phase2-t1-launcher` |
| 2 | `702011956` | `fix/phase2-t2-lifecycle` |
| 3 | `91587e90e` | `fix/phase2-t3-opds` |
| 4 | `eee9882a6` | `fix/phase2-t4-webdav-auth` |
| 5 | `93924242d` | `fix/phase2-t5-datastore` |
| 6 | `8429fbc74` | `fix/phase2-t6-search` |
| 7 | `15ff9f60b` | `fix/phase2-t7-ui` |

- 合并全程无冲突（独占文件不重叠）。

## 3. 改动文件（32 个）

**生产代码（23）**
- `data/source/calibre/CalibreBookLauncher.kt`（T1）
- `data/repository/CalibreSourceManager.kt`、`CalibreSourceRuntime.kt`、`CalibreShelfRepository.kt`、`feature/calibre/CalibreCoverLoader.kt`、`CalibreCoverCache.kt`、`di/calibreModule.kt`（T2）
- `data/source/calibre/opds/OpdsLibraryGateway.kt`、`domain/model/CalibreLibraryModels.kt`（T3）
- `data/source/calibre/WebDavBlobStore.kt`、`HttpAuth.kt`（T4）
- `data/source/calibre/LibrarySourceStore.kt`、`DataStoreLibrarySourceStore.kt`（T5）
- `domain/gateway/CalibreBookSearchProvider.kt`、`data/repository/CalibreBookSearchProviderImpl.kt`、`data/source/calibre/CalibreSearchSource.kt`、`domain/usecase/SearchBooksUseCase.kt`、`ui/book/search/SearchViewModel.kt`（T6）
- `feature/calibre/CalibreScreen.kt`、`CalibreBookDetail.kt`、`CalibreViewModel.kt`、`feature/library/AddLibraryScreen.kt`、`LibraryHomeViewModel.kt`、`LibraryHomeRoute.kt`（T7）

**测试（7 个文件 + 1 夹具，新增 18 个用例）**
- `CalibreBookLauncherTest.kt`（+1）、`CalibreMetadataReaderTest.kt`（改断言）
- `CalibreSourceManagerTest.kt`（+3）
- `OpdsLibraryGatewayTest.kt`（+2）
- `WebDavBlobStoreTest.kt`（+8）
- `LibrarySourceStoreTest.kt`（新建，+4）
- `app/src/test/resources/calibre/sample-library/metadata.db`（11 条 `uncompressed_size` 改为实际文件长度）

**构建脚本（1）**
- `tools/jvm-verify/build.gradle.kts`（测试 include 追加 `LibrarySourceStoreTest.kt` 1 行）

## 4. 验证结果（基于 `integration/phase2 @ 15ff9f60b`）

- `cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`：**143 tests，0 failures，0 errors，0 skipped**（基线 125 + 新增 18）
- `git diff --check origin/main...integration/phase2`：通过
- 提交内容自检：无 `build/`、`.gradle/`、APK、token 等文件
- Android 编译/真机：**未执行**（环境无 Android SDK）；T2 的封面/DI 部分、T5 的 DataStore 实现、T6、T7 仅代码走查，手工验证步骤已写入各自交付说明

## 5. 合并到 main 的步骤（集成人执行）

```bash
git fetch origin
git checkout main && git reset --hard origin/main
git merge --no-ff integration/phase2 -m "merge: Phase 2 (P2-T1..T7)"
cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
cd - && git push origin main
```

- 也可在 GitHub 上对 `integration/phase2 → main` 提 PR。
- 合并后按需清理已合入分支（未执行）：

```bash
git push origin --delete fix/phase2-t1-launcher fix/phase2-t2-lifecycle fix/phase2-t3-opds \
  fix/phase2-t4-webdav-auth fix/phase2-t5-datastore fix/phase2-t6-search fix/phase2-t7-ui
```

## 6. 各任务包交付说明

- `Phase2_T1交付说明.md` ~ `Phase2_T7交付说明.md`（已随本文件归档到 `docs/dev/calibre-md3/`）

## 7. 风险 / 遗留

1. **Android 侧未编译**：T2 封面缓存/DI、T5 `DataStoreLibrarySourceStore`、T6 搜索链路、T7 全部 Compose 改动仅代码走查，需在 Android 环境补 `:app:compileAppCoreDebugKotlin`、单测、lint 与各自交付说明中的手工步骤。
2. **跨包依赖**：T7 使用 T3 的 `CalibreSyncResult.truncated` 与 T6 的 `BookSearchRequest.excludeCalibre`，单独检出 T7 分支时 Android 侧无法编译（JVM 验证不受影响），按队列合并后正常。
3. **T7 表单 saving 为页面本地状态**（未改 `CalibreContract.kt` 以遵守独占文件约束）：保存成功但弹层未关闭的异常路径下按钮会保持禁用直到错误出现或离开页面。
4. **T6 未新增 JVM 测试**（依赖 Android/`appDb`，不在 jvm-verify 编译范围），以代码走查 + 手工步骤验收。
