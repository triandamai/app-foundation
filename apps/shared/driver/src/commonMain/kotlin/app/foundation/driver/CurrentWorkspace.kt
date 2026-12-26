package app.foundation.driver

import app.foundation.proto.workspaces.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The workspaces of the person signed in, and the one they are looking at. */
@OptIn(ExperimentalCoroutinesApi::class)
class CurrentWorkspace(private val driver: Driver, scope: CoroutineScope) {
    private val chosenId = MutableStateFlow(driver.preferences.read(KEY))

    /** Null until they are known. */
    val all: StateFlow<List<Workspace>?> = driver.status
        .map { it.signed_in to it.online }
        .distinctUntilChanged()
        // Reads again when the connection is back, in case it failed before.
        .flatMapLatest { (signedIn, _) -> if (signedIn) read() else flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val current: StateFlow<Workspace?> = combine(all, chosenId) { all, id ->
        all?.find { it.id == id } ?: all?.firstOrNull { it.personal } ?: all?.firstOrNull()
    }.stateIn(scope, SharingStarted.Eagerly, null)

    fun choose(id: String) {
        driver.preferences.write(KEY, id)
        chosenId.value = id
    }

    private fun read() = driver.changes("workspaces").flatMapLatest {
        try {
            flowOf(driver.workspaces.list().items)
        } catch (_: Refused) {
            // Keeps showing what is known.
            emptyFlow()
        }
    }

    private companion object {
        const val KEY = "workspace"
    }
}
