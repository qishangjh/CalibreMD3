package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.BlobEntry

/** 给任意 BlobStore 加一个库目录前缀，使 rootPath 逻辑与具体协议解耦。 */
class PrefixedBlobStore(
    private val delegate: BlobStore,
    prefix: String,
) : BlobStore {

    private val prefix: String = prefix.trim().trim('/')

    private fun full(path: String): String {
        val clean = path.trim().trimStart('/')
        return when {
            prefix.isEmpty() -> clean
            clean.isEmpty() -> prefix
            else -> "$prefix/$clean"
        }
    }

    override suspend fun list(path: String): List<BlobEntry> = delegate.list(full(path))

    override suspend fun open(path: String, range: LongRange?): BlobSource = delegate.open(full(path), range)

    override suspend fun putBytes(path: String, bytes: ByteArray) = delegate.putBytes(full(path), bytes)
}
