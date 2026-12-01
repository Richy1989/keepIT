package org.hyperstarit.keepitapp.data

/**
 * What the selection's Share hands to the OS share sheet (a chat, an email…): the notes' **content
 * only**, as plain text — no images, colors, lists, reminders or links back to keepIT, since the
 * reader may not have an account.
 *
 * Each note is its title on a line of its own, then its body as written (Markdown and all: it reads
 * well enough as text, and a chat app would only mangle anything cleverer), or its checklist in
 * display order ([inDisplayOrder]) as `☐`/`☑` rows, a sub-item indented under its parent. Notes are
 * separated by a rule, so several shared at once stay apart in a message. A note with nothing in it
 * makes nothing, so the result is blank only when every note is.
 */
fun shareText(notes: List<NoteDto>): String =
    notes.map(::noteText).filter { it.isNotEmpty() }.joinToString(NOTE_SEPARATOR)

/**
 * The share's subject, for apps that have one (email): the note's title when exactly one note is
 * shared and it has one, else none — a made-up "3 notes" would only be noise in the inbox.
 */
fun shareSubject(notes: List<NoteDto>): String? =
    notes.singleOrNull()?.title?.trim()?.takeIf { it.isNotEmpty() }

private const val NOTE_SEPARATOR = "\n\n———\n\n"

private fun noteText(note: NoteDto): String {
    val title = note.title?.trim().orEmpty()
    val content = if (note.type == NoteTypes.CHECKLIST) {
        note.checklistItems.inDisplayOrder()
            .filter { it.text.isNotBlank() }
            .joinToString("\n") { item ->
                "  ".repeat(item.indentLevel()) + (if (item.isChecked) "☑ " else "☐ ") + item.text.trim()
            }
    } else {
        note.body?.trim().orEmpty()
    }
    return listOf(title, content).filter { it.isNotEmpty() }.joinToString("\n\n")
}
