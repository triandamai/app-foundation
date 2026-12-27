package app.foundation.testing

import app.foundation.proto.note_drafts.Done
import app.foundation.proto.note_drafts.DraftRequest
import app.foundation.proto.note_drafts.EditDraft
import app.foundation.proto.note_drafts.GetDraft
import app.foundation.proto.note_drafts.NoteDraft
import app.foundation.proto.notes.CreateNote
import app.foundation.proto.notes.GetNotes
import app.foundation.proto.notes.Note
import app.foundation.proto.notes.NoteList
import app.foundation.proto.notes.UpdateNote

/** Drafts of the notes that [server] has. Simpler than the SDK's: they are only saved when the screen closes. */
class FakeDrafts(private val server: FakeServer) {
    private val edits = mutableMapOf<String, EditDraft>()
    private val seen = mutableSetOf<String>()

    init {
        server.on<GetDraft>("note_drafts/Get") { shown(it.id) }
        server.on<EditDraft>("note_drafts/Edit") {
            edits[it.id] = it
            shown(it.id)
        }
        server.on<DraftRequest>("note_drafts/UseTheirs") {
            val note = note(it.id)!!
            edits[it.id] = edits.getValue(it.id).copy(title = note.title, body = note.body.orEmpty(), pinned = note.pinned, version = note.version)
            shown(it.id)
        }
        server.on<DraftRequest>("note_drafts/KeepMine") {
            edits[it.id] = edits.getValue(it.id).copy(version = note(it.id)!!.version)
            shown(it.id)
        }
        server.on<DraftRequest>("note_drafts/SaveCopy") {
            create(edits.remove(it.id)!!.copy(id = "copy"))
            shown("copy")
        }
        server.on<DraftRequest>("note_drafts/Close") {
            val edit = edits.remove(it.id)
            val note = note(it.id)
            when {
                edit == null -> Unit
                note != null -> server.answer("notes/Update", UpdateNote(note.id, note.version, edit.title, edit.body, edit.pinned))
                edit.version == 0L && edit.title.isNotBlank() -> create(edit)
            }
            Done()
        }
    }

    private suspend fun create(edit: EditDraft) = server.answer(
        "notes/Create", CreateNote(id = edit.id, title = edit.title, body = edit.body, pinned = edit.pinned, workspace_id = edit.workspace_id),
    )

    private suspend fun note(id: String): Note? = (server.answer("notes/Get", GetNotes(ids = listOf(id))) as NoteList).items.firstOrNull()

    private suspend fun shown(id: String): NoteDraft {
        val note = note(id)
        if (note != null) seen += id
        val gone = note == null && id in seen
        val edit = edits[id] ?: return NoteDraft(
            id = id, title = note?.title.orEmpty(), body = note?.body.orEmpty(), pinned = note?.pinned ?: false,
            exists = note != null, gone = gone, version = note?.version ?: 0,
        )
        return NoteDraft(
            id = id, number = edit.number, title = edit.title, body = edit.body, pinned = edit.pinned, unsaved = true,
            exists = note != null, conflict = note != null && note.version > edit.version, gone = gone,
            version = edit.version,
        )
    }
}
