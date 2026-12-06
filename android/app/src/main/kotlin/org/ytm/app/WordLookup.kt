package org.ytm.app

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject

/** What the meaning box shows for one word: its dictionary form, how it's said, and a few meanings. */
internal data class WordEntry(val word: String, val phonetic: String?, val meanings: List<WordMeaning>)

internal data class WordMeaning(val partOfSpeech: String, val definitions: List<String>)

/** How a lookup went. Nothing is thrown. */
internal sealed interface WordLookupResult {
    data class Found(val entry: WordEntry) : WordLookupResult
    /** The dictionary has no entry for the word. */
    data object NotFound : WordLookupResult
    /** No connection, or it timed out. */
    data object Offline : WordLookupResult
    /** Any other answer. */
    data object Failed : WordLookupResult
}

/** One word of a lyric line: where it sits in the line, and the form that's looked up. */
internal data class LyricWord(val start: Int, val end: Int, val text: String) {
    /** Lower case, with a curly apostrophe made straight, as the dictionary expects. */
    val lookupKey: String get() = text.replace('’', '\'').lowercase(Locale.ROOT)
}

/**
 * The word of [text] at character [offset], or null on a space, punctuation or a number.
 * Letters (accents and marks of other scripts included), inner apostrophes and inner hyphens
 * belong to the word, so "don't", "well-known" and "runnin'" stay whole.
 */
internal fun lyricWordAt(text: String, offset: Int): LyricWord? {
    if (text.isEmpty()) return null
    // A press just past a word's last letter still means that word.
    val at = when {
        offset in text.indices && text[offset].isWordChar() -> offset
        offset - 1 in text.indices && text[offset - 1].isLetterOrMark() -> offset - 1
        else -> return null
    }
    var start = at
    while (start > 0 && text[start - 1].isWordChar()) start--
    var end = at + 1
    while (end < text.length && text[end].isWordChar()) end++
    // Joiners count only inside a word, but a dropped "g" ("runnin'") keeps its apostrophe.
    while (start < end && !text[start].isLetterOrMark()) start++
    while (end > start && !text[end - 1].isLetterOrMark() &&
        !(text[end - 1].isApostrophe() && text.substring(start, end - 1).lowercase(Locale.ROOT).endsWith("in"))) end--
    if (start >= end) return null
    val word = text.substring(start, end)
    if (word.none(Char::isLetter)) return null
    return LyricWord(start, end, word)
}

private fun Char.isApostrophe() = this == '\'' || this == '’'
private fun Char.isLetterOrMark() = isLetter() || Character.getType(this).let {
    it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt()
}
private fun Char.isWordChar(): Boolean = isLetterOrMark() || isApostrophe() || this == '-'

/**
 * The dictionary language for [word] by its script: Hindi for Devanagari, Tamil for Tamil and so
 * on (the meanings still come in English), English for Latin letters. Null when the dictionary
 * has no language to try for it.
 */
internal fun lookupLanguage(word: String): String? {
    val first = word.firstOrNull(Char::isLetter) ?: return null
    return when (Character.UnicodeScript.of(first.code)) {
        Character.UnicodeScript.LATIN -> "en"
        Character.UnicodeScript.DEVANAGARI -> "hi"
        Character.UnicodeScript.BENGALI -> "bn"
        Character.UnicodeScript.GURMUKHI -> "pa"
        Character.UnicodeScript.GUJARATI -> "gu"
        Character.UnicodeScript.TAMIL -> "ta"
        Character.UnicodeScript.TELUGU -> "te"
        Character.UnicodeScript.KANNADA -> "kn"
        Character.UnicodeScript.MALAYALAM -> "ml"
        Character.UnicodeScript.ARABIC -> "ur"
        Character.UnicodeScript.HANGUL -> "ko"
        Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> "ja"
        Character.UnicodeScript.CYRILLIC -> "ru"
        Character.UnicodeScript.GREEK -> "el"
        else -> null
    }
}

/**
 * The forms of [key] to try in turn: the word as sung, then without a possessive ("baby's"),
 * then with the dropped "g" put back ("runnin'" → "running", "lovin" → "loving").
 */
internal fun lookupCandidates(key: String): List<String> {
    val forms = mutableListOf(key)
    key.removeSuffix("'s").takeIf { it != key && it.isNotEmpty() }?.let(forms::add)
    val bare = key.removeSuffix("'")
    if (bare.length > 3 && bare.endsWith("in")) forms += bare + "g"
    if (bare != key && bare.isNotEmpty()) forms += bare
    return forms.distinct()
}

internal const val MAX_MEANINGS = 3
internal const val MAX_DEFINITIONS = 3

/**
 * The box's view of a Free Dictionary API answer: the entries in [language], one meaning per part
 * of speech (in the dictionary's order), each with its first few definitions, and the first IPA
 * pronunciation. Null when there's nothing to show.
 */
internal fun parseEntries(body: String, language: String): WordEntry? {
    val root = JSONObject(body)
    val entries = root.optJSONArray("entries") ?: return null
    val byPart = LinkedHashMap<String, MutableList<String>>()
    var phonetic: String? = null
    for (i in 0 until entries.length()) {
        val entry = entries.optJSONObject(i) ?: continue
        val code = entry.optJSONObject("language")?.optString("code").orEmpty()
        if (code.isNotEmpty() && !code.equals(language, ignoreCase = true)) continue
        val senses = entry.optJSONArray("senses") ?: continue
        val definitions = (0 until senses.length()).mapNotNull { senses.optJSONObject(it)?.optString("definition")?.trim() }
            .filter(String::isNotEmpty)
        if (definitions.isEmpty()) continue
        val list = byPart.getOrPut(entry.optString("partOfSpeech").trim()) { mutableListOf() }
        definitions.forEach { if (it !in list) list += it }
        if (phonetic == null) {
            val sounds = entry.optJSONArray("pronunciations")
            phonetic = (0 until (sounds?.length() ?: 0)).mapNotNull { sounds?.optJSONObject(it) }
                .firstOrNull { it.optString("type").equals("ipa", true) && it.optString("text").isNotBlank() }
                ?.optString("text")?.trim()
        }
    }
    val meanings = byPart.entries.take(MAX_MEANINGS).map { (part, list) -> WordMeaning(part, list.take(MAX_DEFINITIONS)) }
    if (meanings.isEmpty()) return null
    return WordEntry(root.optString("word").ifBlank { null } ?: return null, phonetic, meanings)
}

/**
 * Looks up the meaning of a lyric word in the Free Dictionary API (freedictionaryapi.com,
 * Wiktionary's data under CC BY-SA 4.0; read only, no key, nothing about you is sent but the
 * word). Words already looked up are kept for the rest of the session.
 */
internal object WordLookup {
    private const val BASE = "https://freedictionaryapi.com/api/v1/entries"
    private val found = object : LinkedHashMap<String, WordEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WordEntry>?) = size > 200
    }

    suspend fun lookUp(word: LyricWord): WordLookupResult {
        val language = lookupLanguage(word.text) ?: return WordLookupResult.NotFound
        for (candidate in lookupCandidates(word.lookupKey)) {
            synchronized(found) { found["$language/$candidate"] }?.let { return WordLookupResult.Found(it) }
            val result = fetch(language, candidate)
            if (result is WordLookupResult.Found) {
                synchronized(found) { found["$language/$candidate"] = result.entry }
                return result
            }
            if (result != WordLookupResult.NotFound) return result
        }
        return WordLookupResult.NotFound
    }

    /**
     * Kept for the whole session, so a second word reuses the connection the first one opened.
     * The call timeout caps the whole request, however slowly it trickles in.
     */
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private suspend fun fetch(language: String, word: String): WordLookupResult {
        val url = BASE.toHttpUrl().newBuilder().addPathSegment(language).addPathSegment(word).build()
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        return try {
            val (code, body) = execute(request)
            when (code) {
                in 200..299 -> parseEntries(body, language)?.let { WordLookupResult.Found(it) } ?: WordLookupResult.NotFound
                404 -> WordLookupResult.NotFound
                else -> WordLookupResult.Failed
            }
        } catch (_: IOException) {
            WordLookupResult.Offline
        } catch (_: JSONException) {
            WordLookupResult.Failed
        }
    }

    /** Runs [request] off the main thread; closing the box (cancelling the lookup) stops it at once. */
    private suspend fun execute(request: Request): Pair<Int, String> = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { it.code to it.body?.string().orEmpty() }
                } catch (e: IOException) {
                    if (!continuation.isCancelled) continuation.resumeWithException(e)
                    return
                }
                continuation.resume(result)
            }
        })
    }
}
