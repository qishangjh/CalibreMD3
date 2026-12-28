# Phase 2 P2-T1 交付说明

- 分支：fix/phase2-t1-launcher
- 提交：8029e1226（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/data/source/calibre/CalibreBookLauncher.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/CalibreBookLauncherTest.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/CalibreMetadataReaderTest.kt`
  - `app/src/test/resources/calibre/sample-library/metadata.db`

## 完成项
- 夹具修正：用 Python `sqlite3` 按 `books.path + data.name + 小写 format` 逐条找到真实文件，把 11 条 `data.uncompressed_size` 全部更新为实际文件长度（当前均为 4 字节，含 `Edge/Zero Size/zero.epub` 从 0 改为 4），并 `VACUUM`；逐条校验与文件长度一致。
- `CalibreMetadataReaderTest`：`12_345_678L` 断言改为夹具实际值 `4L`。
- `CalibreBookLauncher.download()`：下载非空校验后恢复严格校验——`expectedSize > 0 && part.length() != expectedSize` 时删除 `.part` 并抛 `IllegalStateException("正文大小校验失败: $relativePath")`，不执行 `renameTo`、不覆盖目标文件；`expectedSize <= 0`（未知大小）仍跳过校验。
- `CalibreBookLauncherTest.book()`：删除按真实文件长度对齐 `format.size` 的临时逻辑，直接使用夹具元数据。
- 原 `tolerates stale metadata size and leaves no part files` 改为 `rejects download whose size differs from metadata and leaves no target or part files`：断言抛异常（含“正文大小校验失败”）、目标文件不存在、无 `.part` 残留。

## 新增/修改测试
- `CalibreBookLauncherTest`：`rejects download whose size differs from metadata and leaves no target or part files`（大小不一致失败、无目标、无 `.part`）
- `CalibreBookLauncherTest`：`skips size check when metadata size is unknown`（`size = 0` 不校验，正常落盘）
- 保留：缓存命中大小一致不重下、不一致重下（`redownloads when cached file size differs from remote format size`）
- 样例库 `CalibreSourceRuntimeFactoryTest`、`WebDavBlobStoreTest` 中经 WebDAV 下载样例书的用例在夹具修正后自然通过

## 验证结果
- tools/jvm-verify（本分支）：126 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 1）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- 夹具文件统一为 4 字节占位内容，仅用于校验大小/存在性；如后续需要真实可解析的 EPUB/PDF 样例需另行准备夹具，与本次校验逻辑无关。
