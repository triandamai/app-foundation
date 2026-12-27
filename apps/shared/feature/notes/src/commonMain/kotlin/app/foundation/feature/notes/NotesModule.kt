package app.foundation.feature.notes

import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

fun notesModule() = module {
    viewModelOf(::NotesViewModel)
    viewModelOf(::ProblemsViewModel)
    viewModel { (id: String, isNew: Boolean) -> NoteViewModel(get(), get(), get(), id, isNew) }
}
