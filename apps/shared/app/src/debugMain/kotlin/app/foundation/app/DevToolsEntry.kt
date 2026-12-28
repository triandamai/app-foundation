package app.foundation.app

import androidx.compose.runtime.Composable
import app.foundation.devtools.DevToolsHost
import app.foundation.devtools.devToolsModule
import org.koin.core.module.Module

internal fun devToolsModules(): List<Module> = listOf(devToolsModule())

@Composable
internal fun DevToolsOverlay() = DevToolsHost()
