package app.foundation.app

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.snapshots.SnapshotStateList

/** Every place in the app. */
sealed interface Route {
    data object Notes : Route
    data class Note(val id: String, val isNew: Boolean) : Route
    data object Problems : Route
    data object Settings : Route
    data class Members(val workspaceId: String) : Route
}

/** Where someone is. The first is a tab, the last is on screen, and back goes one up. */
class BackStack private constructor(internal val routes: SnapshotStateList<Route>) {
    constructor() : this(mutableStateListOf(Route.Notes))

    val tab: Route get() = routes.first()
    val top: Route get() = routes.last()

    fun tab(route: Route) {
        routes.clear()
        routes += route
    }

    /** Opens it from the tab, instead of what was open there. */
    fun open(route: Route) {
        if (route == top) return
        tab(tab)
        routes += route
    }

    fun back() {
        if (routes.size > 1) routes.removeAt(routes.lastIndex)
    }

    companion object {
        /** So that the place survives the system closing the app in the background. */
        val saver = Saver<BackStack, ArrayList<String>>(
            save = { stack -> ArrayList(stack.routes.map(::write)) },
            restore = { saved -> BackStack(mutableStateListOf<Route>().apply { addAll(saved.map(::read)) }) },
        )

        private fun write(route: Route): String = when (route) {
            Route.Notes -> "notes"
            is Route.Note -> (if (route.isNew) "new-note/" else "note/") + route.id
            Route.Problems -> "problems"
            Route.Settings -> "settings"
            is Route.Members -> "members/${route.workspaceId}"
        }

        private fun read(saved: String): Route {
            val id = saved.substringAfter('/')
            return when (saved.substringBefore('/')) {
                "note" -> Route.Note(id, isNew = false)
                "new-note" -> Route.Note(id, isNew = true)
                "problems" -> Route.Problems
                "settings" -> Route.Settings
                "members" -> Route.Members(id)
                else -> Route.Notes
            }
        }
    }
}
