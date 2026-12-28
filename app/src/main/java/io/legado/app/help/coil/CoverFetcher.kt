package io.legado.app.help.coil

import android.util.Base64
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.help.glide.progress.ProgressUrlTag
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.isWifiConnect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import splitties.init.appCtx
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** 响应前缀十六进制，用于诊断非图片/错误页响应（最多 12 字节） */
private fun hexHead(bytes: ByteArray, n: Int = 12): String =
    bytes.take(n).joinToString(" ") { "%02x".format(it) }

class CoverFetcher(
    private val url: String,
    private val options: Options,
    private val callFactory: Call.Factory,
    private val loadOnlyWifi: Boolean,
) : Fetcher {

    companion object {
        /** Tag applied to cover requests so [cacheControlInterceptor] can identify them. */
        val COVER_REQUEST_TAG = Unit

        private const val FAIL_CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes

        /** URL -> failure timestamp. Prevents infinite retries for permanently broken URLs. */
        private val failCache = ConcurrentHashMap<String, Long>()

        fun isFailed(url: String): Boolean {
            val ts = failCache[url] ?: return false
            if (System.currentTimeMillis() - ts > FAIL_CACHE_TTL_MS) {
                failCache.remove(url)
                return false
            }
            return true
        }

        fun markFailed(url: String) {
            failCache[url] = System.currentTimeMillis()
        }

        fun clearFailure(url: String) {
            failCache.remove(url)
        }

        fun clearFailCache() {
            failCache.clear()
        }
    }

    override suspend fun fetch(): FetchResult {
        val source = options.extras[CoverExtras.Source]
        val isManga = options.extras[CoverExtras.Manga] == true
        val mangaBook = options.extras[CoverExtras.MangaBookUrl]
            ?.let { bookUrl -> withContext(Dispatchers.IO) { appDb.bookDao.getBook(bookUrl) } }

        if (url.startsWith("data:", true)) {
            val base64Data = url.substringAfter("base64,", "")
            if (base64Data.isEmpty()) {
                throw IOException("Invalid data URI")
            }
            val bytes = Base64.decode(base64Data, Base64.DEFAULT)
            return SourceFetchResult(
                source = ImageSource(
                    source = Buffer().write(bytes),
                    fileSystem = options.fileSystem
                ),
                mimeType = null,
                dataSource = DataSource.MEMORY
            )
        }

        // ===== 本地优先：持久化封面文件缓存 =====
        // 键为【原始封面地址】（由 CoverInterceptor 携带），书架与详情页共享；
        // 链接带动态 token 的书源重启后也能命中。
        val originalUrl = options.extras[CoverExtras.OriginalUrl] ?: url
        // 仅“书”维度请求（书架/详情页等带 bookUrl）写入持久缓存；
        // 发现页/搜索页/首页模块的临时封面不传 bookUrl，不落盘，
        // 缓存体积只与书架藏书量成正比。
        val bookUrl = options.extras[CoverExtras.BookUrl]

        val requestHeaders = options.extras[CoverExtras.Headers]
        // 进度回报键：用书源规则改写前的原始地址，与阅读页持有的 imageUrl 一致
        val progressUrl = options.extras[CoverExtras.OriginalUrl] ?: url
        // 无需书源二次解密时可以把响应流直接交给解码器边下边解，
        // 省掉“整张图先落一份 ByteArray”这一步（高画质大图时这就是转圈等很久的主因）
        val canStream = isManga && ImageUtils.skipDecode(source, !isManga)
        var streamedSource: ImageSource? = null

        // ===== 第二级：OkHttp HTTP 缓存（FORCE_CACHE 只读缓存，miss 返回 504，不碰网络）=====
        // 注意：WiFi 限制与失败冷却不能挡在本地缓存读取之前，
        // 否则某个 URL 一次失败后 5 分钟内连本地已有缓存都会被强制置灰。
        var rawBytes: ByteArray? = null
        var cachedDecodedBytes: ByteArray? = null
        var fromCache = false
        var httpContentType: String? = null
        AppLog.put("封面开始 url=${url.take(160)} manga=$isManga source=${source?.getTag()} bookUrl=$bookUrl")
        try {
            withContext(Dispatchers.IO) {
                val cacheRequest = Request.Builder()
                    .url(url)
                    .tag(io.legado.app.data.entities.BaseSource::class.java, source)
                    .tag(ProgressUrlTag::class.java, ProgressUrlTag(progressUrl))
                    .apply { requestHeaders?.forEach { (key, value) -> addHeader(key, value) } }
                    .cacheControl(CacheControl.FORCE_CACHE)
                    .build()
                val cacheResponse = callFactory.newCall(cacheRequest).execute()
                if (cacheResponse.isSuccessful) {
                    val bytes = cacheResponse.body.use { it.bytes() }
                    // 旧版本可能把防盗链 HTML/JSON 错误页按 30 天写进 HTTP 缓存，
                    // 且 FORCE_CACHE/带 maxAge 的请求会一直命中这份坏数据。命中后先校验：
                    // 不是有效图片就丢弃，按缓存 miss 走网络，让新响应覆盖坏条目。
                    val decoded = decodeCoverBytes(url, bytes, isManga, source, mangaBook)
                    if (decoded != null && isLikelyCoverImage(decoded)) {
                        cachedDecodedBytes = decoded
                        rawBytes = bytes
                        fromCache = true
                    } else {
                        AppLog.put(
                            "封面缓存无效已丢弃 url=$url source=${source?.getTag()} " +
                                "len=${bytes.size} decoded=${decoded?.size} head=${hexHead(decoded ?: bytes)}"
                        )
                    }
                } else {
                    cacheResponse.close()
                    // 缓存 miss，下面再走网络
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // HTTP 缓存读取异常（如缓存损坏），降级走网络
        }

        // ===== 第三级：本地全部 miss（或缓存内容已失效），才允许请求网络 =====
        if (rawBytes == null) {
            if (loadOnlyWifi && !appCtx.isWifiConnect) {
                throw IOException("WiFi not available, loadOnlyWifi enabled")
            }

            if (isFailed(url)) {
                AppLog.put("封面冷却中跳过 url=$url source=${source?.getTag()}")
                throw IOException("URL previously failed, skipping: $url")
            }

            rawBytes = try {
                withContext(Dispatchers.IO) {
                    val networkRequest = Request.Builder()
                        .url(url)
                        .tag(io.legado.app.data.entities.BaseSource::class.java, source)
                        .tag(ProgressUrlTag::class.java, ProgressUrlTag(progressUrl))
                        .apply { requestHeaders?.forEach { (key, value) -> addHeader(key, value) } }
                        .tag(COVER_REQUEST_TAG)
                        // 缓存已在上面显式读过并校验；这里用 noCache 强制跳过 HTTP 缓存直取网络，
                        // 否则旧版写入的坏条目（响应头带 30 天 max-age 且仍新鲜）会被
                        // CacheInterceptor 直接返回，导致即使走“网络分支”也永远拿不到新图。
                        // 拿到新图后由 CacheInterceptor 写回，覆盖掉旧条目。
                        .cacheControl(CacheControl.Builder().noCache().build())
                        .build()
                    val networkResponse = callFactory.newCall(networkRequest).execute()
                    val body = networkResponse.body
                    if (!networkResponse.isSuccessful) {
                        AppLog.put(
                            "封面HTTP失败 url=$url source=${source?.getTag()} " +
                                "code=${networkResponse.code} ct=${networkResponse.header("Content-Type")}"
                        )
                        body.close()
                        throw IOException("HTTP ${networkResponse.code}")
                    }
                    httpContentType = networkResponse.header("Content-Type")
                    if (canStream) {
                        streamedSource = ImageSource(
                            source = body.source(),
                            fileSystem = options.fileSystem,
                        )
                        null
                    } else {
                        body.use { it.bytes() }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("封面请求失败 url=$url source=${source?.getTag()}: ${e.message}")
                markFailed(url)
                // 网络彻底失败（断网/源挂）时回退到本书别名缓存：
                // 只要这本书曾经成功加载过封面，弱网/断网下仍显示上次缓存的封面，而不是灰图。
                fallbackCachedCover(bookUrl, isManga, options)?.let { return it }
                throw e
            }
        }

        // 流式分支：字节直接由解码器消费，这里只负责收尾，不再落 ByteArray。
        streamedSource?.let { stream ->
            clearFailure(url)
            AppLog.put("封面流式完成 url=${url.take(120)}")
            return SourceFetchResult(
                source = stream,
                mimeType = null,
                dataSource = DataSource.NETWORK,
            )
        }

        // 到这里必定已拿到字节（本地缓存/OkHttp 缓存/网络三选一，否则已抛出）。
        // 缓存分支在上面已解码校验过，直接复用，避免同一份字节解两次。
        val decodedBytes = cachedDecodedBytes ?: run {
            val fetchedBytes = rawBytes ?: throw IOException("封面数据为空: $url")
            withContext(Dispatchers.IO) {
                decodeCoverBytes(url, fetchedBytes, isManga, source, mangaBook)
            } ?: run {
                AppLog.put(
                    "封面解密失败 url=$url source=${source?.getTag()} " +
                        "ct=$httpContentType len=${fetchedBytes.size} head=${hexHead(fetchedBytes)}"
                )
                throw IOException("图片解密失败")
            }
        }

        // 防盗链页面/JSON 错误页可能以 200 返回，不能当成封面写入持久缓存，
        // 否则书架与详情页会永久命中同一份坏文件（即使之后书源恢复也只显示灰图）。
        // 与网络失败路径一致：进入 5 分钟冷却，并回退到本书上次成功缓存的封面。
        if (!isLikelyCoverImage(decodedBytes)) {
            AppLog.put(
                "封面非图片 url=$url source=${source?.getTag()} ct=$httpContentType " +
                    "len=${decodedBytes.size} head=${hexHead(decodedBytes)}"
            )
            val invalid = IOException("封面响应不是有效图片: $url")
            markFailed(url)
            fallbackCachedCover(bookUrl, isManga, options)?.let { return it }
            throw invalid
        }

        clearFailure(url)
        // 网络/OkHttp 缓存/解密完成后，按原始 URL 精确键 + bookUrl 别名键双写持久缓存：
        // 下次冷启动由 CoverInterceptor 快速路径直接命中；书源刷新换了带 token 的新链接时，
        // 书架靠别名键也能秒出旧图。仅书维度请求（bookUrl 非空）写入。
        if (!isManga && bookUrl != null) {
            withContext(Dispatchers.IO) { CoverFileCache.write(originalUrl, decodedBytes, bookUrl) }
        }
        AppLog.put("封面完成 url=${url.take(120)} len=${decodedBytes.size} fromCache=$fromCache")
        return SourceFetchResult(
            source = ImageSource(
                source = Buffer().write(decodedBytes),
                fileSystem = options.fileSystem
            ),
            mimeType = null,
            dataSource = if (fromCache) DataSource.DISK else DataSource.NETWORK
        )
    }

    /** 按书源封面解密规则还原图片字节；书源未配置解密规则时原样返回 */
    private fun decodeCoverBytes(
        url: String,
        bytes: ByteArray,
        isManga: Boolean,
        source: io.legado.app.data.entities.BaseSource?,
        mangaBook: io.legado.app.data.entities.Book?,
    ): ByteArray? {
        if (ImageUtils.skipDecode(source, !isManga)) return bytes
        return if (isManga) {
            ImageUtils.decode(url, bytes, false, source, mangaBook)
        } else {
            ImageUtils.decode(url, bytes, true, source)
        }
    }

    /** 网络失败或响应非图片时，回退到本书别名指向的上次成功封面；无可用旧封面返回 null */
    private suspend fun fallbackCachedCover(
        bookUrl: String?,
        isManga: Boolean,
        options: Options,
    ): SourceFetchResult? {
        if (isManga || bookUrl == null) return null
        val stale = withContext(Dispatchers.IO) {
            CoverFileCache.readByBookUrl(bookUrl)?.let { f ->
                try {
                    if (f.length() in 1..20L * 1024 * 1024) f.readBytes() else null
                } catch (ex: Exception) {
                    null
                }
            }
        }
        return stale?.let { bytes ->
            SourceFetchResult(
                source = ImageSource(
                    source = Buffer().write(bytes),
                    fileSystem = options.fileSystem
                ),
                mimeType = null,
                dataSource = DataSource.DISK
            )
        }
    }

    class Factory(
        private val okHttpClient: OkHttpClient,
        private val okHttpClientManga: OkHttpClient,
    ) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val scheme = data.scheme
            if (scheme != "http" && scheme != "https" && scheme != "data") return null

            val isManga = options.extras[CoverExtras.Manga] == true
            val loadOnlyWifi = options.extras[CoverExtras.LoadOnlyWifi] == true
            val client = if (isManga) okHttpClientManga else okHttpClient

            return CoverFetcher(data.toString(), options, client, loadOnlyWifi)
        }
    }
}
