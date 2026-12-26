package io.legado.app.domain.gateway

import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreSyncResult

/** 书库页唯一入口；UI/ViewModel 只经此 Gateway 访问元数据。 */
interface CalibreLibraryGateway : MetadataProvider {
    suspend fun refresh(): CalibreSyncResult
    suspend fun findBook(bookId: Long): CalibreBook?

    /** 只读封面字节（cover.jpg / OPDS 封面链接）；无封面返回 null，网络/IO 异常向上抛。 */
    suspend fun cover(bookId: Long, coverPath: String? = null): ByteArray? = null

    /** 元数据快照是否已加载（搜索前用于决定是否先 refresh）。 */
    suspend fun isReady(): Boolean = true

    /** 从本地/内存恢复已有快照（不触网）；没有快照返回 false。 */
    suspend fun restoreSnapshot(): Boolean = isReady()
}
