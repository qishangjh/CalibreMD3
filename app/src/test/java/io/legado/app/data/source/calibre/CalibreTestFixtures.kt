package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.BlobEntry
import java.io.File
import java.io.FileInputStream
import java.sql.DriverManager

/** 仅用于 JVM 单测的只读 JDBC 适配器，与 AndroidCalibreQueryRunner 实现同一契约。 */
class JdbcCalibreQueryRunner(path: String) : CalibreQueryRunner {
    private val connection = DriverManager.getConnection("jdbc:sqlite:$path")

    override fun query(sql: String, args: List<Any?>): CalibreResultSet {
        connection.prepareStatement(sql).use { stmt ->
            args.forEachIndexed { index, value -> stmt.setObject(index + 1, value) }
            stmt.executeQuery().use { rs ->
                val meta = rs.metaData
                val columns = (1..meta.columnCount).map { meta.getColumnName(it) }
                val rows = ArrayList<List<Any?>>()
                while (rs.next()) {
                    rows += columns.mapIndexed { index, _ -> rs.getObject(index + 1) }
                }
                return CalibreResultSet(columns, rows)
            }
        }
    }

    override fun close() {
        connection.close()
    }
}

/** 指向测试资源目录的本地 BlobStore，可注入失败以模拟断网/限流。 */
class FixtureBlobStore(
    private val root: File,
    var fail: Boolean = false,
    var overrideDbBytes: ByteArray? = null,
) : BlobStore {
    override suspend fun list(path: String): List<BlobEntry> =
        File(root, path).listFiles()?.map {
            BlobEntry(it.name, it.isDirectory, it.length())
        }.orEmpty()

    override suspend fun open(path: String, range: LongRange?): BlobSource {
        if (fail) throw IllegalStateException("模拟网络中断")
        overrideDbBytes?.let { bytes ->
            var pos = 0
            return object : BlobSource {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (pos >= bytes.size) return -1
                    val count = minOf(length, bytes.size - pos)
                    System.arraycopy(bytes, pos, buffer, offset, count)
                    pos += count
                    return count
                }
                override fun close() = Unit
            }
        }
        val file = File(root, path)
        if (!file.isFile) throw IllegalStateException("远端文件不存在: $path")
        val input = FileInputStream(file)
        range?.let { input.skip(it.first) }
        return object : BlobSource {
            private var remaining = range?.let { it.last - it.first + 1 } ?: Long.MAX_VALUE
            private var closed = false
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (closed || remaining <= 0) return -1
                val want = minOf(length.toLong(), remaining).toInt()
                val read = input.read(buffer, offset, want)
                if (read > 0) remaining -= read
                return read
            }
            override fun close() {
                closed = true
                input.close()
            }
        }
    }

    override suspend fun putBytes(path: String, bytes: ByteArray) {
        if (fail) throw IllegalStateException("模拟网络中断")
        File(root, path).writeBytes(bytes)
    }
}

fun testResource(name: String): File =
    File(CalibreTestFixtures::class.java.classLoader.getResource(name)?.toURI()
        ?: throw IllegalArgumentException("缺少测试资源: $name"))

private object CalibreTestFixtures
