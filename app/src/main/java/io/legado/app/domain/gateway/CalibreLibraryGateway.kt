package io.legado.app.domain.gateway

import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreSyncResult

/** 书库页唯一入口；UI/ViewModel 只经此 Gateway 访问元数据。 */
interface CalibreLibraryGateway : MetadataProvider {
    suspend fun refresh(): CalibreSyncResult
    suspend fun findBook(bookId: Long): CalibreBook?
}
