package org.ytm.app.update

/** A run of text in a line; [bold] marks what was written between `**` pairs. */
internal data class NoteRun(val text: String, val bold: Boolean = false)

/** One block of a release's notes. */
internal sealed interface NoteBlock {
    /** `## Heading`, `### Heading`, or a line that is all bold: `**Downloads**`. */
    data class Heading(val text: String) : NoteBlock
    /** `- item`, `* item` or `• item`. */
    data class Bullet(val runs: List<NoteRun>) : NoteBlock
    data class Paragraph(val runs: List<NoteRun>) : NoteBlock
}

private val TITLE = Regex("""^#\s+Tarane\b.*""")
private val BULLET = Regex("""^[-*•]\s+""")

/**
 * Reads the notes of a release as the dialog shows them: the small markdown the changelogs are
 * written in, and nothing more. The `# Tarane X.Y.Z` title (the dialog says it already), GitHub's
 * `**Full Changelog**: …` link and `---` rules are left out; anything else unknown is plain text.
 */
internal fun parseNotes(markdown: String): List<NoteBlock> =
    markdown.lineSequence().map { it.trim() }
        .filter { it.isNotEmpty() && it != "---" && !TITLE.matches(it) && !it.startsWith("**Full Changelog**") }
        .map { line ->
            when {
                line.startsWith("## ") || line.startsWith("### ") ->
                    NoteBlock.Heading(plain(line.trimStart('#').trim()))
                BULLET.containsMatchIn(line) -> NoteBlock.Bullet(runs(line.replaceFirst(BULLET, "")))
                runs(line).let { it.size == 1 && it[0].bold } -> NoteBlock.Heading(plain(line))
                else -> NoteBlock.Paragraph(runs(line))
            }
        }.toList()

/** Splits a line at `**` pairs into plain and bold runs. A `**` with no partner stays as written. */
internal fun runs(line: String): List<NoteRun> {
    val parts = line.split("**")
    val out = mutableListOf<NoteRun>()
    parts.forEachIndexed { i, part ->
        val unclosed = i % 2 == 1 && i == parts.lastIndex
        val bold = i % 2 == 1 && !unclosed
        val text = if (unclosed) "**$part" else part
        when {
            text.isEmpty() -> Unit
            out.lastOrNull()?.bold == bold -> out[out.lastIndex] = NoteRun(out.last().text + text, bold)
            else -> out += NoteRun(text, bold)
        }
    }
    return out
}

private fun plain(line: String) = runs(line).joinToString("") { it.text }
