@file:OptIn(ExperimentalTestApi::class)

package app.foundation.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.foundation.feature.notes.NotePlace
import app.foundation.feature.notes.NotesPlace
import app.foundation.feature.notes.ProblemsPlace
import app.foundation.feature.settings.MembersPlace
import app.foundation.feature.settings.SettingsPlace
import app.foundation.navigation.Navigator
import app.foundation.navigation.rememberNavigator
import app.foundation.proto.note_drafts.EditDraft
import app.foundation.proto.notes.CreateNote
import app.foundation.proto.notes.DeleteNote
import app.foundation.proto.notes.Deleted
import app.foundation.proto.notes.GetNotes
import app.foundation.proto.notes.ListNotes
import app.foundation.proto.notes.Note
import app.foundation.proto.notes.NoteList
import app.foundation.proto.sync.HereRequest
import app.foundation.proto.sync.Place
import app.foundation.proto.sync.ProblemList
import app.foundation.proto.sync.ProblemsRequest
import app.foundation.proto.sync.SyncStatus
import app.foundation.proto.workspaces.ListRequest
import app.foundation.proto.workspaces.Workspace
import app.foundation.proto.workspaces.WorkspaceList
import app.foundation.testing.FakeDrafts
import app.foundation.testing.FakeServer
import app.foundation.testing.FakeTransfers
import app.foundation.testing.Size
import app.foundation.testing.pictures
import app.foundation.testing.screenTest
import app.foundation.testing.seen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class AppTest {
    private fun server() = FakeServer().apply {
        val notes = listOf(
            Note(id = "1", title = "Shopping", body = "Oat milk, eggs and rice", version = 1, workspace_id = "w", updated_at_ms = 2),
            Note(id = "2", title = "Trip to Bandung", body = "Leave at six", version = 1, workspace_id = "w", updated_at_ms = 1),
        ).associateBy { it.id }.toMutableMap()
        on<ListRequest>("workspaces/List") { WorkspaceList(listOf(Workspace(id = "w", name = "Ayu", personal = true))) }
        on<ListNotes>("notes/List") { NoteList(notes.values.toList()) }
        on<GetNotes>("notes/Get") { asked -> NoteList(asked.ids.mapNotNull(notes::get)) }
        on<CreateNote>("notes/Create") { asked ->
            Note(id = asked.id, title = asked.title, body = asked.body, workspace_id = "w").also {
                notes[it.id] = it
                changed()
            }
        }
        on<DeleteNote>("notes/Delete") {
            notes -= it.id
            changed()
            Deleted(id = it.id)
        }
        FakeDrafts(this)
        FakeTransfers(this)
        status(SyncStatus(signed_in = true, online = true))
    }

    private fun ComposeUiTest.title() = onNode(hasSetTextAction() and hasContentDescription("Title"))
    private fun ComposeUiTest.tab(name: String) = onNode(isSelectable() and hasText(name))

    @Test
    fun `on a phone a note opens over the list, and back returns to it`() {
        val server = server()
        screenTest(Size.Phone, screen = { App(server.driver) }) {
            seen("Shopping").performClick()
            onNodeWithText("Trip to Bandung").assertDoesNotExist()
            title().assertIsDisplayed()
            tab("Settings").assertDoesNotExist()
            onNodeWithContentDescription("Back").performClick()
            seen("Trip to Bandung").assertIsDisplayed()
            tab("Settings").assertIsDisplayed()
        }
    }

    @Test
    fun `on a wide screen a note opens beside the list`() {
        val server = server()
        screenTest(Size.Desktop, screen = { App(server.driver) }) {
            seen("Choose a note").assertIsDisplayed()
            seen("Shopping").performClick()
            seen("Trip to Bandung").performClick()
            seen("Shopping").assertIsDisplayed()
            onNode(hasSetTextAction() and hasText("Leave at six")).assertIsDisplayed()
            onNodeWithContentDescription("Back").assertDoesNotExist()
        }
    }

    @Test
    fun `a new note appears in the list, and deleting it goes back`() {
        val server = server()
        screenTest(Size.Phone, screen = { App(server.driver) }) {
            onNodeWithContentDescription("New note").performClick()
            title().performTextInput("Garden")
            onNodeWithContentDescription("Back").performClick()
            seen("Garden").performClick()
            onNodeWithContentDescription("Delete").performClick()
            seen("Shopping").assertIsDisplayed()
            onNodeWithText("Garden").assertDoesNotExist()
            seen("Undo").assertIsDisplayed()
            assertEquals("Garden", server.asked<EditDraft>().last().title)
        }
    }

    @Test
    fun `signing out leaves nothing behind for the next person`() {
        val server = server()
        screenTest(Size.Phone, screen = { App(server.driver) }) {
            onNode(hasSetTextAction() and hasContentDescription("Search notes")).performTextInput("trip")
            seen("Shopping").performClick()
            server.status(SyncStatus())
            seen("Forgot your password?").assertIsDisplayed()
            server.status(SyncStatus(signed_in = true, online = true))
            seen("Shopping").assertIsDisplayed()
            title().assertDoesNotExist()
            onNodeWithText("trip").assertDoesNotExist()
        }
    }

    @Test
    fun `changing the language stays in settings`() {
        val server = server()
        screenTest(Size.Phone, screen = { App(server.driver) }) {
            seen("Shopping")
            tab("Settings").performClick()
            onNodeWithText("Indonesia").performClick()
            seen("Tampilan").assertIsDisplayed()
        }
    }

    @Test
    fun `the place in the app survives being saved`() {
        lateinit var navigator: Navigator
        var shown by mutableStateOf(true)
        screenTest(screen = {
            // Keeps what the system would keep when it closes the app.
            rememberSaveableStateHolder().let { if (shown) it.SaveableStateProvider("app") { navigator = rememberNavigator(NotesPlace, places) } }
        }) {
            for (open in listOf(MembersPlace("w1"), NotePlace("1", isNew = true), ProblemsPlace)) {
                navigator.tab(SettingsPlace)
                navigator.open(open)
                val before = navigator
                shown = false
                waitForIdle()
                shown = true
                waitForIdle()
                assertNotSame(before, navigator)
                assertEquals(listOf(SettingsPlace, open), navigator.places.toList())
            }
        }
    }

    @Test
    fun `members and refused changes open and close`() {
        val server = server()
        server.on<ListRequest>("workspaces/List") { WorkspaceList(listOf(Workspace(id = "w", name = "Corner shop"))) }
        server.on<HereRequest>("sync/Here") { Place("w") }
        server.on<ProblemsRequest>("sync/Problems") { ProblemList() }
        server.status(SyncStatus(signed_in = true, online = true, problems = 1))
        screenTest(Size.Phone, screen = { App(server.driver) }) {
            seen("Review").performClick()
            seen("Everything is saved").assertIsDisplayed()
            onNodeWithContentDescription("Back").performClick()
            seen("Shopping")
            tab("Settings").performClick()
            seen("Members").performClick()
            onNodeWithContentDescription("Back").performClick()
            seen("Members").assertIsDisplayed()
            tab("Settings").assertIsDisplayed()
        }
    }

    @Test
    fun `pictures`() {
        pictures("app", screen = { App(remember { server() }.driver) }) { seen("Shopping").performClick() }
        pictures("app-home", screen = { App(remember { server() }.driver) }) { seen("Shopping") }
    }
}
