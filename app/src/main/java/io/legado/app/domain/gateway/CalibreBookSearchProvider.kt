package io.legado.app.domain.gateway

import io.legado.app.data.entities.SearchBook

/** 搜索用例调用：在 Calibre 书库中按关键字检索，返回可直接并入搜索结果的条目。 */
interface CalibreBookSearchProvider {
    suspend fun search(keyword: String): List<SearchBook>
}
