# Phase 1 P1-T6 交付说明

- 分支：fix/phase1-t6-token
- 提交：c8f94fddd（HEAD，共 1 个提交）
- 基线：main @ b5f9c4cec（任务书标注 050bc461，实际领取时最新 origin/main 为 b5f9c4cec）
- 改动文件：
  - `app/src/main/java/io/legado/app/data/source/calibre/OneDriveAuthClient.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/onedrive/OneDriveAuthClientTest.kt`（新建）
  - `tools/jvm-verify/build.gradle.kts`（仅测试 include 列表追加 1 行）
  - 均在 P1-T6 独占列表内

## 完成项
- HIGH-08：`OneDriveAuthClient.refresh()` 仅在 HTTP 400/401/403 且 error 属于授权错误（invalid_grant / invalid_client / unauthorized_client / invalid_request / access_denied / invalid_scope / unsupported_grant_type；401/403 无 error 字段也视为授权失败）时抛 `OneDriveAuthRequiredException`，`currentToken()` 仍只在该异常时 `store.clear()`。
- 临时错误：429、5xx、非 JSON/解析失败改为抛 `OneDriveRemoteException(status, "令牌刷新失败: HTTP $status")`，不抛认证异常、不清空令牌；网络异常由传输层 IOException 向上抛，同样不触发 clear。
- 200 成功路径保持：保存新 token，`refreshToken` 缺失时沿用旧 refreshToken，`expiresAtEpochMs = now + expires_in * 1000`。

## 新增/修改测试
- `OneDriveAuthClientTest`：`temporary 503 html keeps refresh token instead of clearing it`（503 HTML → OneDriveRemoteException(503)，store.load() 非空且 refreshToken 保留）
- `OneDriveAuthClientTest`：`429 keeps refresh token and surfaces retryable error`（429 → OneDriveRemoteException(429)，令牌保留）
- `OneDriveAuthClientTest`：`400 invalid_grant clears stored token and throws auth required`（invalid_grant → OneDriveAuthRequiredException，store.load() 为 null）
- `OneDriveAuthClientTest`：`successful refresh saves new token with correct expiry`（新 access/refresh 保存成功，expiresAtEpochMs 正确）
- `OneDriveAuthClientTest`：`successful refresh without new refresh token keeps old one`（无 refresh_token 时沿用旧值，过期时间正确）

## 验证结果
- tools/jvm-verify（本分支）：113 tests，0 failures，0 errors，0 skipped（基线 108 + 新增 5）
- 合并集成分支 `integration/phase1` 全量：125 tests，0 failures，0 errors，0 skipped
- 命令：`cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon`
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- 429 统一抛 `OneDriveRemoteException(429, ...)`（任务书允许 Remote 或 RateLimit 二选一）；调用方若需专门识别限流，可后续按异常类型细分。
