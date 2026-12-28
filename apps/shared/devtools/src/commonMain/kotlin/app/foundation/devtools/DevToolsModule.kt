package app.foundation.devtools

import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

fun devToolsModule() = module {
    viewModelOf(::DevToolsViewModel)
}
