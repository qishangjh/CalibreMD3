# Phase 1 P1-T2 交付说明

- 分支：fix/phase1-t2-opds
- 提交：f1e1e6d47（HEAD，共 1 个提交）
- 基线：main @ b5f9c4cec（任务书标注 050bc461，实际领取时最新 origin/main 为 b5f9c4cec）
- 改动文件：
  - `app/src/main/java/io/legado/app/data/source/calibre/opds/OpdsFeed.kt`
  - `app/src/main/java/io/legado/app/data/source/calibre/opds/OpdsLibraryGateway.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/opds/OpdsFeedParserTest.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/opds/OpdsLibraryGatewayTest.kt`
  - 均在 P1-T2 独占列表内

## 完成项
- BUG-09 评分尺度：`parseRating(raw, tenPoint)` 中 `★` 文本仍按星数；`meta name="calibre:rating"` 与 content 的 `RATING:` / `评分:` 行按 10 分制映射 `((value + 1) / 2).toInt().coerceIn(0, 5)`（0→0、2→1、4→2、6→3、8→4、10→5）；通用 `meta name="rating"` 按 5 分制 `toInt().coerceIn(0, 5)`；不再用 `<=5` 判断尺度。
- HIGH-13 格式白名单：`opdsFormatOf(link)` 改为返回 `String?`，只识别 `EPUB/PDF/MOBI/AZW3/TXT/HTML/CBZ/CBR/FB2/RTF/DOCX`；未知 MIME / `application/octet-stream` 先按 URL 推断（`/get/epub/123` 或白名单扩展名），仍无法识别返回 null；不再生成 `FILE`、`OCTETSTREAM` 或任意 MIME 拼接串。
- 网关 `toBook` 用 `mapNotNull` 丢弃无法识别格式的 acquisition 链接，保留 `distinctBy { format to relativePath }`；无任何可识别格式的书籍条目仍保留但 `formats` 为空。

## 新增/修改测试
- `OpdsFeedParserTest`：`rating scale distinguishes calibre ten-point values and generic five-point meta`（2/4/6/8/10 → 1/2/3/4/5；RATING: 4 → 2；评分：8 → 4；通用 rating=4 → 4）
- `OpdsFeedParserTest`：`format whitelist rejects unknown mime and falls back to url inference only`（EPUB/octet-stream+扩展名/get 路径识别，无扩展名与未知 MIME 返回 null，结果无 FILE/OCTETSTREAM）
- `OpdsLibraryGatewayTest`：`gateway keeps only whitelisted formats and retains books without formats`（混合格式书仅保留 EPUB/MOBI/PDF；无可用格式书 formats 为空；facets 无 FILE/OCTETSTREAM）

## 验证结果
- tools/jvm-verify（本分支）：111 tests，0 failures，0 errors，0 skipped（基线 108 + 新增 3）
- 合并集成分支 `integration/phase1` 全量：125 tests，0 failures，0 errors，0 skipped
- 命令：`cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- `opdsFormatOf` 签名由 `String` 变为 `String?`，仓库内调用点仅 `OpdsLibraryGateway.toBook` 与两个 OPDS 测试，均已在独占文件内同步修正。
