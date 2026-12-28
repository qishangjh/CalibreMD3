# Phase 2 P2-T4 交付说明

- 分支：fix/phase2-t4-webdav-auth
- 提交：8634499ff（HEAD，共 1 个提交）
- 基线：main @ 1534158bc
- 改动文件（均在独占列表内）：
  - `app/src/main/java/io/legado/app/data/source/calibre/WebDavBlobStore.kt`
  - `app/src/main/java/io/legado/app/data/source/calibre/HttpAuth.kt`
  - `app/src/test/java/io/legado/app/data/source/calibre/webdav/WebDavBlobStoreTest.kt`
  - （`WebDavTestServer.kt`、`OpdsTestServer.kt` 未改动）

## 完成项
- **重定向规则（HIGH-11）**：`WebDavBlobStore.send()` 增加 `redirectRequest(status, method, body)`：303 → `GET` 且 `body = null`；307/308 → 保持原方法与 body；301/302 → 保留原方法（WebDAV 兼容）。`send()` 改为可变 `currentMethod/currentBody` 逐跳传递。
- **默认端口同源**：`sameOrigin()` 规范化端口（http 默认 80、https 默认 443，host 忽略大小写），`https://host` 与 `https://host:443` 视为同源并保留 Authorization；`HttpAuthClient` 同步修复。
- **路径段防御**：`encodeSegment()` 拒绝 `.`、`..` 与含 `\` 的段，抛 `IllegalArgumentException("非法路径段: ...")`，`urlFor()` 经 `encodeSegment` 统一生效；`parseMultiStatus` 路径比较逻辑不变。
- **Digest nc 递增（HIGH-12）**：`HttpAuthClient` 按 nonce 维护 `ConcurrentHashMap<String, AtomicInteger>`，每次生成 header 取递增后的 8 位十六进制 `nc`（`00000001`、`00000002`…），nonce 变化时新 nonce 从 1 开始；`md5Hex` 公开签名不变。
- **多 challenge 解析**：新增 `parseChallenges(values: List<String>)`，按 `Basic|Digest|Negotiate|NTLM|Bearer` scheme 切分（兼容单头逗号拼接与多 `WWW-Authenticate` 头），Digest 优先、Basic 兜底；`get()` 读取全部 `WWW-Authenticate` 头值；`parseChallenge(String?)` 保留并委托。
- **SHA-256**：`buildDigestHeader` 按 `algorithm` 选摘要：`MD5`/`MD5-SESS` 用 MD5、`SHA-256`/`SHA-256-SESS` 用 SHA-256（`-SESS` 逻辑一致），未知算法抛 `LibrarySourceException("不支持的 Digest 算法: ...")`；新增 `sha256Hex`。
- WebDAV 仍只使用 Basic；Digest 仅由 `HttpAuthClient` 用于 OPDS/Content Server。

## 新增/修改测试
- `WebDavBlobStoreTest`：`303 redirect switches PROPFIND to GET without body`（第二次请求 GET、body 为 null）
- `WebDavBlobStoreTest`：`307 redirect keeps method and body`（保持 PROPFIND 与 body）
- `WebDavBlobStoreTest`：`default https port is treated as same origin and keeps authorization`（`https://host` → `https://host:443` 仍带 Authorization）
- `WebDavBlobStoreTest`：`path segments with dot or dotdot are rejected`（`../secret`、`a/../b`、`./x`、`a\b` 抛 IllegalArgumentException 且不发请求）
- `WebDavBlobStoreTest`：`digest nonce count increments for the same nonce`（`nc=00000001` → `nc=00000002`）
- `WebDavBlobStoreTest`：`digest is preferred over basic across multiple challenge headers`（多 `WWW-Authenticate` 头与逗号拼接两种形式均选 Digest）
- `WebDavBlobStoreTest`：`sha256 digest algorithm uses sha256 for response`（用返回的 nc/cnonce 复算 SHA-256 响应值做确定性断言）
- `WebDavBlobStoreTest`：`unsupported digest algorithm fails explicitly`（`SHA-512-256` 抛“不支持的 Digest 算法”）
- 既有 WebDAV Basic、Digest、Range、401/404/500 测试全部通过

## 验证结果
- tools/jvm-verify（本分支）：133 tests，0 failures，0 errors，0 skipped（基线 125 + 新增 8）
- 命令：cd tools/jvm-verify && gradle -g /root/.gradle-jvm-verify test --rerun-tasks --no-daemon
- git diff --check 通过；无 build/、.gradle/、APK、token 等提交
- Android 编译/真机：不涉及

## 风险/遗留
- 303 转 GET 后仍保留原始 extraHeaders（如 Range/Content-Type），对 303 语义无影响；若后续需要更严格可再按方法裁剪。
- `parseChallenges` 按 scheme 关键字切分，challenge 参数值内若出现 `, Basic ` 之类的字面量会被误切，属极少数场景；当前 OPDS/WebDAV 服务端不涉及。
