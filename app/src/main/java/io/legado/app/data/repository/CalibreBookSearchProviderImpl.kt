package io.legado.app.data.repository

import io.legado.app.constant.BookType
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.source.calibre.CalibreSearchSource
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.OneDriveRemoteException
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.data.source.calibre.WebDavRemoteException
import io.legado.app.data.source.calibre.opds.OpdsRemoteException
import io.legado.app.domain.gateway.CalibreBookSearchProvider
import io.legado.app.domain.gateway.CalibreSearchFailure
import io.legado.app.domain.gateway.CalibreSearchOutcome
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * 在当前已添加的全部 Calibre 书库中按关键字检索（书名/作者/系列/标签），
 * 每条结果以 `书库 · 来源名` 标明出处，bookUrl 为 calibre://<sourceId>/<bookId>。
 * 单个书库失败不会被静默吞掉：失败来源与可读原因随结果一起返回，供上层提示用户。
 */
class CalibreBookSearchProviderImpl(
    private val sources: CalibreSourceManager,
) : CalibreBookSearchProvider {

    override suspend fun search(keyword: String): CalibreSearchOutcome = withContext(Dispatchers.IO) {
        val key = keyword.trim()
        if (key.isEmpty()) return@withContext CalibreSearchOutcome(emptyList())
        try {
            sources.init()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // init 失败时下面拿到的是空来源列表，按无结果处理
        }
        val configs = sources.sources.value
        if (configs.isEmpty()) return@withContext CalibreSearchOutcome(emptyList())
        // 多个书库并行查询；每个库优先用磁盘/内存快照，没有快照才刷新
        val perSource = coroutineScope {
            configs.map { config ->
                async {
                    val out = mutableListOf<SearchBook>()
                    var failure: CalibreSearchFailure? = null
                    try {
                        sources.withRuntime(config.id) { runtime ->
                            val gateway = runtime.gateway
                            val ready = runCatching { gateway.restoreSnapshot() }.getOrDefault(false) ||
                                gateway.isReady()
                            if (!ready) {
                                val refreshed = gateway.refresh()
                                if (refreshed.error != null && !refreshed.usedCachedSnapshot) {
                                    failure = CalibreSearchFailure(
                                        sourceName = config.displayName,
                                        message = refreshed.error!!,
                                    )
                                    return@withRuntime
                                }
                            }
                            val page = gateway.books(
                                LibFilter(query = key, sort = LibSort.TIMESTAMP, descending = true, limit = SEARCH_LIMIT),
                            )
                            page.books.forEach { book ->
                                out += SearchBook(
                                    bookUrl = CalibreSearchSource.bookUrl(config.id, book.id),
                                    origin = CalibreSearchSource.URL,
                                    originName = "${CalibreSearchSource.NAME} · ${config.displayName}",
                                    type = BookType.text,
                                    name = book.title,
                                    author = book.authors.joinToString("、").ifBlank { "未知作者" },
                                    kind = book.tags.joinToString(",").takeIf { it.isNotBlank() },
                                    coverUrl = null,
                                    intro = book.intro.takeIf { it.isNotBlank() },
                                    time = parseTimestamp(book.timestamp),
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        failure = CalibreSearchFailure(
                            sourceName = config.displayName,
                            message = failureMessage(t),
                        )
                    }
                    out to failure
                }
            }.awaitAll()
        }
        CalibreSearchOutcome(
            books = perSource.flatMap { it.first }.distinctBy { it.bookUrl },
            failures = perSource.mapNotNull { it.second },
        )
    }

    private companion object {
        const val SEARCH_LIMIT = 50

        /** 把异常转成用户可读的失败原因：认证类优先，其次保留远端/来源异常消息。 */
        private fun failureMessage(t: Throwable): String = when (t) {
            is OneDriveAuthRequiredException, is SourceAuthRequiredException -> "认证失效，请重新授权"
            is OneDriveRemoteException, is WebDavRemoteException, is OpdsRemoteException,
            is LibrarySourceException -> t.message?.takeIf { it.isNotBlank() } ?: "网络或解析失败"
            else -> "网络或解析失败"
        }

        /** 把 Calibre 的 timestamp（ISO / 空格分隔 / 纯日期）解析为 epoch millis，失败回退当前时间。 */
        private fun parseTimestamp(value: String): Long {
            val s = value.trim()
            if (s.isEmpty()) return System.currentTimeMillis()
            return runCatching { java.time.Instant.parse(s).toEpochMilli() }
                .recoverCatching {
                    java.time.Instant.parse(s.replaceFirst(" ", "T")).toEpochMilli()
                }
                .recoverCatching {
                    java.time.LocalDate.parse(s.take(10))
                        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                }
                .getOrDefault(System.currentTimeMillis())
        }
    }
}
