package io.legado.app.domain.model

import kotlinx.serialization.Serializable

/** Calibre 中单个可下载格式文件，relativePath 相对库根目录。 */
data class CalibreFormat(
    val format: String,
    val name: String,
    val size: Long,
    val relativePath: String,
)

/** 书库领域模型：只含领域值，不泄漏 Context/File/Uri/Room 类型。 */
data class CalibreBook(
    val id: Long,
    val title: String,
    val authors: List<String>,
    val authorSort: String,
    val series: String?,
    val seriesIndex: Double,
    val tags: List<String>,
    val publisher: String?,
    val languages: List<String>,
    val rating: Int,
    val intro: String,
    val formats: List<CalibreFormat>,
    val hasCover: Boolean,
    val coverPath: String?,
    val path: String,
    val timestamp: String,
)

enum class LibSort { TITLE, AUTHOR, TIMESTAMP, SERIES, RATING, SIZE }

/** 筛选条件全部下推到 SQL；query 覆盖书名/作者/系列/标签/简介。 */
data class LibFilter(
    val query: String = "",
    val author: String? = null,
    val series: String? = null,
    val tag: String? = null,
    val publisher: String? = null,
    val format: String? = null,
    val language: String? = null,
    val minStars: Int = 0,
    val sort: LibSort = LibSort.TITLE,
    val descending: Boolean = false,
    val offset: Int = 0,
    val limit: Int = 50,
) {
    init {
        require(offset >= 0) { "offset must be >= 0" }
        require(limit in 1..200) { "limit must be in 1..200" }
    }
}

data class LibFacets(
    val authors: List<String> = emptyList(),
    val series: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val publishers: List<String> = emptyList(),
    val formats: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
)

data class LibPage(
    val books: List<CalibreBook>,
    val total: Int,
    val facets: LibFacets,
)

data class BlobEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val cTag: String? = null,
)

data class SourceCaps(
    val supportsRange: Boolean = false,
    val supportsWrite: Boolean = false,
    val supportsSharedLink: Boolean = false,
    val maxPageSize: Int = 200,
)

data class CalibreSyncResult(
    val updated: Boolean,
    val bookCount: Int,
    val dbHash: String,
    val usedCachedSnapshot: Boolean,
    val error: String? = null,
    /** 抓取达到条目上限被截断时为 true（目前仅 OPDS 协议来源会产生）。 */
    val truncated: Boolean = false,
)

/** 书库来源类型；M1 点亮 ONEDRIVE 与 WEBDAV，其余在后续里程碑接入。 */
@Serializable
enum class LibrarySourceType { ONEDRIVE, WEBDAV, CONTENT_SERVER, OPDS }

/**
 * 一个用户可见的书库来源配置。
 * 密码等敏感信息不落在此模型，按 id 存于 LibrarySecretStore。
 */
@Serializable
data class LibrarySourceConfig(
    val id: String,
    val displayName: String,
    val type: LibrarySourceType,
    val rootPath: String = "",
    val baseUrl: String = "",
    val username: String = "",
    val sharedFolderId: String? = null,
)
