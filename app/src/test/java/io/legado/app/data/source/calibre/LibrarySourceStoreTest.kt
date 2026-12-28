package io.legado.app.data.source.calibre

import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LibrarySourceStoreTest {

    @Test
    fun `codec round trips all persisted fields`() {
        val sources = listOf(
            LibrarySourceConfig(
                id = "webdav-1",
                displayName = "家里的库",
                type = LibrarySourceType.WEBDAV,
                rootPath = "Calibre/Books",
                baseUrl = "https://dav.example.com/dav",
                username = "alice",
            ),
            LibrarySourceConfig(
                id = "onedrive-2",
                displayName = "OneDrive",
                type = LibrarySourceType.ONEDRIVE,
                rootPath = "Books",
                sharedFolderId = "share-abc",
            ),
            LibrarySourceConfig(
                id = "opds-3",
                displayName = "OPDS",
                type = LibrarySourceType.OPDS,
                baseUrl = "https://books.example.com/opds",
            ),
        )
        val decoded = LibrarySourceCodec.decode(LibrarySourceCodec.encode(sources))
        assertEquals(sources, decoded)
    }

    @Test
    fun `null and blank raw values decode to empty list`() {
        assertTrue(LibrarySourceCodec.decode(null).isEmpty())
        assertTrue(LibrarySourceCodec.decode("").isEmpty())
        assertTrue(LibrarySourceCodec.decode("   ").isEmpty())
        assertEquals("[]", LibrarySourceCodec.encode(emptyList()))
    }

    @Test
    fun `corrupted json fails explicitly instead of returning empty list`() {
        for (raw in listOf("{not-json", """{"id":"x"}""", "[{\"id\":\"x\"}]")) {
            try {
                LibrarySourceCodec.decode(raw)
                fail("损坏配置应抛异常: $raw")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message.orEmpty().contains("配置损坏"))
            }
        }
    }

    @Test
    fun `unknown fields are ignored for forward compatibility`() {
        val raw = """[{"id":"webdav-1","displayName":"库","type":"WEBDAV","rootPath":"a",
            "baseUrl":"https://dav.example.com","username":"u","futureField":123,
            "nested":{"x":true}}]"""
        val decoded = LibrarySourceCodec.decode(raw)
        assertEquals(1, decoded.size)
        val config = decoded.single()
        assertEquals("webdav-1", config.id)
        assertEquals(LibrarySourceType.WEBDAV, config.type)
        assertEquals("a", config.rootPath)
        assertEquals("https://dav.example.com", config.baseUrl)
        assertEquals("u", config.username)
    }
}
