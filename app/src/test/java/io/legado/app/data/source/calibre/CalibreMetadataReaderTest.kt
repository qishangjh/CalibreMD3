package io.legado.app.data.source.calibre

import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager

class CalibreMetadataReaderTest {

    @get:Rule val temp = TemporaryFolder()

    private val sampleRoot = testResource("calibre/sample-library")
    private fun readerOf(root: File = sampleRoot) =
        CalibreMetadataReader(JdbcCalibreQueryRunner(File(root, "metadata.db").absolutePath))

    /** 复制样例库到临时目录并执行 SQL，避免污染只读夹具。 */
    private fun copyDb(vararg sql: String): File {
        val dir = temp.newFolder()
        val db = File(sampleRoot, "metadata.db").copyTo(File(dir, "metadata.db"))
        if (sql.isNotEmpty()) {
            DriverManager.getConnection("jdbc:sqlite:${db.absolutePath}").use { conn ->
                conn.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } }
            }
        }
        return db
    }

    private fun readerOfDb(db: File) =
        CalibreMetadataReader(JdbcCalibreQueryRunner(db.absolutePath))

    /** 记录实际下发的 SQL，用于断言缓存是否生效。 */
    private class CountingQueryRunner(private val delegate: CalibreQueryRunner) : CalibreQueryRunner {
        val sqls = mutableListOf<String>()

        override fun query(sql: String, args: List<Any?>): CalibreResultSet {
            sqls += sql
            return delegate.query(sql, args)
        }

        override fun close() = delegate.close()
    }

    @Test
    fun `schema discovery and full field mapping`() = readerOf().use { reader ->
        assertTrue(reader.tables().containsAll(listOf("books", "authors", "data", "ratings")))
        assertTrue(reader.columns("books").contains("publisher"))

        val book = reader.findBook(1)!!
        assertEquals("三体", book.title)
        assertEquals(listOf("刘慈欣", "姚海军"), book.authors)
        assertEquals("三体三部曲", book.series)
        assertEquals(1.0, book.seriesIndex, 0.0001)
        assertEquals(listOf("科幻", "硬科幻"), book.tags)
        assertEquals("重庆出版社", book.publisher)
        assertEquals(listOf("zho"), book.languages)
        assertEquals(5, book.rating)
        assertTrue(book.intro.contains("三体") && book.intro.contains("文明发现了地球"))
        assertFalse(book.intro.contains("<"))
        assertTrue(book.hasCover)
        assertEquals("Liu Cixin/Three Body (1)/cover.jpg", book.coverPath)
        assertEquals("Liu Cixin/Three Body (1)", book.path)
        assertEquals(3, book.formats.size)
        assertEquals("EPUB", book.formats.first().format)
        assertEquals("Liu Cixin/Three Body (1)/三体.epub", book.formats.first().relativePath)
        assertEquals(12_345_678L, book.formats.first().size)
        assertTrue(File(sampleRoot, book.formats.first().relativePath).isFile)
        assertTrue(File(sampleRoot, book.coverPath!!).isFile)
    }

    @Test
    fun `sql pushdown search filter sort and pagination`() = readerOf().use { reader ->
        assertEquals(8, reader.queryBooks(LibFilter()).total)
        assertEquals(setOf(1L, 2L, 3L), reader.queryBooks(LibFilter(query = "三体")).books.map { it.id }.toSet())
        assertEquals(listOf(2L), reader.queryBooks(LibFilter(query = "宇宙社会学")).books.map { it.id })
        assertEquals(setOf(1L, 2L, 3L), reader.queryBooks(LibFilter(author = "刘慈欣")).books.map { it.id }.toSet())
        assertEquals(listOf(3L, 2L, 1L), reader.queryBooks(
            LibFilter(series = "三体三部曲", sort = LibSort.SERIES, descending = true),
        ).books.map { it.id })
        assertEquals(setOf(1L, 2L, 3L), reader.queryBooks(LibFilter(tag = "科幻")).books.map { it.id }.toSet())
        assertEquals(setOf(1L, 2L, 3L), reader.queryBooks(LibFilter(publisher = "重庆出版社")).books.map { it.id }.toSet())
        assertEquals(setOf(1L, 2L, 7L), reader.queryBooks(LibFilter(format = "pdf")).books.map { it.id }.toSet())
        assertEquals(listOf(5L), reader.queryBooks(LibFilter(language = "eng")).books.map { it.id })
        assertEquals(setOf(1L, 3L), reader.queryBooks(LibFilter(minStars = 5)).books.map { it.id }.toSet())

        val page = reader.queryBooks(LibFilter(sort = LibSort.TIMESTAMP, offset = 1, limit = 2))
        assertEquals(8, page.total)
        assertEquals(listOf(2L, 3L), page.books.map { it.id })

        val facets = reader.facets()
        assertTrue(facets.authors.containsAll(listOf("刘慈欣", "Jane Austen", "O'Neil")))
        assertTrue(facets.series.contains("三体三部曲"))
        assertTrue(facets.tags.containsAll(listOf("科幻", "硬科幻")))
        assertTrue(facets.publishers.containsAll(listOf("重庆出版社", "Penguin")))
        assertTrue(facets.formats.containsAll(listOf("EPUB", "MOBI", "PDF", "TXT")))
        assertTrue(facets.languages.containsAll(listOf("zho", "eng")))
    }

    @Test
    fun `user input is bound as sql parameter`() = readerOf().use { reader ->
        val result = reader.queryBooks(LibFilter(query = "SQL'; DROP TABLE books; --"))
        assertEquals(listOf(7L), result.books.map { it.id })
        assertEquals(8, reader.queryBooks(LibFilter()).total)
    }

    @Test
    fun `intro is stripped and truncated to 5000 chars`() = readerOf().use { reader ->
        val book = reader.findBook(6)!!
        assertEquals(5000, book.intro.length)
        assertFalse(book.intro.contains("<"))
        assertFalse(book.intro.contains("&"))
    }

    @Test
    fun `missing columns degrade without crash`() {
        readerOf(testResource("calibre/minimal-library")).use { reader ->
            assertTrue(reader.tables().contains("books"))
            assertFalse(reader.tables().contains("data"))
            val book = reader.findBook(11)!!
            assertEquals("精简库之书", book.title)
            assertEquals("Legacy/Book", book.path)
            assertEquals(listOf("老作者"), book.authors)
            assertTrue(book.formats.isEmpty())
            assertTrue(book.tags.isEmpty())
            assertNull(book.coverPath)
            assertEquals(1, reader.queryBooks(LibFilter()).total)
            assertEquals(0, reader.queryBooks(LibFilter(query = "精简", tag = "科幻")).total)
            assertEquals(0, reader.queryBooks(LibFilter(minStars = 3)).total)
        }
    }

    @Test
    fun `facets are computed once per reader`() {
        val counting = CountingQueryRunner(JdbcCalibreQueryRunner(File(sampleRoot, "metadata.db").absolutePath))
        CalibreMetadataReader(counting).use { reader ->
            reader.queryBooks(LibFilter(limit = 2))
            reader.queryBooks(LibFilter(limit = 2, offset = 2))
            reader.facets()
            assertEquals("facets 应只计算一次", 6, counting.sqls.count { it.contains("SELECT DISTINCT") })
        }
    }

    @Test
    fun `pagination reuses cached total per filter`() {
        val counting = CountingQueryRunner(JdbcCalibreQueryRunner(File(sampleRoot, "metadata.db").absolutePath))
        CalibreMetadataReader(counting).use { reader ->
            reader.queryBooks(LibFilter(limit = 2, offset = 0))
            reader.queryBooks(LibFilter(limit = 2, offset = 2))
            assertEquals("同筛选翻页只 COUNT 一次", 1, counting.sqls.count { it.contains("COUNT(*)") })

            reader.queryBooks(LibFilter(query = "三体", limit = 2))
            assertEquals("换搜索词重新 COUNT", 2, counting.sqls.count { it.contains("COUNT(*)") })

            reader.queryBooks(LibFilter(limit = 2, offset = 2, sort = LibSort.SERIES, descending = true))
            assertEquals("换排序/分页不应重新 COUNT", 2, counting.sqls.count { it.contains("COUNT(*)") })
        }
    }

    @Test
    fun `coverPath lookup returns path only when has_cover`() {
        readerOf().use { reader ->
            assertEquals("Liu Cixin/Three Body (1)/cover.jpg", reader.coverPath(1))
            assertNull(reader.coverPath(4))
            assertNull(reader.coverPath(9999))
        }
        readerOf(testResource("calibre/minimal-library")).use { reader ->
            assertNull(reader.coverPath(11))
        }
    }

    @Test
    fun `readonly queries do not create wal or shm`() {
        val db = File(sampleRoot, "metadata.db")
        val before = db.readBytes().contentHashCode()
        readerOf().use { reader ->
            reader.queryBooks(LibFilter(limit = 8))
            reader.facets()
        }
        assertFalse(File(sampleRoot, "metadata.db-wal").exists())
        assertFalse(File(sampleRoot, "metadata.db-shm").exists())
        assertEquals(before, db.readBytes().contentHashCode())
    }

    @Test
    fun `invalid format token is dropped while valid underscore format is kept`() {
        val dir = temp.newFolder()
        val db = File(sampleRoot, "metadata.db").copyTo(File(dir, "metadata.db"))
        DriverManager.getConnection("jdbc:sqlite:${db.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.executeUpdate("UPDATE data SET format = '/../../../escape' WHERE book = 1 AND format = 'MOBI'")
                st.executeUpdate("UPDATE data SET format = 'ORIGINAL_EPUB' WHERE book = 1 AND format = 'PDF'")
            }
        }
        CalibreMetadataReader(JdbcCalibreQueryRunner(db.absolutePath)).use { reader ->
            val book = reader.findBook(1)!!
            assertEquals(listOf("EPUB", "ORIGINAL_EPUB"), book.formats.map { it.format })
            assertTrue(book.formats.none { it.format.contains('/') || it.format.contains("..") })
            val original = book.formats.first { it.format == "ORIGINAL_EPUB" }
            assertEquals("Liu Cixin/Three Body (1)/三体.original_epub", original.relativePath)
            val facets = reader.facets()
            assertTrue(facets.formats.contains("ORIGINAL_EPUB"))
            assertTrue(facets.formats.none { it.contains('/') || it.contains("..") })
            assertEquals("非法格式筛选不应命中任何书籍", 0, reader.queryBooks(LibFilter(format = "/../../../escape")).total)
        }
    }

    @Test
    fun `series sort keeps same series contiguous and puts books without series last`() {
        val db = copyDb(
            "DELETE FROM books WHERE id IN (6, 7, 8)",
            "DELETE FROM books_series_link WHERE book IN (1, 2, 3, 4)",
            "DELETE FROM series",
            "INSERT INTO series (id, name, sort) VALUES (1, 'Alpha', 'Alpha'), (2, 'Beta', 'Beta'), (3, '三体', '三体')",
            "INSERT INTO books_series_link (book, series) VALUES (1, 1), (2, 1), (3, 2), (4, 3)",
            "UPDATE books SET title = 'Alpha #1', series_index = 1 WHERE id = 1",
            "UPDATE books SET title = 'Alpha #2', series_index = 2 WHERE id = 2",
            "UPDATE books SET title = 'Beta #1', series_index = 1 WHERE id = 3",
            "UPDATE books SET title = '三体 #1', series_index = 1 WHERE id = 4",
            "UPDATE books SET title = '无系列', series_index = 1 WHERE id = 5",
        )
        readerOfDb(db).use { reader ->
            val asc = reader.queryBooks(LibFilter(sort = LibSort.SERIES)).books.map { it.title }
            assertEquals(listOf("Alpha #1", "Alpha #2", "Beta #1", "三体 #1", "无系列"), asc)

            val desc = reader.queryBooks(LibFilter(sort = LibSort.SERIES, descending = true)).books.map { it.title }
            assertEquals(listOf("三体 #1", "Beta #1", "Alpha #2", "Alpha #1", "无系列"), desc)
            assertEquals("无系列始终排最后", "无系列", desc.last())
        }
    }

    @Test
    fun `facet filters match exact values ignoring case instead of substrings`() {
        val db = copyDb(
            "UPDATE books SET title = '李明的书' WHERE id = 6",
            "UPDATE books SET title = '李的书' WHERE id = 7",
            "INSERT INTO authors (id, name, sort) VALUES (100, '李明', '李明'), (101, '李', '李')",
            "DELETE FROM books_authors_link WHERE book IN (6, 7)",
            "INSERT INTO books_authors_link (book, author) VALUES (6, 100), (7, 101)",
            "INSERT INTO tags (id, name) VALUES (100, '科幻小说')",
            "DELETE FROM books_tags_link WHERE book = 6",
            "INSERT INTO books_tags_link (book, tag) VALUES (6, 100)",
        )
        readerOfDb(db).use { reader ->
            assertEquals("作者精确匹配不应命中 李明", listOf(7L), reader.queryBooks(LibFilter(author = "李")).books.map { it.id })
            assertEquals(setOf(1L, 2L, 3L), reader.queryBooks(LibFilter(tag = "科幻")).books.map { it.id }.toSet())
            assertEquals("标签精确匹配 科幻小说", listOf(6L), reader.queryBooks(LibFilter(tag = "科幻小说")).books.map { it.id })
            assertEquals("大小写不敏感", listOf(5L), reader.queryBooks(LibFilter(author = "jane austen")).books.map { it.id })
            assertEquals(listOf(6L), reader.queryBooks(LibFilter(author = "李明")).books.map { it.id })
        }
    }

    @Test
    fun `multi-word query requires every token and treats wildcard characters literally`() {
        readerOf().use { reader ->
            assertEquals(setOf(1L, 2L, 3L), reader.queryBooks(LibFilter(query = "三体 刘慈欣")).books.map { it.id }.toSet())
            assertTrue(reader.queryBooks(LibFilter(query = "三体 刘慈欣")).books.any { it.id == 1L })
            assertEquals(
                "多空格不应影响结果",
                reader.queryBooks(LibFilter(query = "三体 刘慈欣")).books.map { it.id },
                reader.queryBooks(LibFilter(query = "   三体      刘慈欣   ")).books.map { it.id },
            )
            assertEquals("大小写不影响结果", listOf(5L), reader.queryBooks(LibFilter(query = "PRIDE austen")).books.map { it.id })
            assertEquals("多词未全部命中应返回空", emptyList<Long>(), reader.queryBooks(LibFilter(query = "三体 不存在的词")).books.map { it.id })
            assertEquals("% 应按普通字符处理", 0, reader.queryBooks(LibFilter(query = "%")).total)
            assertEquals("_ 应按普通字符处理", 0, reader.queryBooks(LibFilter(query = "_")).total)
        }
    }

    @Test
    fun `language filter matches facets output regardless of case`() {
        val db = copyDb("UPDATE languages SET lang_code = 'ENG' WHERE lang_code = 'eng'")
        readerOfDb(db).use { reader ->
            val facets = reader.facets()
            assertTrue(facets.languages.contains("ENG"))
            val fromFacet = facets.languages.first { it.equals("ENG", ignoreCase = true) }
            assertEquals(listOf(5L), reader.queryBooks(LibFilter(language = fromFacet)).books.map { it.id })
            assertEquals("小写筛选也应命中", listOf(5L), reader.queryBooks(LibFilter(language = "eng")).books.map { it.id })
        }
    }
}
