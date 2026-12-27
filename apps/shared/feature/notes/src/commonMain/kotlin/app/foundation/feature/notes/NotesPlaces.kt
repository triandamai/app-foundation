@file:OptIn(ExperimentalUuidApi::class)

package app.foundation.feature.notes

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import app.foundation.navigation.DetailPane
import app.foundation.navigation.ListPane
import app.foundation.navigation.Navigator
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.PolymorphicModuleBuilder
import kotlinx.serialization.modules.subclass

@Serializable
data object NotesPlace : NavKey

@Serializable
data class NotePlace(val id: String, val isNew: Boolean = false) : NavKey

@Serializable
data object ProblemsPlace : NavKey

/** So that they can be saved. */
fun PolymorphicModuleBuilder<NavKey>.notesPlaces() {
    subclass(NotesPlace::class)
    subclass(NotePlace::class)
    subclass(ProblemsPlace::class)
}

/**
 * @param notes stays while a note is open, to undo deleting it.
 * @param beside the list and what was opened from it are side by side.
 */
fun EntryProviderScope<NavKey>.notesEntries(navigator: Navigator, notes: NotesViewModel, beside: Boolean) {
    entry<NotesPlace>(metadata = ListPane) {
        NotesRoute(
            notes,
            onOpen = { navigator.open(NotePlace(it)) },
            onNew = { navigator.open(NotePlace(Uuid.generateV7().toString(), isNew = true)) },
            onProblems = { navigator.open(ProblemsPlace) },
            openId = (navigator.top as? NotePlace)?.id,
        )
    }
    entry<NotePlace>(metadata = DetailPane) { place ->
        NoteRoute(
            place.id,
            place.isNew,
            onDelete = {
                notes.delete(place.id)
                navigator.back()
            },
            onOpen = { navigator.open(NotePlace(it)) },
            onBack = if (beside) null else navigator::back,
        )
    }
    entry<ProblemsPlace>(metadata = DetailPane) { ProblemsRoute(navigator::back) }
}
