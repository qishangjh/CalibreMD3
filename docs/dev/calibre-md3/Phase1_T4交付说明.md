# Phase 1 P1-T4 交付说明

- 分支：fix/phase1-t4-import
- 提交：cf6a5476e（HEAD，共 1 个提交）
- 基线：main @ b5f9c4cec（任务书标注 050bc461，实际领取时最新 origin/main 为 b5f9c4cec）
- 改动文件：
  - `app/src/main/java/io/legado/app/data/source/calibre/AndroidCalibreBookImporter.kt`
  - `app/src/main/java/io/legado/app/feature/calibre/CalibreCoverLoader.kt`
  - 均在 P1-T4 独占列表内

## 完成项
- HIGH-06 唯一导入文件名：`import(path)` 从缓存路径解析 `<bookId>` 与来源目录段（`sources/<sourceId>/calibre/books/<bookId>/...`），对来源段取 SHA-256 前 8 位十六进制，保存名改为 `c<hash>_<bookId>_<原文件名>`；未改 `CalibreBookImporter` 接口签名。
- HIGH-06 不再静默回退缓存：移除 `getOrNull()` 与 `Uri.fromFile(cache)` 回退；`LocalBook.saveBookFile` 抛异常时统一包装为 `IllegalStateException("保存书籍文件失败，请先在「设置 → 高级 → 书籍保存位置」设置保存目录，或检查存储权限", cause)`，由 `CalibreViewModel.handleBookFailure` 展示 message。
- HIGH-10.3 封面临时文件唯一化：`CalibreCoverLoader.save()` 使用 `file.name + "." + UUID + ".tmp"`（保持 `.tmp` 结尾继续被 `CoverDiskCache.trimIfNeeded` 跳过），`renameTo` 失败回退 `copyTo + delete`，异常时删除临时文件；并按 `file.absolutePath` 哈希分片加 32 把互斥锁避免同 key 并发写。

## 新增/修改测试
- 本包不改 JVM 测试文件；现有 108 个测试保持通过。

## 验证结果
- tools/jvm-verify（本分支）：108 tests，0 failures，0 errors，0 skipped（基线 108 + 新增 0）
- 合并集成分支 `integration/phase1` 全量：125 tests，0 failures，0 errors，0 skipped
- 命令：`cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：**未执行**（环境无 Android SDK）；手工验证步骤见下

## 手工验证步骤（未执行）
1. 分别从两个不同书库导入同名同格式的两本书，确认本地书架出现两条记录且正文内容各自正确、互不覆盖（保存目录中文件名形如 `c<hash>_<bookId>_三体.epub`）。
2. 未设置“设置 → 高级 → 书籍保存位置”时点击“加入书架”，确认出现“保存书籍文件失败，请先在「设置 → 高级 → 书籍保存位置」设置保存目录，或检查存储权限”之类可读提示，书架不新增指向缓存目录的记录。
3. 设置保存位置后再次导入成功，正文可正常打开。
4. 快速滚动书库列表同时打开同一本书详情，确认封面正常显示，封面缓存目录无残留 `.tmp` 文件。

## 风险/遗留
- 本环境无 Android SDK，Android 侧改动仅代码走查，未编译/真机验证；需后续在 Android 环境补编译与上述手工步骤。
