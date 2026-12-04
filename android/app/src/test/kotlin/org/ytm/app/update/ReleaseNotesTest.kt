package org.ytm.app.update

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseNotesTest {
    @Test
    fun notes_become_headings_bullets_and_bold_runs() {
        val notes = """
            # Tarane 1.0.3

            A smaller one.

            **Playback**
            - The **widget** follows the queue.
            • Lyrics load faster.
            ## Fixes
            * Sign-in no longer hangs.
            ---
            **Full Changelog**: https://github.com/manish0467/tarane/compare/v1.0.2...v1.0.3
        """.trimIndent()
        assertEquals(
            listOf(
                NoteBlock.Paragraph(listOf(NoteRun("A smaller one."))),
                NoteBlock.Heading("Playback"),
                NoteBlock.Bullet(listOf(NoteRun("The "), NoteRun("widget", bold = true), NoteRun(" follows the queue."))),
                NoteBlock.Bullet(listOf(NoteRun("Lyrics load faster."))),
                NoteBlock.Heading("Fixes"),
                NoteBlock.Bullet(listOf(NoteRun("Sign-in no longer hangs."))),
            ),
            parseNotes(notes),
        )
    }

    @Test
    fun an_unclosed_bold_marker_stays_as_written() {
        assertEquals(listOf(NoteRun("2 **3")), runs("2 **3"))
        assertEquals(emptyList<NoteBlock>(), parseNotes("  \n"))
    }
}
