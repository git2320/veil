package app.veil.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test fun regionalLocalesResolveToTheSixSupportedLanguages() {
        for ((input,expected) in mapOf("en-US" to "en","ja-JP" to "ja","ko-KR" to "ko","ru-RU" to "ru",
            "zh-CN" to "zh-Hans","zh-SG" to "zh-Hans","zh-TW" to "zh-Hant","zh-HK" to "zh-Hant","zh-MO" to "zh-Hant")) {
            assertEquals(input,expected,AppLanguage.normalize(input))
        }
    }
    @Test fun explicitChineseScriptsTakePrecedenceOverRegions() {
        assertEquals("zh-Hans",AppLanguage.normalize("zh-Hans-TW"))
        assertEquals("zh-Hant",AppLanguage.normalize("zh-Hant-CN"))
    }
    @Test fun unsupportedLocalesUseTheNextSupportedLocaleOrSystem() {
        assertEquals("ru",AppLanguage.normalize("fr-FR,ru-RU"))
        assertEquals("en",AppLanguage.normalize("de-DE,en-US,zh-TW"))
        assertEquals("",AppLanguage.normalize("de-DE"))
        assertEquals("",AppLanguage.normalize(""))
    }
}
