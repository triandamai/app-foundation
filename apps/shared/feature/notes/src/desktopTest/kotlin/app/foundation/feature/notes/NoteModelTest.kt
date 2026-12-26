package app.foundation.feature.notes

import app.foundation.driver.CurrentWorkspace
import app.foundation.proto.notes.CreateNote
import app.foundation.proto.notes.UpdateNote
import androidx.lifecycle.ViewModelStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

class NoteModelTest {
    private val fake = FakeNotes(MILK)

    private fun test(id: String?, steps: suspend TestScope.(NoteModel) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val model = NoteModel(fake.server.driver, CurrentWorkspace(fake.server.driver, backgroundScope), this, id ?: "new", isNew = id == null)
            val store = ViewModelStore().apply { put("note", model) }
            runCurrent()
            steps(model)
            store.clear()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.pause() {
        advanceTimeBy(600)
        runCurrent()
    }

    @Test
    fun `a new note is created once, when it has a title`() = test(null) { note ->
        note.body("Oat milk")
        pause()
        assertTrue(fake.server.asked<CreateNote>().isEmpty())
        note.title("Shop")
        note.title("Shopping")
        pause()
        note.title("Shopping list ")
        pause()
        assertEquals("Shopping", fake.server.asked<CreateNote>().single().title)
        assertEquals("Shopping list", fake.notes.values.last { it.id != "1" }.title.trim())
        assertEquals("Shopping list ", note.state.value.title, "the space stays while typing")
    }

    @Test
    fun `only what changed is sent`() = test("1") { note ->
        note.pin()
        pause()
        val sent = fake.server.asked<UpdateNote>().single()
        assertEquals(listOf(null, null, true), listOf(sent.title, sent.body, sent.pinned))
        pause()
        assertEquals(1, fake.server.asked<UpdateNote>().size)
    }

    @Test
    fun `someone else's edit appears if nothing is being written`() = test("1") { note ->
        fake.elsewhere("1", "Groceries")
        runCurrent()
        assertEquals("Groceries", note.state.value.title)
    }

    @Test
    fun `someone else's edit does not replace what is being written`() = test("1") { note ->
        note.title("Shopping today")
        fake.elsewhere("1", "Groceries")
        pause()
        assertEquals("Shopping today", note.state.value.title)
        assertEquals("Groceries", assertNotNull(note.state.value.theirs).title)
        assertEquals("Groceries", fake.notes.getValue("1").title, "and theirs isn't replaced without asking")
        note.keepMine()
        pause()
        assertEquals("Shopping today", fake.notes.getValue("1").title)
        assertNull(note.state.value.theirs)
    }

    @Test
    fun `theirs can be used instead`() = test("1") { note ->
        note.title("Shopping today")
        fake.elsewhere("1", "Groceries")
        pause()
        note.useTheirs()
        pause()
        assertEquals("Groceries" to "Groceries", note.state.value.title to fake.notes.getValue("1").title)
    }

    @Test
    fun `text written while the note is deleted elsewhere can be saved as another`() = test("1") { note ->
        note.title("Shopping today")
        fake.elsewhere("1", null)
        pause()
        assertTrue(note.state.value.gone)
        var opened: String? = null
        note.saveCopy { opened = it }
        runCurrent()
        assertEquals("Shopping today", fake.notes.getValue(assertNotNull(opened)).title)
    }

    @Test
    fun `leaving right after typing still saves`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = NoteModel(fake.server.driver, CurrentWorkspace(fake.server.driver, backgroundScope), this, "1", isNew = false)
        val store = ViewModelStore().apply { put("note", model) }
        runCurrent()
        model.body("Tea")
        store.clear()
        runCurrent()
        assertEquals("Tea", fake.notes.getValue("1").body)
        Dispatchers.resetMain()
    }

    @Test
    fun `leaving by deleting does not save`() = test("1") { note ->
        note.title("Shopping today")
        note.deleting()
        pause()
        assertTrue(fake.server.asked<UpdateNote>().isEmpty())
    }
}
