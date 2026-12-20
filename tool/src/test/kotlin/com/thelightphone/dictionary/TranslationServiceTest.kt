package com.thelightphone.dictionary

import com.thelightphone.dictionary.data.TranslateLanguage
import com.thelightphone.dictionary.data.TranslationService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranslationServiceTest {

    @Test
    fun parseGoogleTranslateSentenceJson() {
        val raw =
            """[[["Wo ist der Bahnhof?","Where is the train station?",null,null,3]],null,"en",null,null,null,null,[]]"""
        val parsed = TranslationService.parseGoogleTranslateJson(raw)
        assertNotNull(parsed)
        assertEquals("Wo ist der Bahnhof?", parsed.translatedText)
        assertEquals("en", parsed.detectedLangCode)
        assertEquals("", parsed.bilingualDetails)
    }

    @Test
    fun parseGoogleTranslateSingleWordWithArticlesAndPos() {
        val raw =
            """[[["Wasser","water",null,null,10]],[["noun",["Wasser"],[["Wasser",["water","aqua"],null,0.45,"das"]],"water",1],["verb",["gießen","wässern"],[["gießen",["pour","water"],null,0.07],["wässern",["water","soak"],null,0.04]],"water",2]],"en"]"""
        val parsed = TranslationService.parseGoogleTranslateJson(raw)
        assertNotNull(parsed)
        assertEquals("Wasser", parsed.translatedText)
        assertTrue(parsed.bilingualDetails.contains("noun: das Wasser"), "Should include German article: ${parsed.bilingualDetails}")
        assertTrue(parsed.bilingualDetails.contains("verb: gießen, wässern"), "Should include verb alternatives: ${parsed.bilingualDetails}")
    }

    @Test
    fun parseMyMemoryFallbackJsonAndRejectWarnings() {
        val ok = """{"responseData":{"translatedText":"¿Dónde está la estación?"},"responseStatus":200}"""
        val parsed = TranslationService.parseMyMemoryJson(ok)
        assertNotNull(parsed)
        assertEquals("¿Dónde está la estación?", parsed.translatedText)

        val quotaWarning = """{"responseData":{"translatedText":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS"},"responseStatus":200}"""
        assertNull(TranslationService.parseMyMemoryJson(quotaWarning))
    }

    @Test
    fun parseWiktionaryTsvLineBuildsBothForwardAndReverseEntries() {
        val germanLine =
            "Bahnhof|Bahnhöfe|Bahnhofes|Bahnhofs\t<i>noun</i><br><ol><li>train station</li></ol>"
        val parsedDe = TranslationService.parseWiktionaryTsvLine("de", germanLine)

        // Forward (de-en) includes lemma and inflected forms with diacritic folding
        assertTrue(parsedDe.forward.any { it.langPair == "de-en" && it.lookupKey == "bahnhof" && it.definition.contains("train station") })
        assertTrue(parsedDe.forward.any { it.langPair == "de-en" && it.foldedKey == "bahnhofe" && it.definition.contains("Bahnhof") })

        // Reverse (en-de) maps "train station" -> "Bahnhof"
        assertTrue(parsedDe.reverse.any { it.langPair == "en-de" && it.lookupKey == "train station" && it.definition == "Bahnhof" })

        val spanishLine =
            "estación|estaciones\t<i>noun</i><br><ol><li>(transport) station</li><li>season (of the year)</li></ol>"
        val parsedEs = TranslationService.parseWiktionaryTsvLine("es", spanishLine)
        assertTrue(parsedEs.forward.any { it.foldedKey == "estacion" && it.definition.contains("station") })
        assertTrue(parsedEs.reverse.any { it.langPair == "en-es" && it.lookupKey == "station" && it.definition == "estación" })
        assertTrue(parsedEs.reverse.any { it.langPair == "en-es" && it.lookupKey == "season" && it.definition == "estación" })
    }

    @Test
    fun parseFreeDictTeiXmlExtractsForwardAndReverse() {
        val tei = """
            <TEI><text><body>
              <entry>
                <form><orth>trein</orth></form>
                <gramGrp><pos>n</pos></gramGrp>
                <sense><cit type="trans"><quote>train</quote></cit></sense>
              </entry>
            </body></text></TEI>
        """.trimIndent()
        val entries = TranslationService.parseFreeDictTeiXml(tei, "nl-en", alsoPopulateReverseKey = "en-nl")
        assertTrue(entries.any { it.langPair == "nl-en" && it.lookupKey == "trein" && it.definition == "train" })
        assertTrue(entries.any { it.langPair == "en-nl" && it.lookupKey == "train" && it.definition == "trein" })
    }

    @Test
    fun foldDiacriticsAndSingleWordDetection() {
        assertEquals("strasse", TranslationService.foldDiacritics("Straße"))
        assertEquals("estacion", TranslationService.foldDiacritics("Estación"))
        assertEquals("bahnhofe", TranslationService.foldDiacritics("Bahnhöfe"))

        assertTrue(TranslationService.isSingleWordQuery("Bahnhof"))
        assertTrue(TranslationService.isSingleWordQuery("train station"))
        assertFalse(TranslationService.isSingleWordQuery("Where is the train station?"))
        assertFalse(TranslationService.isSingleWordQuery("Hello, how are you"))
    }

    @Test
    fun languageCatalogContainsVerifiedDownloadablePacks() {
        val packs = TranslateLanguage.downloadablePacks
        assertTrue(TranslateLanguage.GERMAN in packs)
        assertTrue(TranslateLanguage.SPANISH in packs)
        assertTrue(TranslateLanguage.FRENCH in packs)
        assertTrue(TranslateLanguage.DUTCH in packs)
        assertFalse(TranslateLanguage.ENGLISH in packs)
    }
}
