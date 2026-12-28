@file:OptIn(ExperimentalTestApi::class)

package app.foundation.feature.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.foundation.driver.CurrentWorkspace
import app.foundation.designsystem.Toast
import app.foundation.designsystem.UiToast
import app.foundation.driver.Refused
import app.foundation.files.FilesViewModel
import app.foundation.proto.notes.CreateNote
import app.foundation.proto.notes.ListNotes
import app.foundation.proto.notes.Note
import app.foundation.proto.notes.NoteList
import app.foundation.proto.notes.RestoreNote
import app.foundation.proto.sync.DismissRequest
import app.foundation.proto.sync.Done
import app.foundation.proto.sync.Problem
import app.foundation.proto.sync.ProblemList
import app.foundation.proto.sync.ProblemsRequest
import app.foundation.proto.sync.SyncStatus
import app.foundation.testing.FakeServer
import app.foundation.testing.pictures
import app.foundation.testing.screenTest
import app.foundation.testing.transfer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.ByteString.Companion.encodeUtf8

@Composable
private fun current(fake: FakeNotes): CurrentWorkspace {
    val scope = rememberCoroutineScope()
    return remember { CurrentWorkspace(fake.server.driver, scope) }
}

@Composable
private fun List(fake: FakeNotes, onOpen: (String) -> Unit = {}) {
    val current = current(fake)
    val model = remember { NotesViewModel(fake.server.driver, current) }
    Box {
        NotesRoute(model, onOpen, {}, {})
        NotesToast(model)
    }
}

@Composable
private fun Open(fake: FakeNotes, id: String) {
    val (current, scope) = current(fake) to rememberCoroutineScope()
    val list = remember { NotesViewModel(fake.server.driver, current) }
    Box {
        NoteRoute(
            id,
            isNew = false,
            onDelete = { list.delete(id) },
            onOpen = {},
            onBack = {},
            remember { NoteViewModel(fake.server.driver, current, scope, id, isNew = false) },
            remember { FilesViewModel(fake.server.driver, current, "notes", id) },
        )
        NotesToast(list)
    }
}

class NotesScreenTest {
    private val fake = FakeNotes(MILK, TRIP, WIFI)

    @Test
    fun `searches and opens`() {
        var opened: String? = null
        screenTest(screen = { List(fake) { opened = it } }) {
            onNode(hasSetTextAction() and hasContentDescription("Search notes")).performTextInput("trip")
            onNodeWithText("Shopping").assertDoesNotExist()
            onNodeWithText("Trip to Bandung in January").performClick()
            assertEquals("2", opened)
            onNode(hasSetTextAction()).performTextInput("x")
            onNodeWithText("Nothing found").assertIsDisplayed()
        }
    }

    @Test
    fun `a failed list can be tried again`() {
        fake.server.on<ListNotes>("notes/List") { throw Refused("storage") }
        screenTest(screen = { List(fake) }) {
            fake.server.on<ListNotes>("notes/List") { NoteList(listOf(MILK)) }
            onNodeWithText("Try again").performClick()
            onNodeWithText("Shopping").assertIsDisplayed()
        }
    }

    @Test
    fun `deleting can be undone, and says so when it can't`() = screenTest(screen = { Open(fake, "1") }) {
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText("Undo").performClick()
        waitForIdle()
        assertTrue("1" in fake.notes)
        fake.server.on<RestoreNote>("notes/Restore") { throw Refused("offline") }
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText("Undo").performClick()
        onNodeWithText("You're offline. Check your connection and try again.").assertIsDisplayed()
    }

    @Test
    fun `a message closes before its button works, so it can't close what the button shows`() {
        val happened = mutableListOf<String>()
        screenTest(screen = { Box { UiToast(remember { Toast("Note deleted", "Undo") { happened += "undo" } }) { happened += "closed" } } }) {
            onNodeWithText("Undo").performClick()
            assertEquals(listOf("closed", "undo"), happened)
        }
    }

    private fun problems(
        vararg problems: Problem = arrayOf(
            Problem(id = 1, feature = "notes", key = "version_conflict", record = Note.ADAPTER.encodeByteString(MILK), workspace_id = "w"),
            Problem(id = 2, feature = "notes", key = "deleted", record = Note.ADAPTER.encodeByteString(TRIP), workspace_id = "w"),
        ),
    ) = FakeServer().apply {
        val items = problems.toMutableList()
        on<ProblemsRequest>("sync/Problems") { ProblemList(items.toList()) }
        on<DismissRequest>("sync/Dismiss") { asked ->
            items.removeAll { it.id == asked.id }
            status(SyncStatus(signed_in = true, problems = items.size))
            Done()
        }
        on<CreateNote>("notes/Create") { Note(id = it.id) }
        status(SyncStatus(signed_in = true, problems = 2))
    }

    @Test
    fun `a refused change can be saved as a new note`() {
        val server = problems()
        screenTest(screen = { ProblemsRoute({}, remember { ProblemsViewModel(server.driver) }) }) {
            onAllNodes(hasText("Save as new note"))[0].performClick()
            onNodeWithText("Someone changed this in the meantime.").assertDoesNotExist()
            onNodeWithText("Discard").performClick()
            onNodeWithText("Everything is saved").assertIsDisplayed()
            assertEquals("Shopping", server.asked<CreateNote>().single().title)
        }
    }

    @Test
    fun `a refused change of another feature can be seen and discarded`() {
        val server = problems(Problem(id = 1, feature = "orders", key = "invalid", record = "not a note".encodeUtf8(), workspace_id = "w"))
        screenTest(screen = { ProblemsRoute({}, remember { ProblemsViewModel(server.driver) }) }) {
            onNodeWithText("This wasn't a note.").assertIsDisplayed()
            onNodeWithText("Save as new note").assertDoesNotExist()
            onNodeWithText("Discard").performClick()
            onNodeWithText("Everything is saved").assertIsDisplayed()
        }
    }

    @Test
    fun `pictures`() {
        pictures("notes", screen = { List(fake) })
        pictures("notes-empty", language = "id", screen = { List(remember { FakeNotes().also { it.server.status(SyncStatus(signed_in = true, problems = 1)) } }) }) {
            mainClock.advanceTimeBy(5_000)
        }
        lateinit var fresh: FakeNotes
        pictures("note-conflict", screen = { Open(remember { FakeNotes(MILK).also { fresh = it } }, "1") }) {
            onNode(hasSetTextAction() and hasContentDescription("Title")).performTextInput("Weekend ")
            fresh.elsewhere("1", "Groceries")
            onNodeWithText("Keep mine").assertIsDisplayed()
        }
        pictures("note-files", screen = {
            Open(remember { FakeNotes(MILK).also { it.files.put(transfer("f", "recipe.pdf")) } }, "1")
        }) { onNodeWithText("recipe.pdf").assertIsDisplayed() }
        pictures("note-deleted", screen = { Open(remember { FakeNotes(MILK) }, "1") }) { onNodeWithContentDescription("Delete").performClick() }
        pictures("problems", language = "id", screen = { ProblemsRoute({}, remember { ProblemsViewModel(problems().driver) }) })
    }
}
