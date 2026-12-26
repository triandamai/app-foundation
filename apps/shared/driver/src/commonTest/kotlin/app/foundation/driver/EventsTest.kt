package app.foundation.driver

import app.foundation.proto.sync.DataChanged
import app.foundation.proto.sync.Event
import app.foundation.proto.sync.SyncStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class EventsTest {
    private val events = Events()

    private fun changed(feature: String) = events.tell(Event(data_ = DataChanged(feature = feature)))

    @Test
    fun a_change_that_comes_while_the_screen_is_busy_is_not_lost() = runTest {
        var reads = 0
        val screen = launch { events.changes("notes").collect { reads++ } }
        runCurrent()
        assertEquals(1, reads, "reads at once")
        repeat(3) { changed("notes") }
        changed("workspaces")
        runCurrent()
        assertEquals(2, reads, "three changes need only one more read, and another feature none")
        screen.cancel()
    }

    @Test
    fun the_last_status_is_kept() {
        assertEquals(false, events.status.value.signed_in)
        events.tell(Event(status = SyncStatus(signed_in = true, unsent = 2)))
        assertEquals(2, events.status.value.unsent)
    }
}
