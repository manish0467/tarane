package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordLookupTest {
    private fun wordAt(line: String, at: Int) = lyricWordAt(line, at)?.text

    @Test fun picksTheWordUnderTheFinger() {
        val line = "I don't wanna close my eyes"
        assertEquals("don't", wordAt(line, 3))
        assertEquals("wanna", wordAt(line, line.indexOf("wanna") + 2))
        assertEquals("eyes", wordAt(line, line.length))
        assertNull(wordAt("oh , yeah", 3))
    }

    @Test fun trimsPunctuationButKeepsADroppedG() {
        assertEquals("heart", wordAt("(my heart),", 5))
        assertEquals("runnin'", wordAt("keep runnin' on", 7))
        assertEquals("dreams", wordAt("our dreams' end", 6))
        assertEquals("well-known", wordAt("a well-known tune", 4))
        assertNull(wordAt("in 1999 we", 4))
    }

    @Test fun keepsMarksOfOtherScripts() {
        val line = "तेरा प्यार"
        assertEquals("प्यार", wordAt(line, line.indexOf("प्यार") + 1))
    }

    @Test fun choosesTheDictionaryByScript() {
        assertEquals("en", lookupLanguage("heart"))
        assertEquals("hi", lookupLanguage("प्यार"))
        assertEquals("ta", lookupLanguage("காதல்"))
        assertEquals("ko", lookupLanguage("사랑"))
        assertNull(lookupLanguage("123"))
    }

    @Test fun triesTheFormsALyricUses() {
        assertEquals(listOf("baby's", "baby"), lookupCandidates("baby's"))
        assertEquals(listOf("runnin'", "running", "runnin"), lookupCandidates("runnin'"))
        assertEquals(listOf("lovin", "loving"), lookupCandidates("lovin"))
        assertEquals(listOf("in"), lookupCandidates("in"))
    }

    @Test fun readsTheMeaningsOfOneLanguage() {
        val body = """
            {"word":"heart","entries":[
              {"language":{"code":"en"},"partOfSpeech":"noun",
               "pronunciations":[{"type":"enpr","text":"härt"},{"type":"ipa","text":"/hɑːt/"}],
               "senses":[{"definition":"A muscular organ that pumps blood."},{"definition":"Courage."},{"definition":" "}]},
              {"language":{"code":"en"},"partOfSpeech":"verb","pronunciations":[],
               "senses":[{"definition":"To give heart to."}]},
              {"language":{"code":"fr"},"partOfSpeech":"noun","senses":[{"definition":"Not this one."}]}
            ]}
        """.trimIndent()
        val entry = parseEntries(body, "en")!!
        assertEquals("heart", entry.word)
        assertEquals("/hɑːt/", entry.phonetic)
        assertEquals(listOf("noun", "verb"), entry.meanings.map { it.partOfSpeech })
        assertEquals(listOf("A muscular organ that pumps blood.", "Courage."), entry.meanings[0].definitions)
    }

    @Test fun nothingToShowIsNotFound() {
        assertNull(parseEntries("""{"word":"zzx","entries":[]}""", "en"))
    }
}
