package io.legado.app.domain.gateway

import io.legado.app.data.entities.SearchBook

/** 单个书库搜索失败的信息（来源显示名 + 可读原因）。 */
data class CalibreSearchFailure(
    val sourceName: String,
    val message: String,
)

/** 书库搜索结果：成功来源的条目 + 失败来源列表（部分失败不阻塞其它书库）。 */
data class CalibreSearchOutcome(
    val books: List<SearchBook>,
    val failures: List<CalibreSearchFailure> = emptyList(),
)

/** 搜索用例调用：在 Calibre 书库中按关键字检索，返回可直接并入搜索结果的条目与失败信息。 */
interface CalibreBookSearchProvider {
    suspend fun search(keyword: String): CalibreSearchOutcome
}
