# Phase 1（第二阶段）交付说明 · Git 交付总览

- 仓库：`https://github.com/qishangjh/CalibreMD3.git`（远端 `origin`）
- 基线：`origin/main @ b5f9c4cec`（`docs: 归档 Phase 0 审查意见并下发第二阶段任务书`；任务书标注 `050bc461`，实际领取时 `origin/main` 已前进到 `b5f9c4cec`，仅多一条文档归档提交）
- 工作区状态：`git status --short` 为空，无未提交/未跟踪改动
- 分支推送状态：以下 7 个分支与 `origin` 完全一致（本地 HEAD == 远端 HEAD）

## 1. 分支与提交清单

| 任务包 | 分支 | 提交（HEAD） | 独占文件数 | 本分支测试 | 提交信息 |
| --- | --- | --- | --- | --- | --- |
| P1-T1 | `fix/phase1-t1-sql` | `92dcd2758` | 2 | 112（108+4） | `fix(calibre): make SQL series sort, facet filters and multi-word search exact` |
| P1-T2 | `fix/phase1-t2-opds` | `f1e1e6d47` | 4 | 111（108+3） | `fix(calibre): parse OPDS ratings by scale and whitelist formats` |
| P1-T3 | `fix/phase1-t3-cache` | `1919117a1` | 4 | 112（108+4） | `fix(calibre): validate cached book size and harden OneDrive error paths` |
| P1-T4 | `fix/phase1-t4-import` | `cf6a5476e` | 2 | 108（108+0） | `fix(calibre): unique imported book names and cover temp files` |
| P1-T5 | `fix/phase1-t5-state` | `30209cd48` | 3 | 109（108+1） | `fix(library): retry source init and surface switch/delete failures` |
| P1-T6 | `fix/phase1-t6-token` | `c8f94fddd` | 3 | 113（108+5） | `fix(onedrive): keep refresh token on temporary token errors` |
| 集成 | `integration/phase1` | `718b183a6` | 18（合计） | 125（108+17） | 6 次 `merge --no-ff` 依次合入 |

各任务包均为 **1 个提交**，文件严格落在任务书独占列表内，互不重叠；`fix/phase0-p0-hardening` 为 Phase 0 遗留分支，已合入 `main`，本次未改动。

## 2. 集成分支 `integration/phase1`

- HEAD：`718b183a6`（与 `origin/integration/phase1` 一致）
- 相对 `origin/main`：**+12 提交 / 18 个文件（+797 / -116）**，0 落后
- 合并顺序（`git merge --no-ff`，每次合并后跑全量 `tools/jvm-verify` 并推送）：

| 顺序 | 合并提交 | 合入分支 |
| --- | --- | --- |
| 1 | `dcfa1a3ff` | `fix/phase1-t1-sql` |
| 2 | `2dafbce15` | `fix/phase1-t2-opds` |
| 3 | `87c7900be` | `fix/phase1-t3-cache` |
| 4 | `cc61ad40d` | `fix/phase1-t6-token` |
| 5 | `8000eb76b` | `fix/phase1-t4-import` |
| 6 | `718b183a6` | `fix/phase1-t5-state` |

- 合并期间无冲突（独占文件不重叠），无需人工解冲突。

## 3. 改动文件（18 个）

**生产代码（10）**
- `app/src/main/java/io/legado/app/data/source/calibre/CalibreMetadataReader.kt`（T1）
- `app/src/main/java/io/legado/app/data/source/calibre/opds/OpdsFeed.kt`（T2）
- `app/src/main/java/io/legado/app/data/source/calibre/opds/OpdsLibraryGateway.kt`（T2）
- `app/src/main/java/io/legado/app/data/source/calibre/CalibreBookLauncher.kt`（T3）
- `app/src/main/java/io/legado/app/data/source/calibre/OneDriveBlobStore.kt`（T3）
- `app/src/main/java/io/legado/app/data/source/calibre/AndroidCalibreBookImporter.kt`（T4）
- `app/src/main/java/io/legado/app/feature/calibre/CalibreCoverLoader.kt`（T4）
- `app/src/main/java/io/legado/app/data/repository/CalibreSourceManager.kt`（T5）
- `app/src/main/java/io/legado/app/feature/calibre/CalibreViewModel.kt`（T5）
- `app/src/main/java/io/legado/app/data/source/calibre/OneDriveAuthClient.kt`（T6）

**测试（7 个文件，新增 17 个用例）**
- `CalibreMetadataReaderTest.kt`（+4）
- `OpdsFeedParserTest.kt`（+2）、`OpdsLibraryGatewayTest.kt`（+1）
- `CalibreBookLauncherTest.kt`（+2）、`OneDriveBlobStoreTest.kt`（+2）
- `CalibreSourceManagerTest.kt`（+1）
- `OneDriveAuthClientTest.kt`（新建，+5）

**构建脚本（1）**
- `tools/jvm-verify/build.gradle.kts`（仅测试 include 列表追加 1 行，用于 `OneDriveAuthClientTest`）

## 4. 验证结果（基于 `integration/phase1 @ 718b183a6`）

- `cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`：**125 tests，0 failures，0 errors，0 skipped**
- `git diff --check main...integration/phase1`：通过，无空白错误
- 提交内容自检：无 `build/`、`.gradle/`、APK、token 等敏感/产物文件
- Android 编译/真机：**未执行**（环境无 Android SDK），Android 侧改动仅代码走查；T4/T5 的手工验证步骤已写入各自交付说明

## 5. 合并到 main 的步骤（集成人执行）

```bash
git fetch origin
git checkout main
git reset --hard origin/main          # 或 git pull --ff-only
git merge --no-ff integration/phase1 -m "merge: Phase 1 (P1-T1..T6)"
cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
cd - && git push origin main
```

- 也可在 GitHub 上直接对 `integration/phase1 → main` 提 PR；`gh` 在当前环境未登录，需网页操作或用 token 登录后执行 `gh pr create --base main --head integration/phase1`。
- 合并后按需清理已合入分支（远端分支删除需集成人权限）：

```bash
git branch -d fix/phase1-t1-sql fix/phase1-t2-opds fix/phase1-t3-cache \
  fix/phase1-t4-import fix/phase1-t5-state fix/phase1-t6-token
git push origin --delete fix/phase1-t1-sql fix/phase1-t2-opds fix/phase1-t3-cache \
  fix/phase1-t4-import fix/phase1-t5-state fix/phase1-t6-token
```

> 说明：以上清理命令为建议，未执行；保留分支也不影响 `main`。

## 6. 各任务包交付说明（本地 `/workspace`，未入仓库）

- `Phase0交付说明.md`
- `Phase1_T1交付说明.md` / `Phase1_T2交付说明.md` / `Phase1_T3交付说明.md`
- `Phase1_T4交付说明.md` / `Phase1_T5交付说明.md` / `Phase1_T6交付说明.md`

## 7. 风险 / 遗留

1. **Android 侧未编译验证**：T4（`AndroidCalibreBookImporter`、`CalibreCoverLoader`）、T5（`CalibreViewModel`）依赖 Android SDK，需在 Android 环境补编译与手工步骤。
2. **夹具尺寸不一致**（T3）：`calibre/sample-library/metadata.db` 的 `uncompressed_size` 为示意值，下载后长度校验目前采取容忍策略；建议后续统一修正夹具后再收紧为失败。
3. **限流异常类型**（T6）：429 统一抛 `OneDriveRemoteException(429, …)`，如需专门识别限流可后续细分。
