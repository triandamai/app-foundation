package app.foundation.feature.notes

import app.foundation.driver.Refused
import app.foundation.proto.notes.CreateNote
import app.foundation.proto.notes.DeleteNote
import app.foundation.proto.notes.Deleted
import app.foundation.proto.notes.GetNotes
import app.foundation.proto.notes.ListNotes
import app.foundation.proto.notes.Note
import app.foundation.proto.notes.NoteList
import app.foundation.proto.notes.RestoreNote
import app.foundation.proto.notes.UpdateNote
import app.foundation.proto.sync.SyncStatus
import app.foundation.proto.workspaces.ListRequest
import app.foundation.proto.workspaces.Workspace
import app.foundation.proto.workspaces.WorkspaceList
import app.foundation.testing.FakeDrafts
import app.foundation.testing.FakeServer
import app.foundation.testing.FakeTransfers

/** Notes as the SDK would keep them. */
class FakeNotes(vararg notes: Note) {
    val server = FakeServer()
    val notes = notes.associateBy { it.id }.toMutableMap()
    val files = FakeTransfers(server)
    private val deleted = mutableMapOf<String, Note>()

    init {
        server.on<ListRequest>("workspaces/List") { WorkspaceList(listOf(Workspace(id = "w", personal = true))) }
        server.on<ListNotes>("notes/List") { asked ->
            NoteList(this.notes.values.filter { asked.search.orEmpty().lowercase() in it.title.lowercase() })
        }
        server.on<GetNotes>("notes/Get") { asked -> NoteList(asked.ids.mapNotNull { this.notes[it] }) }
        server.on<CreateNote>("notes/Create") { put(Note(id = it.id, title = it.title.trim(), body = it.body, pinned = it.pinned)) }
        server.on<UpdateNote>("notes/Update") {
            val now = this.notes[it.id] ?: throw Refused("deleted")
            if (it.base_version < now.version) throw Refused("version_conflict")
            put(now.copy(title = it.title ?: now.title, body = it.body ?: now.body, pinned = it.pinned ?: now.pinned))
        }
        server.on<DeleteNote>("notes/Delete") {
            deleted[it.id] = this.notes.remove(it.id)!!
            server.changed()
            Deleted(id = it.id)
        }
        server.on<RestoreNote>("notes/Restore") { put(deleted.getValue(it.id)) }
        FakeDrafts(server)
        server.status(SyncStatus(signed_in = true, online = true))
    }

    fun put(note: Note): Note {
        notes[note.id] = note.copy(workspace_id = "w")
        server.changed()
        return notes.getValue(note.id)
    }

    /** Someone else's edit, or null for a deletion. */
    fun elsewhere(id: String, title: String?) {
        if (title == null) notes.remove(id) else notes[id] = notes.getValue(id).let { it.copy(title = title, version = it.version + 1) }
        server.changed()
    }
}

val MILK = Note(id = "1", title = "Shopping", body = "\nOat milk, eggs and rice\nCall before six", version = 3, workspace_id = "w", updated_at_ms = 1)
val TRIP = Note(id = "2", title = "Trip to Bandung in January", version = 1, workspace_id = "w", updated_at_ms = 3)
val WIFI = Note(id = "3", title = "Guest network", body = "Ask Budi for the new name", pinned = true, version = 1, workspace_id = "w", updated_at_ms = 2)
