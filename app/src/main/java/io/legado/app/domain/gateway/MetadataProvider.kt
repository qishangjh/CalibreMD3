package io.legado.app.domain.gateway

import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibPage

/** 书单与分面来源：文件型来源读 metadata.db，协议型来源走 OPDS/Content Server。 */
interface MetadataProvider {
    suspend fun books(filter: LibFilter): LibPage
    suspend fun facets(): LibFacets
}
