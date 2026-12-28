package app.foundation.app

import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.feature.account.accountModule
import app.foundation.feature.notes.notesModule
import app.foundation.feature.settings.settingsModule
import app.foundation.files.filesModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.dsl.module

/** Everything the app is made of. Add the module of a new feature here. */
fun appModules(driver: Driver) = listOf(
    module {
        single { driver }
        single { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
        single { CurrentWorkspace(get(), get()) }
    },
    accountModule(),
    filesModule(),
    notesModule(),
    settingsModule(),
) + devToolsModules()
