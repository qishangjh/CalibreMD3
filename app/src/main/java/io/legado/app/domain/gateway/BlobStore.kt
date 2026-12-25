package io.legado.app.domain.gateway

import io.legado.app.domain.model.BlobEntry

/** 平台无关的只读字节源，避免共享契约暴露 JVM InputStream。 */
interface BlobSource {
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
    fun close()
}

/** 封面与正文的按需获取；每个远端协议一个实现，与 MetadataProvider 解耦。 */
interface BlobStore {
    suspend fun list(path: String): List<BlobEntry>
    suspend fun open(path: String, range: LongRange? = null): BlobSource
    suspend fun putBytes(path: String, bytes: ByteArray)
}
