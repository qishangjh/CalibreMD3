# Phase 1 P1-T1 交付说明

- 分支：fix/phase1-t1-sql
- 提交：92dcd2758（HEAD，共 1 个提交）
- 基线：main @ b5f9c4cec（任务书标注 050bc461，实际领取时最新 origin/main 为 b5f9c4cec，仅多一条文档归档提交）
- 改动文件：
  - `app/src/main/java/io/legado/app/data/source/calibre/CalibreMetadataReader.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/CalibreMetadataReaderTest.kt`
  - 均在 P1-T1 独占列表内

## 完成项
- BUG-01 系列排序：`LibSort.SERIES` 通过相关子查询取系列名，排序键为“无系列排最后 → 系列名 COLLATE NOCASE → COALESCE(series_index,0) → b.id”；升/降序都保证同一系列连续、无系列不穿插，其他排序保持不变。
- BUG-02 分面精确匹配：author / series / tag / publisher 改为 `= ? COLLATE NOCASE`（作者仍是“任一作者完全相等”），仅搜索框 query 保留 LIKE 子串匹配。
- BUG-03 多词查询：query 按空白拆 token（去重、最多 8 个），token 间 AND；单 token 在书名/作者/系列/标签/出版社/简介中跨字段 OR 匹配，使用 `LIKE ... ESCAPE '\'` 并转义 `%`、`_`、`\`。
- BUG-12 语言大小写：筛选改为 `LOWER(lg.lang_code) = LOWER(?)`，facets 返回的语言值可直接作为筛选值命中。

## 新增/修改测试
- `CalibreMetadataReaderTest`：`series sort keeps same series contiguous and puts books without series last`（升序 `[Alpha#1, Alpha#2, Beta#1, 三体#1, 无系列]`，降序同系列连续且无系列仍最后）
- `CalibreMetadataReaderTest`：`facet filters match exact values ignoring case instead of substrings`（作者“李”不命中“李明”，标签“科幻”不命中“科幻小说”，大小写不敏感）
- `CalibreMetadataReaderTest`：`multi-word query requires every token and treats wildcard characters literally`（“三体 刘慈欣”命中《三体》，多空格/大小写等价，`%`/`_` 按普通字符处理）
- `CalibreMetadataReaderTest`：`language filter matches facets output regardless of case`（`lang_code='ENG'` 时 facets 返回 ENG 且大小写筛选均命中）

## 验证结果
- tools/jvm-verify（本分支）：112 tests，0 failures，0 errors，0 skipped（基线 108 + 新增 4）
- 合并集成分支 `integration/phase1` 全量：125 tests，0 failures，0 errors，0 skipped
- 命令：`cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- 无
