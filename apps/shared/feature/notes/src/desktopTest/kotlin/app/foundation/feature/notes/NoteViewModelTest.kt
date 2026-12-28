package app.foundation.feature.notes

import androidx.lifecycle.ViewModelStore
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Refused
import app.foundation.proto.note_drafts.EditDraft
import app.foundation.proto.note_drafts.GetDraft
import app.foundation.proto.note_drafts.NoteDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** When a note is saved, and what happens to conflicts, is tested in the SDK. */
class NoteViewModelTest {
    private val fake = FakeNotes(MILK)
    private val server = fake.server
    private val store = ViewModelStore()

    private fun test(id: String?, steps: suspend TestScope.(NoteViewModel) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val model = NoteViewModel(server.driver, CurrentWorkspace(server.driver, backgroundScope), this, id ?: "new", isNew = id == null)
            store.put("note", model)
            if (id != null) runCurrent()
            steps(model)
            store.clear()
            runCurrent()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `every change is handed over, with a higher number`() = test("1") { note ->
        note.title("Shop")
        note.body("Tea")
        note.pin()
        assertEquals("Shop", note.state.value.title, "shown before the SDK has answered")
        runCurrent()
        val sent = server.asked<EditDraft>()
        assertEquals(listOf(1L, 2L, 3L), sent.map { it.number })
        assertEquals(EditDraft("w", "1", 3, "Shop", "Tea", true, MILK.version), sent.last())
    }

    @Test
    fun `a new note can be written at once, before anything is known`() = test(null) { note ->
        assertFalse(note.state.value.loading)
        note.title("Garden")
        runCurrent()
        assertEquals("Garden", note.state.value.title)
        store.clear()
        runCurrent()
        assertEquals("Garden", fake.notes.getValue("new").title)
    }

    @Test
    fun `an answer that doesn't know the last letters doesn't take them away`() = test("1") { note ->
        note.title("Sho")
        note.title("Shop")
        runCurrent()
        server.on<GetDraft>("note_drafts/Get") { NoteDraft(id = "1", number = 1, title = "Sho") }
        server.changed()
        runCurrent()
        assertEquals("Shop", note.state.value.title)
        server.on<GetDraft>("note_drafts/Get") { NoteDraft(id = "1", number = 2, title = "Shop", exists = true, version = 9) }
        server.changed()
        runCurrent()
        note.title("Shops")
        runCurrent()
        assertEquals(9, server.asked<EditDraft>().last().version, "it goes on from what the SDK said last")
    }

    @Test
    fun `numbers go on where another screen stopped`() = test("1") { note ->
        server.on<GetDraft>("note_drafts/Get") { NoteDraft(id = "1", number = 7, title = "Left behind") }
        server.changed()
        runCurrent()
        note.title("Left behind, and more")
        runCurrent()
        assertEquals(8, server.asked<EditDraft>().single().number)
    }

    @Test
    fun `someone else's edit appears`() = test("1") { note ->
        fake.elsewhere("1", "Groceries")
        runCurrent()
        assertEquals("Groceries", note.state.value.title)
    }

    @Test
    fun `a conflict is a choice`() {
        for ((choose, title) in listOf(NoteViewModel::keepMine to "Shopping today", NoteViewModel::useTheirs to "Groceries")) {
            fake.put(MILK)
            test("1") { note ->
                note.title("Shopping today")
                runCurrent()
                fake.elsewhere("1", "Groceries")
                runCurrent()
                assertTrue(note.state.value.conflict)
                assertEquals("Shopping today", note.state.value.title)
                choose(note)
                runCurrent()
                assertFalse(note.state.value.conflict)
                assertEquals(title, note.state.value.title)
            }
            assertEquals(title, fake.notes.getValue("1").title)
        }
    }

    @Test
    fun `text written while the note is deleted elsewhere can be saved as another`() = test("1") { note ->
        note.title("Shopping today")
        runCurrent()
        fake.elsewhere("1", null)
        runCurrent()
        assertTrue(note.state.value.gone)
        var opened: String? = null
        note.saveCopy { opened = it }
        runCurrent()
        assertEquals("Shopping today", fake.notes.getValue(assertNotNull(opened)).title)
    }

    @Test
    fun `leaving right after typing still saves`() = test("1") { note ->
        note.body("Tea")
        store.clear()
        runCurrent()
        assertEquals("Tea", fake.notes.getValue("1").body)
    }

    @Test
    fun `what goes wrong is said, until the next change`() = test("1") { note ->
        server.on<EditDraft>("note_drafts/Edit") { throw Refused("storage") }
        note.title("Shop")
        runCurrent()
        assertEquals("storage", note.state.value.problem)
        assertEquals("Shop", note.state.value.title)
        note.title("Shopp")
        assertEquals(null, note.state.value.problem)
    }
}
