package io.legado.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ComposeEngineTest {
    @Test
    fun legacyAndUnknownStylesKeepTheMaterialFallback() {
        listOf(
            "material", "Material", "",
            // 已从选择列表移除的历史引擎值（含大小写变体）一律回落 Material
            "miuix", "Miuix", "MIUIX",
            "mochi", "Mochi", "MOCHI",
            "oxygen", "Oxygen", "OXYGEN",
            "unknown", " miuix ",
        ).forEach { value ->
            assertEquals(value, ComposeEngine.Material, ThemeResolver.resolveComposeEngine(value))
        }
    }
}
