package app.foundation.driver

import app.foundation.proto.ProtoCalls
import app.foundation.proto.accounts.AccountsClient
import app.foundation.proto.accounts.NewDevice
import app.foundation.proto.notes.NotesClient
import app.foundation.proto.sync.Event
import app.foundation.proto.sync.SyncClient
import app.foundation.proto.sync.SyncStatus
import app.foundation.proto.workspaces.WorkspacesClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Everything screens can ask for. Requests throw [Refused].
 *
 * Add a line here for each new feature.
 */
class Driver(
    calls: ProtoCalls,
    private val reported: Events,
    val device: NewDevice,
    val preferences: Preferences,
    val browser: Browser,
) {
    val accounts = AccountsClient(calls)
    val workspaces = WorkspacesClient(calls)
    val notes = NotesClient(calls)
    val sync = SyncClient(calls)

    val status: StateFlow<SyncStatus> get() = reported.status

    /** Emits now and whenever data of the feature may have changed, here or on another device. Read it again then. */
    fun changes(feature: String): Flow<Unit> = reported.changes(feature)
}

/** What the SDK reports. It never loses that something changed, though several changes may arrive as one. */
class Events {
    private val lastStatus = MutableStateFlow(SyncStatus())
    private val revisions = MutableStateFlow(emptyMap<String, Long>())

    internal val status = lastStatus.asStateFlow()

    fun tell(event: Event) {
        event.status?.let { lastStatus.value = it }
        event.data_?.let { data -> revisions.update { it + (data.feature to (it[data.feature] ?: 0) + 1) } }
    }

    internal fun changes(feature: String): Flow<Unit> =
        revisions.map { it[feature] ?: 0 }.distinctUntilChanged().map { }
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
