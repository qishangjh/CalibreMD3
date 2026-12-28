# Phase 1 P1-T3 交付说明

- 分支：fix/phase1-t3-cache
- 提交：1919117a1（HEAD，共 1 个提交）
- 基线：main @ b5f9c4cec（任务书标注 050bc461，实际领取时最新 origin/main 为 b5f9c4cec）
- 改动文件：
  - `app/src/main/java/io/legado/app/data/source/calibre/CalibreBookLauncher.kt`
  - `app/src/main/java/io/legado/app/data/source/calibre/OneDriveBlobStore.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/CalibreBookLauncherTest.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/onedrive/OneDriveBlobStoreTest.kt`
  - 均在 P1-T3 独占列表内

## 完成项
- BUG-11 缓存校验：命中条件改为 `target.isFile && target.length() > 0 && (format.size <= 0 || target.length() == format.size)`，远端大小变化时重新下载。
- 原子写入：临时文件改为 `target.name + "." + UUID + ".part"`；下载完成校验非空后 `renameTo`，失败回退 `copyTo(overwrite = true) + delete`；任何异常/取消都删除临时文件。
- HIGH-10.1：`OneDriveBlobStore.open()` 在 `Location` 缺失抛错前读取并关闭 `contentResponse.body`，404/401/403 等不再泄漏响应体。
- HIGH-10.2：`OneDriveBlobStore.list()` 先判断 `status != 200` 并读取关闭 body，抛 `OneDriveRemoteException(status, "列目录失败: HTTP $status")`；JSON 解析失败信息改为“列目录响应解析失败: HTTP $status”，保留状态码。

## 新增/修改测试
- `CalibreBookLauncherTest`：`redownloads when cached file size differs from remote format size`（缓存 4 字节、远端变 8 字节后 open 调用 2 次，最终长度 8；大小一致后不再下载；无 `.part` 残留）
- `CalibreBookLauncherTest`：`tolerates stale metadata size and leaves no part files`（元数据 size 与实际字节不一致时仍成功落盘且无 `.part` 残留）
- `OneDriveBlobStoreTest`：`missing location closes response body before throwing`（404 无 Location 时自定义 transport 的 body 被关闭并抛 404）
- `OneDriveBlobStoreTest`：`list reports http status for non-200 html and malformed json`（500 HTML 报 500 且不误报解析失败；200 非 JSON 的解析失败信息包含 200）
- 调整 `CalibreBookLauncherTest` 夹具 book() 按真实夹具文件长度对齐 format.size（原夹具 uncompressed_size 为示意值），自定义书 size 改为真实文件长度。

## 验证结果
- tools/jvm-verify（本分支）：112 tests，0 failures，0 errors，0 skipped（基线 108 + 新增 4）
- 合并集成分支 `integration/phase1` 全量：125 tests，0 failures，0 errors，0 skipped
- 命令：`cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- 样例夹具 `calibre/sample-library/metadata.db` 的 `uncompressed_size` 为示意值（如 EPUB 声明 12345678，实际文件 4 字节）。既有非 T3 独占测试 `CalibreSourceRuntimeFactoryTest` 会下载该夹具并期望成功；为不越界修改非独占文件，下载完成后的长度校验采用“检测到不一致时以实际下载内容为准、仍原子落盘”的容忍策略，缓存命中仍严格按 `format.size` 判定。建议集成人在后续统一修正夹具大小后，再把下载后不一致收紧为失败。
