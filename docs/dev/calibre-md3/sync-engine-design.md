# 同步引擎设计（方案 A · 外挂书库域）

> 对应已定决策：**方案 A 外挂书库域** / 一本书多格式 / OneDrive 必须有 / legado 进度与标注**不**写回 Calibre。
> 复用来源：`qishangjh/CalibreMD3`（现有半成品，M0/M1 已完成来源与阅读闭环）+ `qishangjh/Calibre-Cloud-Format-Sync`（Python 同步插件，算法母本）。

## 1. 职责边界

| 层 | 归属 | 说明 |
|---|---|---|
| 书库来源、元数据只读内核、下载 / 导入阅读 | ✅ 复用 CalibreMD3 现有代码 | 不改语义，只在 `CalibreBookLauncher` 前后接镜像目录 |
| 同步引擎（三方比较 / 基线 / 冲突 / 回收站 / 熔断） | 🆕 本次移植 | 纯 Kotlin；规划器与状态库可在 JVM 上直接测 |
| 进度 / 标注 / 书签 | ✅ legado 原生 | **不**写入 Calibre 或远端书库；`legado` 自带 WebDAV 进度同步不受影响 |
| 同步状态 | 🆕 `calibre_sync_state.db`（独立 SQLite，不并入 Room） | 按 `scope = 来源 id` 隔离 |

## 2. 数据模型（口径与插件一致）

- **本地侧** = App 私有目录里的 Calibre 镜像库 `files/calibre-local/<sourceId>/`，按 Calibre 相对路径
  `<author>/<title> (id)/<file>.<fmt>` 存格式文件；只有"被本地镜像/落盘/用户替换过"的文件才参与同步，
  legado 的章节缓存不算。
- **远端侧** = 该来源 `rootPath` 下的库根（`metadata.db` 与格式文件同级）。
- **基线** = 上次成功同步时双端的 size / mtime / etag / sha256，按 `rel_path` 存 `sync_state` 表。
- 单向判定：哈希可用时先比哈希；哈希缺失时用 `size 相等 + mtime 差 < 2s` 作快速未变判定（与插件一致）。
- 一本书多格式：`rel_path` 粒度是**单个格式文件**；`bookId` / `format` 优先取条目的显式值，缺省时从
  `[Calibre-N].EXT` 文件名解析，再退化为扩展名。

## 3. 模块落位

```
domain/model/CalibreSyncModels.kt        方向/策略枚举、SyncFileEntry、BaselineEntry、PlanItem、Summary、Conflict、History
data/source/calibre/sync/SyncPlanner.kt  纯三方比较 + 删除熔断 + 冲突判定（0 IO）
data/source/calibre/sync/SyncSqlDb.kt    状态库 SQL 窄接口（Android SQLite / JVM JDBC）
data/source/calibre/sync/SqlSyncStateStore.kt  状态库（meta / sync_state / conflicts / pending_ops / sync_history）
data/source/calibre/sync/AndroidSyncSqlDb.kt   Android 平台实现（不进 jvm-verify）
data/source/calibre/sync/SyncEngine.kt    ⏳ 执行器（快照 / 计划 / 上传 / 下载 / 导入 / 冲突 / 回收站 / 记基线）
```

`tools/jvm-verify` 是本仓库的纯 JVM 验证工程，新增的纯 Kotlin 文件都会加进 include 列表。

## 4. Python → Kotlin 移植对照

| 插件文件 | 目标 | 状态 |
|---|---|---|
| `models.py` | `CalibreSyncModels.kt` | ✅ |
| `sync_engine.py` `build_plan` / `_apply_delete_protection` / `_resolve_conflict_decision` / 变更判定 | `SyncPlanner.kt` | ✅ 16 用例 |
| `state_store.py` schema + meta / baseline / conflict / history | `SqlSyncStateStore.kt` | ✅ 5 用例（`pending_ops` 表已建，执行器落地时补读写） |
| `sync_engine.py` `run()` / `_snapshot_local` / `_scan_remote` / `_archive_remote` / `_purge_trash` / `_record_conflict` / `_save_synced_baseline` / `resolve_conflict_item` | `SyncEngine.kt` | ⏳ |
| `onedrive.py` Delta / move / delete / 429 退避 | 扩 `OneDriveBlobStore`（当前只有 list/open/put） | ⏳ |
| `webdav.py` PROPFIND etag+mtime / MOVE / DELETE / MKCOL | 扩 `WebDavBlobStore` | ⏳ |
| `scheduler.py` 防抖 / 定时 / 单飞 / 排队补跑 | `SyncScheduler.kt`（协程 Mutex + 可注入时钟；后台保活后续再评估） | ⏳ |
| `ui.py` 五页窗口 + `SchemeConfigDialog` + `BookRulesDialog` | `feature/calibre/sync/*`（Compose MD3，UDF） | ⏳ |

## 5. 与插件的已知差异（移动端）

1. 状态库由「每书库一个文件」简化为「一个文件 + `scope` 列」，隔离语义不变。
2. `PULL_IMPORT`（云端出现本地没有的新书）：手机没有可写的 Calibre DB，改为走 legado 的导入链路把
   格式落到镜像目录 + 书架（`origin = local`），导入成功后写基线；失败则记 `UNMATCHED_REMOTE`。
   `metadata.db` 仍然只读，绝不回写。
3. 删除保护阈值、冲突策略、方向、回收站天数默认值沿用插件（20 个 / 30% / 手动 / 双向 / 30 天）。
4. OneDrive 授权继续复用 `OneDriveDefaults` 的公共 client id（与插件同一套）；`.cfs-trash` 目录名保持一致，
   方便桌面插件与手机共用同一个回收站。
5. 不移植：CaliWeb 备份、任务栏进度（Windows 专属）、S3（插件里也是隐藏状态）。

## 6. 里程碑

| 批次 | 内容 | 验收 |
|---|---|---|
| S1 ✅ | 规划器 + 状态库 + 单测 | `tools/jvm-verify` 73 用例全绿 |
| S2 | `SyncEngine.run` 执行器 + 本地镜像快照 + 冲突 / 回收站 / 熔断 / 历史落库 + 仿真远端单测 | 仿真远端跑通「上传 / 下载 / 冲突 5 策略 / 熔断 / 回收站清理」 |
| S3 | 扩展 `OneDriveBlobStore`、`WebDavBlobStore` 的 sync 能力（etag/mtime、递归列目录、move、delete、OneDrive delta） | 来源单测 + 仿真服务器 |
| S4 | 书库页：多格式选择、镜像落盘、详情页格式切换；同步后导入 legado | 按需下载 → 阅读 → 再次同步基线一致 |
| S5 | UI：同步中心（状态 / 方案 / 冲突 / 任务 / 历史）+ 方案表单 + 单书规则 + 一键同步入口 | Compose UDF + 无直连 DAO/网络 |
| S6 | 调度：防抖 / 定时 / 单飞 / 取消 / 进度通知 | 单飞与取消用例 |
