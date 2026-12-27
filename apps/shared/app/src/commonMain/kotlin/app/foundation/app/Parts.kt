package app.foundation.app

import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.feature.account.SignInModel
import app.foundation.feature.notes.NoteModel
import app.foundation.feature.notes.NotesModel
import app.foundation.feature.notes.ProblemsModel
import app.foundation.feature.settings.Appearance
import app.foundation.feature.settings.MembersModel
import app.foundation.feature.settings.SettingsModel
import app.foundation.files.FilesModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Everything the app is made of. Add the models of a new feature here. */
fun parts(driver: Driver) = module {
    single { driver }
    single { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    single { CurrentWorkspace(get(), get()) }
    single { Appearance(driver.preferences) }

    viewModelOf(::SignInModel)
    viewModelOf(::SettingsModel)
    viewModelOf(::NotesModel)
    viewModelOf(::ProblemsModel)
    viewModel { (id: String, isNew: Boolean) -> NoteModel(get(), get(), get(), id, isNew) }
    viewModel { (feature: String, ownerId: String) -> FilesModel(get(), get(), feature, ownerId) }
    viewModel { (workspaceId: String) -> MembersModel(get(), get(), workspaceId) }
}
