package app.foundation.driver

import app.foundation.proto.ProtoCalls
import app.foundation.proto.accounts.AccountsClient
import app.foundation.proto.accounts.NewDevice
import app.foundation.proto.file_transfers.FileTransfersClient
import app.foundation.proto.note_drafts.NoteDraftsClient
import app.foundation.proto.notes.NotesClient
import app.foundation.proto.sync.SyncClient
import app.foundation.proto.sync.SyncStatus
import app.foundation.proto.workspaces.WorkspacesClient
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything screens can ask for. A command returns once it's saved on this device, or done by the
 * server if it can't wait, and throws [Refused] otherwise. What a screen shows comes from the
 * `watch` functions, which report again after every change.
 *
 * Add a line here for each new feature.
 */
class Driver(
    calls: ProtoCalls,
    private val reported: Events,
    val device: NewDevice,
    val preferences: Preferences,
    val browser: Browser,
    val files: Files,
) {
    val accounts = AccountsClient(calls)
    val workspaces = WorkspacesClient(calls)
    val fileTransfers = FileTransfersClient(calls)
    val noteDrafts = NoteDraftsClient(calls)
    val notes = NotesClient(calls)
    val sync = SyncClient(calls)

    val status: StateFlow<SyncStatus> get() = reported.status
}

/** The request wasn't done. [key] says why, such as `offline`. Never show it: use its text. */
class Refused(val key: String, val details: Map<String, String> = emptyMap()) : Exception(key) {
    /** The input that has to change, if it's about one. */
    val field: String? get() = details["field"]
}

/** Small settings of this device, such as the theme. */
interface Preferences {
    fun read(key: String): String?
    fun write(key: String, value: String?)
}

/** The person's own browser, for what can't be done in the app. */
interface Browser {
    /**
     * Opens a page and waits until it sends the person back. [page] makes its address, and gets
     * what the website has to be told about where "back" is.
     *
     * Gives what came back with them, or null if they gave up.
     */
    suspend fun visit(page: (to: String) -> String): Map<String, String>?
}

/** What is behind the question mark. Our website only sends back plain letters and digits. */
internal fun arrivedWith(address: String): Map<String, String> =
    address.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
